package dev.gsmp.countries.migration;

import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.geometry.ProtectedZone;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.gp.GpBridge;
import dev.gsmp.countries.model.ClaimKind;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryClaim;
import dev.gsmp.countries.model.Role;
import dev.gsmp.countries.service.CountryService;
import dev.gsmp.countries.storage.SqlStorage;
import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * One-time import of plain GriefPrevention claims into countries (runs on the main thread at startup or via
 * /countryadmin import-gp). Each owner's largest top-level claim becomes the main claim; other claims become exclaves
 * while the limits allow, else they stay with the country flagged over-limit (protected, not expandable).
 * Subdivisions stay as GP children; trust becomes roles. The GP data folder is backed up first.
 */
public final class GpImporter
{
    public static final String META_KEY = "gp_imported";

    public record Summary(int countries, int claims, @NotNull String report) {}

    /** A plain GP top-level claim. */
    public record Input(long claimId, @NotNull UUID owner, @NotNull String ownerName, @NotNull String worldKey, @NotNull Rect rect) {}

    public record PlannedClaim(long claimId, @NotNull ClaimKind kind, @NotNull String worldKey, @NotNull Rect rect, boolean overLimit) {}

    public record Plan(@NotNull UUID owner, @NotNull String name, @NotNull List<PlannedClaim> claims) {}

    private final GriefPrevention gp;
    private final CountryService service;
    private final SqlStorage sql;
    private final Logger log;
    private final Set<UUID> importedOwners = new HashSet<>();

    public GpImporter(@NotNull GriefPrevention gp, @NotNull CountryService service, @NotNull SqlStorage sql, @NotNull Logger log)
    {
        this.gp = gp;
        this.service = service;
        this.sql = sql;
        this.log = log;
    }

    // ------------------------------------------------------------------ pure planning (unit-tested)

    /** Turns a player name into a valid, free country name. */
    public static @NotNull String countryName(@NotNull String ownerName, @NotNull CountriesConfig cfg, @NotNull Predicate<String> free)
    {
        String base = ownerName.replaceAll("[^A-Za-z0-9_\\-]", "");
        if (base.length() > 24) base = base.substring(0, 24);
        while (base.length() < 3) base = base + "_";
        if (!cfg.country().nameRegex().matcher(base).matches()) base = "country";
        if (free.test(base)) return base;
        for (int i = 2; ; i++)
        {
            String suffix = String.valueOf(i);
            String head = base.length() + suffix.length() > 24 ? base.substring(0, 24 - suffix.length()) : base;
            if (free.test(head + suffix)) return head + suffix;
        }
    }

    public static @NotNull List<Plan> plan(@NotNull List<Input> inputs, @NotNull CountriesConfig cfg, @NotNull Predicate<String> nameFree)
    {
        Map<UUID, List<Input>> byOwner = new LinkedHashMap<>();
        for (Input in : inputs) byOwner.computeIfAbsent(in.owner(), k -> new ArrayList<>()).add(in);
        CountriesConfig.Limits l = cfg.limits();
        Set<String> used = new HashSet<>();
        List<Plan> plans = new ArrayList<>();
        for (Map.Entry<UUID, List<Input>> e : byOwner.entrySet())
        {
            List<Input> own = new ArrayList<>(e.getValue());
            own.sort(Comparator.comparingLong((Input i) -> i.rect().area()).reversed().thenComparingLong(Input::claimId));
            Input main = own.get(0);
            List<PlannedClaim> claims = new ArrayList<>();
            boolean mainOver = main.rect().area() > l.maxTotalArea() || main.rect().width() > l.maxSideLength() || main.rect().depth() > l.maxSideLength();
            claims.add(new PlannedClaim(main.claimId(), ClaimKind.MAIN, main.worldKey(), main.rect(), mainOver));
            long total = main.rect().area();
            int exclaves = 0;
            for (Input in : own.subList(1, own.size()))
            {
                Rect r = in.rect();
                boolean fits = exclaves < l.maxExclaves() && r.area() <= l.maxExclaveArea() && total + r.area() <= l.maxTotalArea()
                        && r.width() <= l.maxSideLength() && r.depth() <= l.maxSideLength()
                        && (cfg.exclaves().allowOtherWorlds() || in.worldKey().equals(main.worldKey()));
                if (fits)
                {
                    exclaves++;
                    total += r.area();
                }
                claims.add(new PlannedClaim(in.claimId(), ClaimKind.EXCLAVE, in.worldKey(), r, !fits));
            }
            String name = countryName(main.ownerName(), cfg, n -> nameFree.test(n) && !used.contains(n.toLowerCase(Locale.ROOT)));
            used.add(name.toLowerCase(Locale.ROOT));
            plans.add(new Plan(e.getKey(), name, claims));
        }
        return plans;
    }

    // ------------------------------------------------------------------ run

    public @NotNull Summary run(@NotNull File countriesFolder)
    {
        List<Input> inputs = new ArrayList<>();
        Map<Long, Claim> gpClaims = new LinkedHashMap<>();
        for (Claim c : gp.dataStore.getClaims())
        {
            if (c.parent != null || c.ownerID == null || c.getID() == null || service.isCountryClaim(c)) continue;
            World w = c.getLesserBoundaryCorner().getWorld();
            if (w == null) continue;
            String ownerName = c.getOwnerName();
            inputs.add(new Input(c.getID(), c.ownerID, ownerName == null ? "country" : ownerName, GpBridge.worldKey(w), GpBridge.rectOf(c)));
            gpClaims.put(c.getID(), c);
        }
        if (inputs.isEmpty())
        {
            sql.setMeta(META_KEY, String.valueOf(System.currentTimeMillis()));
            return new Summary(0, 0, "");
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        File gpData = new File(gp.getDataFolder().getParentFile(), "GriefPreventionData");
        try
        {
            backup(gpData.toPath(), countriesFolder.toPath().resolve("gp-backup-" + stamp));
        }
        catch (IOException e)
        {
            log.log(Level.SEVERE, "GP import aborted: backup of " + gpData + " failed", e);
            return new Summary(0, 0, "backup failed: " + e.getMessage());
        }

        CountriesConfig cfg = service.cfg();
        List<Plan> plans = plan(inputs, cfg, service::nameFree);
        for (Plan p : plans) importedOwners.add(p.owner());
        List<String> report = new ArrayList<>();
        report.add("Countries GP import " + stamp + " (" + inputs.size() + " claims of " + plans.size() + " players)");
        int claimCount = 0;
        List<Country> created = new ArrayList<>();
        for (Plan plan : plans)
        {
            PlannedClaim mainPlan = plan.claims().get(0);
            Country country = new Country(service.newCountryId(), plan.name(), plan.owner(), mainPlan.worldKey(), System.currentTimeMillis());
            country.flags().putAll(cfg.country().defaultFlags());
            boolean over = false;
            for (PlannedClaim pc : plan.claims())
            {
                Claim claim = gpClaims.get(pc.claimId());
                if (claim == null) continue;
                if (service.bridge().resizeFullHeight(claim, pc.rect(), null).claim() == null)
                {
                    report.add("  claim " + pc.claimId() + " of " + plan.name() + ": could not be made full height (kept its depth)");
                }
                importTrust(claim, country, report);
                country.claims().add(new CountryClaim(pc.claimId(), country.id(), pc.kind(), pc.worldKey(), pc.rect(), pc.overLimit()));
                over |= pc.overLimit();
                claimCount++;
                World w = service.bridge().world(pc.worldKey());
                ProtectedZone zone = w == null ? null : cfg.zones().zoneFor(pc.worldKey(), GpBridge.environment(w));
                if (zone != null && zone.intersects(pc.rect()))
                {
                    report.add("  ZONE: " + plan.name() + " claim " + pc.claimId() + " " + pc.rect() + " intersects the protected zone of " + pc.worldKey());
                }
            }
            if (over) report.add("  OVER-LIMIT: " + plan.name() + " (" + country.claims().stream().filter(CountryClaim::overLimit).count() + " claim(s) flagged)");
            service.adopt(country);
            service.syncTrustOf(country);
            created.add(country);
        }
        for (int i = 0; i < created.size(); i++)
        {
            for (int j = i + 1; j < created.size(); j++)
            {
                double d = minDistance(created.get(i), created.get(j), cfg);
                if (d < cfg.founding().minDistance())
                {
                    report.add("  DISTANCE: " + created.get(i).name() + " and " + created.get(j).name() + " are " + Math.round(d) + " blocks apart (min " + cfg.founding().minDistance() + ")");
                }
            }
        }
        report.add("Created " + created.size() + " countries from " + claimCount + " claims.");
        File reportFile = new File(countriesFolder, "migration-report.txt");
        try
        {
            Files.write(reportFile.toPath(), report, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            log.log(Level.WARNING, "Could not write " + reportFile, e);
        }
        sql.setMeta(META_KEY, stamp);
        log.info("GP import: " + created.size() + " countries from " + claimCount + " claims; report in " + reportFile);
        return new Summary(created.size(), claimCount, reportFile.getPath());
    }

    private static double minDistance(Country a, Country b, CountriesConfig cfg)
    {
        double best = Double.MAX_VALUE;
        for (CountryClaim x : a.claims())
        {
            for (CountryClaim y : b.claims())
            {
                if (x.worldKey().equals(y.worldKey())) best = Math.min(best, x.rect().edgeDistance(y.rect(), cfg.founding().metric()));
            }
        }
        return best;
    }

    /** GP trust → roles: manager = officer, build = citizen, container/access = guest. Members already in another country are skipped. */
    private void importTrust(Claim claim, Country country, List<String> report)
    {
        ArrayList<String> builders = new ArrayList<>(), containers = new ArrayList<>(), accessors = new ArrayList<>(), managers = new ArrayList<>();
        claim.getPermissions(builders, containers, accessors, managers);
        addAll(country, managers, Role.OFFICER, report);
        addAll(country, builders, Role.CITIZEN, report);
        addAll(country, containers, Role.GUEST, report);
        addAll(country, accessors, Role.GUEST, report);
    }

    private void addAll(Country country, List<String> ids, Role role, List<String> report)
    {
        for (String s : ids)
        {
            UUID id;
            try
            {
                id = UUID.fromString(s);
            }
            catch (IllegalArgumentException e)
            {
                continue; // "public" and permission entries have no member equivalent
            }
            if (country.members().containsKey(id) || importedOwners.contains(id)) continue;
            if (service.ofMember(id) != null)
            {
                report.add("  TRUST: " + id + " is trusted in " + country.name() + " but already belongs to " + service.ofMember(id).name() + " (skipped)");
                continue;
            }
            country.members().put(id, role);
        }
    }

    private static void backup(Path from, Path to) throws IOException
    {
        if (!Files.isDirectory(from)) return;
        try (Stream<Path> walk = Files.walk(from))
        {
            for (Path p : (Iterable<Path>) walk::iterator)
            {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(target);
                else Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}
