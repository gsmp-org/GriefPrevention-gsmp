package dev.gsmp.countries.service;

import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.economy.BalanceCapService;
import dev.gsmp.countries.economy.EconomyGateway;
import dev.gsmp.countries.economy.LedgerType;
import dev.gsmp.countries.economy.Operation;
import dev.gsmp.countries.economy.Stores;
import dev.gsmp.countries.economy.TransactionService;
import dev.gsmp.countries.economy.TxResult;
import dev.gsmp.countries.geometry.Direction;
import dev.gsmp.countries.geometry.ProtectedZone;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.gp.GpBridge;
import dev.gsmp.countries.i18n.Lang;
import dev.gsmp.countries.model.ClaimKind;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryClaim;
import dev.gsmp.countries.model.CountryFlag;
import dev.gsmp.countries.model.Role;
import dev.gsmp.countries.storage.SqlStorage;
import dev.gsmp.countries.storage.WriteBehind;
import dev.gsmp.countries.territory.Actor;
import dev.gsmp.countries.territory.ExclavePlan;
import dev.gsmp.countries.territory.Failure;
import dev.gsmp.countries.territory.Fmt;
import dev.gsmp.countries.territory.PricingService;
import dev.gsmp.countries.territory.ReservationBook;
import dev.gsmp.countries.territory.Result;
import dev.gsmp.countries.territory.TerritoryValidator;
import dev.gsmp.countries.territory.TerritoryView;
import com.griefprevention.visualization.BoundaryVisualization;
import com.griefprevention.visualization.VisualizationType;
import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.ClaimPermission;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Country rules and flows. Main thread only. Money always goes through {@link TransactionService}; land is changed
 * through {@link GpBridge}; storage is written behind with immutable snapshots.
 */
public final class CountryService
{
    private record Pending(Runnable action, long expiresAt) {}

    private record Invite(long countryId, UUID from, long expiresAt) {}

    /** Per-player shovel memory: last two clicks for founding, and the exclave selection state. */
    private static final class Session
    {
        final List<long[]> clicks = new ArrayList<>(); // x, z, time millis
        String clickWorld;
        boolean exclaveMode;
        int[] cornerA, cornerB;
        String exclaveWorld;
    }

    private final GpBridge bridge;
    private final Supplier<CountriesConfig> config;
    private final Lang lang;
    private final TransactionService tx;
    private final BalanceCapService caps;
    private final Stores.CapStore capStore;
    private final EconomyGateway gateway;
    private final SqlStorage sql;
    private final WriteBehind writeBehind;
    private final ReservationBook book;
    private final Logger log;
    private final java.util.function.LongSupplier clock;

    private final Map<Long, Country> countries = new LinkedHashMap<>();
    private final Map<String, Country> byName = new HashMap<>();
    private final Map<Long, Country> byClaim = new HashMap<>();
    private final Map<UUID, Country> byMember = new HashMap<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<UUID, Invite> invites = new HashMap<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private long nextId = 1;

    public CountryService(@NotNull GpBridge bridge, @NotNull Supplier<CountriesConfig> config, @NotNull Lang lang,
                          @NotNull TransactionService tx, @NotNull BalanceCapService caps, @NotNull Stores.CapStore capStore,
                          @NotNull EconomyGateway gateway, @NotNull SqlStorage sql, @NotNull WriteBehind writeBehind,
                          @NotNull ReservationBook book, @NotNull Logger log, @NotNull java.util.function.LongSupplier clock)
    {
        this.bridge = bridge;
        this.config = config;
        this.lang = lang;
        this.tx = tx;
        this.caps = caps;
        this.capStore = capStore;
        this.gateway = gateway;
        this.sql = sql;
        this.writeBehind = writeBehind;
        this.book = book;
        this.log = log;
        this.clock = clock;
    }

    // ================================================================== registry

    public void load(@NotNull List<Country> loaded)
    {
        for (Country c : loaded)
        {
            register(c);
            nextId = Math.max(nextId, c.id() + 1);
            for (CountryClaim cc : c.claims())
            {
                Claim gp = bridge.claim(cc.claimId());
                if (gp == null) log.warning("Country " + c.name() + " lists claim " + cc.claimId() + " that GriefPrevention no longer has");
                else bridge.setExplosions(gp, "true".equals(c.flags().get("explosions")));
            }
        }
        log.info("Loaded " + countries.size() + " countries");
    }

    private void register(Country c)
    {
        countries.put(c.id(), c);
        byName.put(c.name().toLowerCase(Locale.ROOT), c);
        for (CountryClaim cc : c.claims()) byClaim.put(cc.claimId(), c);
        for (UUID m : c.members().keySet()) byMember.put(m, c);
    }

    private void unregister(Country c)
    {
        countries.remove(c.id());
        byName.remove(c.name().toLowerCase(Locale.ROOT));
        for (CountryClaim cc : c.claims()) byClaim.remove(cc.claimId());
        for (UUID m : c.members().keySet()) byMember.remove(m, c);
    }

    private void persist(Country c)
    {
        var snapshot = c.snapshot(false);
        writeBehind.mark("country:" + c.id(), () -> sql.writeCountry(snapshot));
    }

    private void persistDeleted(Country c)
    {
        var snapshot = c.snapshot(true);
        writeBehind.mark("country:" + c.id(), () -> sql.writeCountry(snapshot));
    }

    public @NotNull CountriesConfig cfg()
    {
        return config.get();
    }

    public @NotNull Lang lang()
    {
        return lang;
    }

    public @NotNull GpBridge bridge()
    {
        return bridge;
    }

    public @NotNull List<Country> all()
    {
        return List.copyOf(countries.values());
    }

    public @Nullable Country byName(@NotNull String name)
    {
        return byName.get(name.toLowerCase(Locale.ROOT));
    }

    public @Nullable Country byClaimId(long claimId)
    {
        return byClaim.get(claimId);
    }

    public @Nullable Country ofMember(@NotNull UUID player)
    {
        return byMember.get(player);
    }

    public boolean isCountryClaim(@NotNull Claim claim)
    {
        return claim.parent == null ? byClaim.containsKey(claim.getID()) : claim.parent.getID() != null && byClaim.containsKey(claim.parent.getID());
    }

    public @Nullable Country countryAt(@NotNull Claim claim)
    {
        Claim top = claim.parent != null ? claim.parent : claim;
        return top.getID() == null ? null : byClaim.get(top.getID());
    }

    private int ownedCount(UUID player)
    {
        int n = 0;
        for (Country c : countries.values()) if (c.owner().equals(player)) n++;
        return n;
    }

    /** The country a command should act on: the one at the player's feet if they belong to it, else their own. */
    public @Nullable Country resolve(@NotNull Player p)
    {
        Claim here = bridge.claimAt(p.getLocation());
        if (here != null)
        {
            Country c = countryAt(here);
            if (c != null && c.roleOf(p.getUniqueId()) != null) return c;
        }
        return byMember.get(p.getUniqueId());
    }

    // ================================================================== plumbing

    private TerritoryView territory()
    {
        return book.combined(bridge.view(byClaim::get));
    }

    private TerritoryValidator validator()
    {
        return new TerritoryValidator(cfg(), territory());
    }

    private PricingService pricing()
    {
        return new PricingService(cfg());
    }

    private CountriesConfig.Limits limitsFor(Player p, @Nullable Country c)
    {
        CountriesConfig.Limits l = cfg().limitsFor(p::hasPermission);
        if (c == null) return l;
        Map<String, String> f = c.flags();
        return new CountriesConfig.Limits(
                num(f, "limit.max-total-area", l.maxTotalArea()), (int) num(f, "limit.max-side-length", l.maxSideLength()),
                (int) num(f, "limit.min-side-length", l.minSideLength()), (int) num(f, "limit.max-exclaves", l.maxExclaves()),
                num(f, "limit.max-exclave-area", l.maxExclaveArea()));
    }

    private static long num(Map<String, String> m, String key, long def)
    {
        try
        {
            return m.containsKey(key) ? Long.parseLong(m.get(key)) : def;
        }
        catch (NumberFormatException e)
        {
            return def;
        }
    }

    private Actor actor(Player p, @Nullable Country c)
    {
        return new Actor(p.getUniqueId(), limitsFor(p, c), p.hasPermission("countries.bypass.zones"),
                p.hasPermission("countries.bypass.distance"), p.hasPermission("countries.bypass.limits"));
    }

    private String money(BigDecimal a)
    {
        return gateway.available() ? gateway.format(a) : a.toPlainString();
    }

    private void sendFailure(CommandSender to, Failure f)
    {
        lang.send(to, f.key(), f.args());
    }

    private String nameOf(UUID id)
    {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n != null ? n : id.toString().substring(0, 8);
    }

    private @Nullable UUID memberByName(Country c, String name)
    {
        for (UUID id : c.members().keySet()) if (nameOf(id).equalsIgnoreCase(name)) return id;
        return null;
    }

    public @NotNull List<String> memberNames(@Nullable Country c)
    {
        if (c == null) return List.of();
        return c.members().keySet().stream().map(this::nameOf).toList();
    }

    public @NotNull List<String> countryNames()
    {
        return countries.values().stream().map(Country::name).toList();
    }

    private boolean needRole(Player p, Country c, Role min)
    {
        Role r = c.roleOf(p.getUniqueId());
        if (r != null && r.rank() >= min.rank()) return true;
        if (p.hasPermission("countries.admin")) return true;
        lang.send(p, min == Role.OWNER ? "err.not-owner" : "err.not-officer");
        return false;
    }

    private @Nullable Country requireCountry(Player p)
    {
        Country c = resolve(p);
        if (c == null) lang.send(p, "err.no-country");
        return c;
    }

    private UUID payer(Player actor, Country c)
    {
        if (cfg().economy().officersPaySelf() && !actor.getUniqueId().equals(c.owner())) return actor.getUniqueId();
        return c.owner();
    }

    private boolean queue(Player p, Runnable action)
    {
        pending.put(p.getUniqueId(), new Pending(action, clock.getAsLong() + cfg().confirmTimeoutSeconds() * 1000L));
        return true;
    }

    public void confirm(Player p)
    {
        Pending pend = pending.remove(p.getUniqueId());
        if (pend == null)
        {
            lang.send(p, "confirm.none");
            return;
        }
        if (pend.expiresAt() < clock.getAsLong())
        {
            lang.send(p, "confirm.expired");
            return;
        }
        pend.action().run();
    }

    public void cancel(Player p)
    {
        lang.send(p, pending.remove(p.getUniqueId()) != null ? "confirm.cancelled" : "confirm.none");
        Session s = sessions.get(p.getUniqueId());
        if (s != null && s.exclaveMode)
        {
            s.exclaveMode = false;
            s.cornerA = s.cornerB = null;
        }
    }

    private void report(Player p, TxResult r, @Nullable UUID payer, BigDecimal price, Runnable onOk)
    {
        switch (r.outcome())
        {
            case COMMITTED -> onOk.run();
            case BUSY -> lang.send(p, "tx.busy");
            case NO_ECONOMY -> lang.send(p, "tx.no-economy");
            case REJECTED -> sendFailure(p, r.failure());
            case INSUFFICIENT_FUNDS -> gateway.balance(payer != null ? payer : p.getUniqueId()).whenComplete((bal, err) -> Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("GriefPrevention"), () ->
                    lang.send(p, "tx.not-enough-money", "balance", err == null ? money(bal) : "?", "price", money(price))));
            case FAILED_REFUNDED -> lang.send(p, "tx.failed-refunded", "reason", r.detail());
            case FAILED_REFUND_FAILED -> lang.send(p, "tx.failed-refund-failed", "id", String.valueOf(r.ledgerId()));
            default -> lang.send(p, "tx.failed", "reason", r.detail());
        }
    }

    private void show(Player p, Claim claim)
    {
        BoundaryVisualization.visualizeClaim(p, claim, VisualizationType.CLAIM);
    }

    // ================================================================== founding

    private @Nullable Rect chooseFoundingRect(Player p)
    {
        Session s = sessions.get(p.getUniqueId());
        CountriesConfig cfg = cfg();
        if (s != null && s.clicks.size() >= 2 && GpBridge.worldKey(p.getWorld()).equals(s.clickWorld))
        {
            long[] a = s.clicks.get(s.clicks.size() - 2), b = s.clicks.get(s.clicks.size() - 1);
            if (clock.getAsLong() - Math.min(a[2], b[2]) < 5 * 60_000L && !(a[0] == b[0] && a[1] == b[1]))
            {
                return Rect.ofCorners((int) a[0], (int) a[1], (int) b[0], (int) b[1]);
            }
        }
        return Rect.centered(p.getLocation().getBlockX(), p.getLocation().getBlockZ(), cfg.founding().initialSize());
    }

    public void found(Player p, String name)
    {
        CountriesConfig cfg = cfg();
        if (!p.hasPermission("countries.create"))
        {
            lang.send(p, "err.no-permission");
            return;
        }
        Country current = byMember.get(p.getUniqueId());
        if (current != null && !current.owner().equals(p.getUniqueId()))
        {
            lang.send(p, "err.already-member", "country", current.name());
            return;
        }
        World w = p.getWorld();
        Rect rect = chooseFoundingRect(p);
        String wk = GpBridge.worldKey(w);
        Optional<Failure> f = validator().validateFounding(actor(p, null), wk, GpBridge.environment(w), rect, name, ownedCount(p.getUniqueId()), this::nameTaken);
        if (f.isPresent())
        {
            sendFailure(p, f.get());
            return;
        }
        BigDecimal price = pricing().foundingCost();
        Runnable go = () -> executeFounding(p, name, rect, price);
        if (cfg.confirmRequired() && price.signum() > 0)
        {
            queue(p, go);
            lang.send(p, "confirm.found", "name", name, "price", money(price), "area", Fmt.num(rect.area()), "size", rect.width() + "x" + rect.depth(), "seconds", String.valueOf(cfg.confirmTimeoutSeconds()));
        }
        else if (cfg.confirmRequired())
        {
            queue(p, go);
            lang.send(p, "confirm.found-free", "name", name, "area", Fmt.num(rect.area()), "seconds", String.valueOf(cfg.confirmTimeoutSeconds()));
        }
        else go.run();
    }

    private boolean nameTaken(String name)
    {
        return byName.containsKey(name.toLowerCase(Locale.ROOT)) || book.hasLabel(name);
    }

    private void executeFounding(Player p, String name, Rect rect, BigDecimal price)
    {
        World w = p.getWorld();
        String wk = GpBridge.worldKey(w);
        UUID id = p.getUniqueId();
        var op = new Operation()
        {
            ReservationBook.Reservation res;
            Country created;

            @Override
            public Optional<Failure> begin()
            {
                Optional<Failure> f = validator().validateFounding(actor(p, null), wk, GpBridge.environment(w), rect, name, ownedCount(id), CountryService.this::nameTaken);
                if (f.isEmpty()) res = book.reserve(id, wk, rect, name, null);
                return f;
            }

            @Override
            public void apply()
            {
                GpBridge.Created c = bridge.createFullHeight(w, rect, id, p);
                if (c.claim() == null) throw new IllegalStateException("GP claim not created: " + c.fail());
                Country country = new Country(nextId++, name, id, wk, clock.getAsLong());
                country.flags().putAll(cfg().country().defaultFlags());
                country.claims().add(new CountryClaim(c.claim().getID(), country.id(), ClaimKind.MAIN, wk, rect, false));
                register(country);
                bridge.setExplosions(c.claim(), "true".equals(country.flags().get("explosions")));
                persist(country);
                created = country;
            }

            @Override
            public void end()
            {
                book.release(res);
            }
        };
        tx.purchase(id, LedgerType.FOUNDING, price, null, Map.of("name", name, "world", wk, "rect", rectJson(rect)), op).whenComplete((r, e) -> sync(() ->
        {
            if (e != null)
            {
                log.log(java.util.logging.Level.SEVERE, "founding failed", e);
                lang.send(p, "tx.failed", "reason", "internal error");
                return;
            }
            report(p, r, id, price, () ->
            {
                lang.send(p, "founded", "name", name, "price", money(price), "area", Fmt.num(rect.area()));
                Country c = byName(name);
                if (c != null)
                {
                    c.main().map(cc -> bridge.claim(cc.claimId())).ifPresent(gc -> show(p, gc));
                    if (cfg().founding().broadcast())
                    {
                        for (Player other : Bukkit.getOnlinePlayers()) lang.send(other, "founded-broadcast", "name", name, "player", p.getName());
                    }
                }
            });
        }));
    }

    private static String rectJson(Rect r)
    {
        return r.minX() + "," + r.minZ() + "," + r.maxX() + "," + r.maxZ();
    }

    private void sync(Runnable r)
    {
        Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("GriefPrevention"), r);
    }

    // ================================================================== resize: expand / shrink / shovel

    public void resizeCommand(Player p, Direction dir, int blocks, boolean grow)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OFFICER)) return;
        CountryClaim claim = targetClaim(p, c);
        if (claim == null)
        {
            lang.send(p, "err.no-country");
            return;
        }
        if (blocks <= 0 || blocks > 100_000)
        {
            lang.send(p, "err.bad-number");
            return;
        }
        Rect newRect;
        try
        {
            newRect = claim.rect().expand(dir, grow ? blocks : -blocks);
        }
        catch (IllegalArgumentException e)
        {
            lang.send(p, "err.shrink-too-much");
            return;
        }
        resizeFlow(p, c, claim, newRect);
    }

    private @Nullable CountryClaim targetClaim(Player p, Country c)
    {
        Claim here = bridge.claimAt(p.getLocation());
        if (here != null)
        {
            Claim top = here.parent != null ? here.parent : here;
            Optional<CountryClaim> cc = c.claimById(top.getID());
            if (cc.isPresent()) return cc.get();
        }
        return c.main().orElse(null);
    }

    /** Validates, prices and (after confirmation) applies a new rectangle for one claim. */
    public void resizeFlow(Player p, Country c, CountryClaim claim, Rect newRect)
    {
        CountriesConfig cfg = cfg();
        World w = bridge.world(claim.worldKey());
        if (w == null)
        {
            lang.send(p, "err.world-disabled", "world", claim.worldKey());
            return;
        }
        Actor actor = actor(p, c);
        Optional<Failure> f = validator().validateResize(actor, GpBridge.environment(w), c, claim, newRect);
        if (f.isPresent())
        {
            sendFailure(p, f.get());
            return;
        }
        PricingService.Quote q = pricing().quoteResize(c.totalArea(), claim.rect().area(), newRect.area(), actor.limits().maxTotalArea());
        Runnable go = () -> executeResize(p, c.id(), claim.claimId(), newRect, q);
        if (cfg.confirmRequired() && !q.isFree())
        {
            queue(p, go);
            if (q.charge().signum() > 0)
                lang.send(p, "confirm.expand", "price", money(q.charge()), "added", Fmt.num(q.addedArea()), "area", Fmt.num(newRect.area()), "seconds", String.valueOf(cfg.confirmTimeoutSeconds()));
            else
                lang.send(p, "confirm.shrink", "refund", money(q.refund()), "removed", Fmt.num(q.removedArea()), "area", Fmt.num(newRect.area()), "seconds", String.valueOf(cfg.confirmTimeoutSeconds()));
        }
        else go.run();
    }

    private void executeResize(Player p, long countryId, long claimId, Rect newRect, PricingService.Quote q)
    {
        Country c = countries.get(countryId);
        if (c == null) return;
        Optional<CountryClaim> existing = c.claimById(claimId);
        Claim gpClaim = bridge.claim(claimId);
        if (existing.isEmpty() || gpClaim == null)
        {
            lang.send(p, "err.no-country");
            return;
        }
        CountryClaim claim = existing.get();
        World w = bridge.world(claim.worldKey());
        UUID payer = payer(p, c);
        var op = new Operation()
        {
            ReservationBook.Reservation res;

            @Override
            public Optional<Failure> begin()
            {
                Optional<Failure> f = validator().validateResize(actor(p, c), GpBridge.environment(w), c, claim, newRect);
                if (f.isEmpty() && newRect.area() > claim.rect().area()) res = book.reserve(p.getUniqueId(), claim.worldKey(), newRect, c.name(), c.id());
                return f;
            }

            @Override
            public void apply()
            {
                GpBridge.Created r = bridge.resizeFullHeight(gpClaim, newRect, p);
                if (r.claim() == null) throw new IllegalStateException("GP resize failed: " + r.fail());
                c.replaceClaim(claim.withRect(newRect));
                persist(c);
            }

            @Override
            public void end()
            {
                book.release(res);
            }
        };
        Map<String, String> payload = Map.of("country", c.name(), "claim", String.valueOf(claimId), "to", rectJson(newRect), "from", rectJson(claim.rect()));
        var future = q.refund().signum() > 0
                ? tx.payout(payer, LedgerType.SHRINK_REFUND, q.refund(), c.id(), payload, op)
                : tx.purchase(payer, LedgerType.EXPANSION, q.charge(), c.id(), payload, op);
        future.whenComplete((r, e) -> sync(() ->
        {
            if (e != null)
            {
                log.log(java.util.logging.Level.SEVERE, "resize failed", e);
                lang.send(p, "tx.failed", "reason", "internal error");
                return;
            }
            BigDecimal amount = q.refund().signum() > 0 ? q.refund() : q.charge();
            report(p, r, payer, amount, () ->
            {
                lang.send(p, q.refund().signum() > 0 ? "shrunk" : "expanded", "price", money(amount), "refund", money(amount),
                        "area", Fmt.num(newRect.area()), "total", Fmt.num(c.totalArea()));
                Claim g = bridge.claim(claimId);
                if (g != null) show(p, g);
            });
        }));
    }

    /** Called from the GP shovel resize hook. Returns true when the claim belongs to a country (GP must not resize). */
    public boolean interceptShovelResize(Player p, Claim claim, int x1, int x2, int z1, int z2)
    {
        Country c = byClaim.get(claim.getID());
        if (c == null) return false;
        if (!needRole(p, c, Role.OFFICER)) return true;
        Optional<CountryClaim> cc = c.claimById(claim.getID());
        if (cc.isEmpty()) return true;
        resizeFlow(p, c, cc.get(), Rect.ofCorners(x1, z1, x2, z2));
        return true;
    }

    // ================================================================== exclaves

    private Session session(Player p)
    {
        return sessions.computeIfAbsent(p.getUniqueId(), k -> new Session());
    }

    public void exclaveSelect(Player p)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OFFICER)) return;
        if (!p.hasPermission("countries.exclave"))
        {
            lang.send(p, "err.no-permission");
            return;
        }
        Session s = session(p);
        s.exclaveMode = true;
        s.cornerA = s.cornerB = null;
        s.exclaveWorld = GpBridge.worldKey(p.getWorld());
        lang.send(p, "exclave.select-on");
    }

    /** Shovel clicks. Records founding corners; consumes the click while an exclave is being selected. */
    public boolean onShovelClick(Player p, org.bukkit.block.Block block, org.bukkit.event.block.Action action)
    {
        Session s = session(p);
        String wk = GpBridge.worldKey(block.getWorld());
        if (s.exclaveMode)
        {
            boolean left = action == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK;
            int[] corner = {block.getX(), block.getZ()};
            if (!wk.equals(s.exclaveWorld))
            {
                lang.send(p, "err.exclave-world");
                return true;
            }
            if (left) s.cornerA = corner; else s.cornerB = corner;
            lang.send(p, left ? "exclave.corner1" : "exclave.corner2", "x", String.valueOf(corner[0]), "z", String.valueOf(corner[1]));
            if (s.cornerA != null && s.cornerB != null) exclaveInfo(p);
            return true;
        }
        if (!wk.equals(s.clickWorld))
        {
            s.clicks.clear();
            s.clickWorld = wk;
        }
        s.clicks.add(new long[]{block.getX(), block.getZ(), clock.getAsLong()});
        while (s.clicks.size() > 2) s.clicks.remove(0);
        return false;
    }

    private @Nullable Rect exclaveRect(Player p)
    {
        Session s = sessions.get(p.getUniqueId());
        if (s == null || !s.exclaveMode)
        {
            lang.send(p, "exclave.not-selecting");
            return null;
        }
        if (s.cornerA == null || s.cornerB == null)
        {
            lang.send(p, "exclave.need-corners");
            return null;
        }
        return Rect.ofCorners(s.cornerA[0], s.cornerA[1], s.cornerB[0], s.cornerB[1]);
    }

    private @Nullable ExclavePlan planExclave(Player p, Country c, Rect rect)
    {
        Session s = sessions.get(p.getUniqueId());
        String wk = s != null && s.exclaveWorld != null ? s.exclaveWorld : GpBridge.worldKey(p.getWorld());
        World w = bridge.world(wk);
        if (w == null) return null;
        Result<ExclavePlan> r = validator().validateExclave(actor(p, c), GpBridge.environment(w), c, wk, rect);
        if (!r.isOk())
        {
            sendFailure(p, r.failure());
            return null;
        }
        return r.value();
    }

    public void exclaveInfo(Player p)
    {
        Country c = requireCountry(p);
        if (c == null) return;
        Rect rect = exclaveRect(p);
        if (rect == null) return;
        ExclavePlan plan = planExclave(p, c, rect);
        if (plan == null) return;
        lang.send(p, plan.mergeTarget() != null ? "exclave.info-merge" : "exclave.info", "area", Fmt.num(plan.addedArea()),
                "size", rect.width() + "x" + rect.depth(), "price", money(pricing().exclavePrice(plan.addedArea())));
    }

    public void exclaveBuy(Player p)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OFFICER)) return;
        Rect rect = exclaveRect(p);
        if (rect == null) return;
        ExclavePlan plan = planExclave(p, c, rect);
        if (plan == null) return;
        BigDecimal price = pricing().exclavePrice(plan.addedArea());
        String wk = sessions.get(p.getUniqueId()).exclaveWorld;
        Runnable go = () -> executeExclave(p, c.id(), wk, rect, price);
        if (cfg().confirmRequired())
        {
            queue(p, go);
            lang.send(p, "confirm.exclave", "price", money(price), "area", Fmt.num(plan.addedArea()), "seconds", String.valueOf(cfg().confirmTimeoutSeconds()));
        }
        else go.run();
    }

    private void executeExclave(Player p, long countryId, String wk, Rect rect, BigDecimal price)
    {
        Country c = countries.get(countryId);
        World w = bridge.world(wk);
        if (c == null || w == null) return;
        UUID payer = payer(p, c);
        var op = new Operation()
        {
            ReservationBook.Reservation res;
            ExclavePlan plan;

            @Override
            public Optional<Failure> begin()
            {
                Result<ExclavePlan> r = validator().validateExclave(actor(p, c), GpBridge.environment(w), c, wk, rect);
                if (!r.isOk()) return Optional.of(r.failure());
                plan = r.value();
                res = book.reserve(p.getUniqueId(), wk, plan.resultRect(), c.name(), c.id());
                return Optional.empty();
            }

            @Override
            public void apply()
            {
                if (plan.mergeTarget() == null)
                {
                    GpBridge.Created cr = bridge.createFullHeight(w, plan.resultRect(), c.owner(), p);
                    if (cr.claim() == null) throw new IllegalStateException("GP claim not created: " + cr.fail());
                    CountryClaim cc = new CountryClaim(cr.claim().getID(), c.id(), ClaimKind.EXCLAVE, wk, plan.resultRect(), false);
                    c.claims().add(cc);
                    byClaim.put(cc.claimId(), c);
                    bridge.applyMembers(cr.claim(), c, guestLevel());
                    bridge.setExplosions(cr.claim(), "true".equals(c.flags().get("explosions")));
                }
                else
                {
                    Claim target = bridge.claim(plan.mergeTarget().claimId());
                    if (target == null) throw new IllegalStateException("merge target missing");
                    GpBridge.Created cr = bridge.resizeFullHeight(target, plan.resultRect(), p);
                    if (cr.claim() == null) throw new IllegalStateException("GP merge failed: " + cr.fail());
                    c.replaceClaim(plan.mergeTarget().withRect(plan.resultRect()));
                }
                persist(c);
            }

            @Override
            public void end()
            {
                book.release(res);
            }
        };
        tx.purchase(payer, LedgerType.EXCLAVE, price, c.id(), Map.of("country", c.name(), "world", wk, "rect", rectJson(rect)), op).whenComplete((r, e) -> sync(() ->
        {
            if (e != null)
            {
                log.log(java.util.logging.Level.SEVERE, "exclave failed", e);
                lang.send(p, "tx.failed", "reason", "internal error");
                return;
            }
            report(p, r, payer, price, () ->
            {
                Session s = sessions.get(p.getUniqueId());
                if (s != null)
                {
                    s.exclaveMode = false;
                    s.cornerA = s.cornerB = null;
                }
                lang.send(p, "exclave.bought", "price", money(price), "total", Fmt.num(c.totalArea()));
            });
        }));
    }

    public void exclaveList(Player p)
    {
        Country c = requireCountry(p);
        if (c == null) return;
        List<CountryClaim> ex = c.exclaves();
        lang.send(p, "exclave.list-header", "count", String.valueOf(ex.size()), "limit", String.valueOf(limitsFor(p, c).maxExclaves()));
        int i = 1;
        for (CountryClaim e : ex)
        {
            lang.send(p, "exclave.list-entry", "n", String.valueOf(i++), "world", e.worldKey(), "x", String.valueOf(e.rect().minX()), "z", String.valueOf(e.rect().minZ()),
                    "size", e.rect().width() + "x" + e.rect().depth());
        }
    }

    /** Abandons the exclave the player stands in. Refund is the shrink refund for its area. */
    public void exclaveAbandon(Player p)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OWNER)) return;
        Claim here = bridge.claimAt(p.getLocation());
        Optional<CountryClaim> cc = here == null ? Optional.empty() : c.claimById((here.parent != null ? here.parent : here).getID());
        if (cc.isEmpty() || cc.get().kind() != ClaimKind.EXCLAVE)
        {
            lang.send(p, "exclave.not-in");
            return;
        }
        CountryClaim claim = cc.get();
        BigDecimal refund = pricing().shrinkRefund(claim.rect().area());
        Runnable go = () ->
        {
            var op = new Operation()
            {
                @Override public Optional<Failure> begin() { return c.claimById(claim.claimId()).isPresent() ? Optional.empty() : Optional.of(Failure.of("err.no-country")); }

                @Override
                public void apply()
                {
                    Claim g = bridge.claim(claim.claimId());
                    if (g != null) bridge.deleteClaim(g);
                    c.removeClaim(claim.claimId());
                    byClaim.remove(claim.claimId());
                    persist(c);
                }

                @Override public void end() {}
            };
            tx.payout(c.owner(), LedgerType.SHRINK_REFUND, refund, c.id(), Map.of("country", c.name(), "claim", String.valueOf(claim.claimId()), "abandon", "exclave"), op).whenComplete((r, e) -> sync(() ->
                    report(p, r, c.owner(), refund, () -> lang.send(p, "exclave.abandoned", "refund", money(refund)))));
        };
        if (cfg().confirmRequired())
        {
            queue(p, go);
            lang.send(p, "confirm.exclave-abandon", "refund", money(refund), "area", Fmt.num(claim.rect().area()), "seconds", String.valueOf(cfg().confirmTimeoutSeconds()));
        }
        else go.run();
    }

    // ================================================================== disband / transfer

    public void disband(Player p)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OWNER)) return;
        Runnable go = () -> sql.netSpent(c.id()).whenComplete((spent, err) -> sync(() ->
        {
            BigDecimal refund = err != null ? BigDecimal.ZERO : pricing().disbandRefund(spent);
            var op = new Operation()
            {
                @Override public Optional<Failure> begin() { return countries.containsKey(c.id()) ? Optional.empty() : Optional.of(Failure.of("err.no-country")); }

                @Override
                public void apply()
                {
                    removeCountryAndClaims(c);
                }

                @Override public void end() {}
            };
            tx.payout(c.owner(), LedgerType.DISBAND_REFUND, refund, c.id(), Map.of("country", c.name()), op).whenComplete((r, e) -> sync(() ->
                    report(p, r, c.owner(), refund, () ->
                    {
                        lang.send(p, "disbanded", "name", c.name(), "refund", money(refund));
                    })));
        }));
        if (cfg().confirmRequired())
        {
            queue(p, go);
            lang.send(p, "confirm.disband", "name", c.name(), "seconds", String.valueOf(cfg().confirmTimeoutSeconds()));
        }
        else go.run();
    }

    private void removeCountryAndClaims(Country c)
    {
        for (CountryClaim cc : List.copyOf(c.claims()))
        {
            Claim g = bridge.claim(cc.claimId());
            byClaim.remove(cc.claimId());
            if (g != null) bridge.deleteClaim(g);
        }
        unregister(c);
        persistDeleted(c);
    }

    /** Admin delete: no refund. */
    public boolean adminDelete(String name)
    {
        Country c = byName(name);
        if (c == null) return false;
        removeCountryAndClaims(c);
        return true;
    }

    public void transfer(Player p, String targetName)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OWNER)) return;
        UUID target = memberByName(c, targetName);
        if (target == null || target.equals(c.owner()))
        {
            lang.send(p, "err.not-member", "player", targetName);
            return;
        }
        Runnable go = () ->
        {
            for (CountryClaim cc : c.claims())
            {
                Claim g = bridge.claim(cc.claimId());
                if (g != null && !bridge.transferOwner(g, target)) log.warning("claim " + cc.claimId() + " could not change owner");
            }
            c.transferTo(target);
            for (CountryClaim cc : c.claims())
            {
                Claim g = bridge.claim(cc.claimId());
                if (g != null) bridge.applyMembers(g, c, guestLevel());
            }
            persist(c);
            lang.send(p, "transferred", "player", nameOf(target), "name", c.name());
            Player tp = Bukkit.getPlayer(target);
            if (tp != null) lang.send(tp, "transferred-to-you", "name", c.name());
        };
        if (cfg().confirmRequired())
        {
            queue(p, go);
            lang.send(p, "confirm.transfer", "player", nameOf(target), "name", c.name(), "seconds", String.valueOf(cfg().confirmTimeoutSeconds()));
        }
        else go.run();
    }

    // ================================================================== members

    private ClaimPermission guestLevel()
    {
        return cfg().country().guestTrust() == CountriesConfig.GuestTrust.CONTAINER ? ClaimPermission.Container : ClaimPermission.Access;
    }

    private void syncTrust(Country c)
    {
        for (CountryClaim cc : c.claims())
        {
            Claim g = bridge.claim(cc.claimId());
            if (g != null) bridge.applyMembers(g, c, guestLevel());
        }
        persist(c);
    }

    public void invite(Player p, String targetName)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OFFICER)) return;
        Player t = Bukkit.getPlayerExact(targetName);
        if (t == null)
        {
            lang.send(p, "err.player-offline", "player", targetName);
            return;
        }
        if (byMember.containsKey(t.getUniqueId()))
        {
            lang.send(p, "err.target-in-country", "player", t.getName());
            return;
        }
        invites.put(t.getUniqueId(), new Invite(c.id(), p.getUniqueId(), clock.getAsLong() + 5 * 60_000L));
        lang.send(p, "invited", "player", t.getName(), "name", c.name());
        lang.send(t, "invite-received", "name", c.name(), "player", p.getName());
    }

    public void accept(Player p)
    {
        Invite inv = invites.remove(p.getUniqueId());
        Country c = inv == null ? null : countries.get(inv.countryId());
        if (inv == null || c == null || inv.expiresAt() < clock.getAsLong())
        {
            lang.send(p, "err.no-invite");
            return;
        }
        if (byMember.containsKey(p.getUniqueId()))
        {
            lang.send(p, "err.already-member", "country", byMember.get(p.getUniqueId()).name());
            return;
        }
        c.members().put(p.getUniqueId(), Role.CITIZEN);
        byMember.put(p.getUniqueId(), c);
        syncTrust(c);
        lang.send(p, "joined", "name", c.name());
        Player owner = Bukkit.getPlayer(inv.from());
        if (owner != null) lang.send(owner, "member-joined", "player", p.getName());
    }

    public void leave(Player p)
    {
        Country c = byMember.get(p.getUniqueId());
        if (c == null)
        {
            lang.send(p, "err.no-country");
            return;
        }
        if (c.owner().equals(p.getUniqueId()))
        {
            lang.send(p, "err.owner-cannot-leave");
            return;
        }
        c.members().remove(p.getUniqueId());
        byMember.remove(p.getUniqueId());
        syncTrust(c);
        lang.send(p, "left", "name", c.name());
    }

    public void kick(Player p, String targetName)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OFFICER)) return;
        UUID t = memberByName(c, targetName);
        if (t == null)
        {
            lang.send(p, "err.not-member", "player", targetName);
            return;
        }
        Role mine = c.roleOf(p.getUniqueId()) == null ? Role.OWNER : c.roleOf(p.getUniqueId());
        if (!mine.outranks(c.roleOf(t)))
        {
            lang.send(p, "err.cannot-manage", "player", targetName);
            return;
        }
        c.members().remove(t);
        byMember.remove(t);
        syncTrust(c);
        lang.send(p, "kicked", "player", nameOf(t));
        Player tp = Bukkit.getPlayer(t);
        if (tp != null) lang.send(tp, "you-were-kicked", "name", c.name());
    }

    public void changeRole(Player p, String targetName, boolean promote)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OFFICER)) return;
        UUID t = memberByName(c, targetName);
        if (t == null)
        {
            lang.send(p, "err.not-member", "player", targetName);
            return;
        }
        Role mine = c.roleOf(p.getUniqueId()) == null ? Role.OWNER : c.roleOf(p.getUniqueId());
        Role theirs = c.roleOf(t);
        Role next = promote ? switch (theirs) { case GUEST -> Role.CITIZEN; case CITIZEN -> Role.OFFICER; default -> null; }
                : switch (theirs) { case OFFICER -> Role.CITIZEN; case CITIZEN -> Role.GUEST; default -> null; };
        // officers can only manage ranks strictly below themselves and cannot create new officers
        if (next == null || !mine.outranks(theirs) || next.rank() >= mine.rank())
        {
            lang.send(p, "err.cannot-manage", "player", targetName);
            return;
        }
        c.members().put(t, next);
        syncTrust(c);
        lang.send(p, promote ? "promoted" : "demoted", "player", nameOf(t), "role", next.name());
    }

    // ================================================================== flags

    public void setFlag(Player p, String flag, String value)
    {
        Country c = requireCountry(p);
        if (c == null || !needRole(p, c, Role.OFFICER)) return;
        flag = flag.toLowerCase(Locale.ROOT);
        if (!CountryFlag.isKnown(flag))
        {
            lang.send(p, "err.unknown-flag", "flags", String.join(", ", CountryFlag.all()));
            return;
        }
        if (CountryFlag.isBoolean(flag))
        {
            String v = value.toLowerCase(Locale.ROOT);
            if (!v.equals("true") && !v.equals("false"))
            {
                lang.send(p, "err.bad-flag-value", "flag", flag);
                return;
            }
            value = v;
        }
        else if (value.length() > 200)
        {
            lang.send(p, "err.bad-flag-value", "flag", flag);
            return;
        }
        if (value.equals("none") && !CountryFlag.isBoolean(flag)) c.flags().remove(flag);
        else c.flags().put(flag, value);
        if (flag.equals("explosions"))
        {
            for (CountryClaim cc : c.claims())
            {
                Claim g = bridge.claim(cc.claimId());
                if (g != null) bridge.setExplosions(g, "true".equals(value));
            }
        }
        persist(c);
        lang.send(p, "flag-set", "flag", flag, "value", value);
    }

    /** Boolean flag lookup for listeners. */
    public boolean flag(@NotNull Country c, @NotNull String flag)
    {
        String v = c.flags().get(flag);
        if (v == null) v = cfg().country().defaultFlags().get(flag);
        return "true".equals(v);
    }

    // ================================================================== info

    public void info(CommandSender s, @Nullable String name)
    {
        Country c = name != null ? byName(name) : (s instanceof Player p ? resolve(p) : null);
        if (c == null)
        {
            lang.send(s, name != null ? "err.unknown-country" : "err.no-country", "name", String.valueOf(name));
            return;
        }
        CountriesConfig.Limits l = s instanceof Player p ? limitsFor(p, c) : limitsFor0(c);
        lang.send(s, "info.header", "name", c.name());
        lang.send(s, "info.owner", "player", nameOf(c.owner()));
        lang.send(s, "info.area", "area", Fmt.num(c.totalArea()), "limit", Fmt.num(l.maxTotalArea()));
        lang.send(s, "info.exclaves", "count", String.valueOf(c.exclaves().size()), "limit", String.valueOf(l.maxExclaves()));
        lang.send(s, "info.members", "count", String.valueOf(c.members().size()),
                "list", String.join(", ", c.members().entrySet().stream().map(e -> nameOf(e.getKey()) + " (" + e.getValue().name().toLowerCase(Locale.ROOT) + ")").toList()));
        lang.send(s, "info.flags", "flags", String.join(", ", CountryFlag.BOOLEAN_FLAGS.stream().map(f -> f + "=" + flag(c, f)).toList()));
    }

    private CountriesConfig.Limits limitsFor0(Country c)
    {
        Map<String, String> f = c.flags();
        CountriesConfig.Limits l = cfg().limits();
        return new CountriesConfig.Limits(num(f, "limit.max-total-area", l.maxTotalArea()), l.maxSideLength(), l.minSideLength(),
                (int) num(f, "limit.max-exclaves", l.maxExclaves()), num(f, "limit.max-exclave-area", l.maxExclaveArea()));
    }

    public void list(CommandSender s)
    {
        List<Country> sorted = new ArrayList<>(countries.values());
        sorted.sort(Comparator.comparingLong(Country::totalArea).reversed());
        lang.send(s, "list.header", "count", String.valueOf(sorted.size()));
        for (Country c : sorted.stream().limit(20).toList())
        {
            lang.send(s, "list.entry", "name", c.name(), "owner", nameOf(c.owner()), "area", Fmt.num(c.totalArea()), "members", String.valueOf(c.members().size()));
        }
    }

    /** Top-down chat map of 16-block cells around the player. */
    public void map(Player p)
    {
        int radiusCells = 8;
        int cx = p.getLocation().getBlockX() >> 4, cz = p.getLocation().getBlockZ() >> 4;
        String wk = GpBridge.worldKey(p.getWorld());
        Country mine = resolve(p);
        var claims = bridge.view(byClaim::get).claimsIn(wk);
        ProtectedZone zone = cfg().zones().zoneFor(wk, GpBridge.environment(p.getWorld()));
        lang.send(p, "map.header");
        for (int dz = -4; dz <= 4; dz++)
        {
            StringBuilder line = new StringBuilder();
            for (int dx = -radiusCells; dx <= radiusCells; dx++)
            {
                int bx = ((cx + dx) << 4) + 8, bz = ((cz + dz) << 4) + 8;
                String glyph = "<dark_gray>·";
                if (zone != null && zone.intersects(new Rect(bx, bz, bx, bz))) glyph = "<aqua>▒";
                for (var cr : claims)
                {
                    if (!cr.rect().contains(bx, bz)) continue;
                    glyph = cr.admin() ? "<red>█" : (mine != null && cr.countryId() != null && cr.countryId() == mine.id()) ? "<green>█" : "<yellow>█";
                    break;
                }
                if (dx == 0 && dz == 0) glyph = "<white>+";
                line.append(glyph);
            }
            lang.sendFree(p, line.toString());
        }
        lang.send(p, "map.legend");
    }

    // ================================================================== zones

    public void zones(CommandSender s, World w)
    {
        ProtectedZone z = cfg().zones().zoneFor(GpBridge.worldKey(w), GpBridge.environment(w));
        if (z == null) lang.send(s, "zones.none", "world", GpBridge.worldKey(w));
        else lang.send(s, "zones.info", "world", GpBridge.worldKey(w), "x", String.valueOf(z.centerX()), "z", String.valueOf(z.centerZ()),
                "radius", String.valueOf(z.radius()), "shape", z.shape().name());
    }

    /** Draws the zone edge near the player with particles (within 32 blocks). */
    public void showZoneEdge(Player p)
    {
        World w = p.getWorld();
        ProtectedZone z = cfg().zones().zoneFor(GpBridge.worldKey(w), GpBridge.environment(w));
        if (z == null) return;
        int px = p.getLocation().getBlockX(), pz = p.getLocation().getBlockZ();
        if (Math.abs(z.distanceToEdge(px, pz)) > 32) return;
        int drawn = 0;
        double y = p.getLocation().getY() + 1;
        if (z.shape() == dev.gsmp.countries.geometry.ZoneShape.CIRCLE)
        {
            double step = Math.max(0.5 / Math.max(1, z.radius()), 0.002);
            for (double a = 0; a < Math.PI * 2 && drawn < 400; a += step)
            {
                double x = z.centerX() + Math.cos(a) * z.radius(), zz = z.centerZ() + Math.sin(a) * z.radius();
                if (Math.hypot(x - px, zz - pz) > 32) continue;
                for (int dy = 0; dy < 3; dy++) w.spawnParticle(org.bukkit.Particle.END_ROD, x, y + dy, zz, 1, 0, 0, 0, 0);
                drawn++;
            }
        }
        else
        {
            int r = z.radius();
            for (int t = -r; t <= r && drawn < 400; t++)
            {
                int[][] pts = {{z.centerX() + t, z.centerZ() - r}, {z.centerX() + t, z.centerZ() + r}, {z.centerX() - r, z.centerZ() + t}, {z.centerX() + r, z.centerZ() + t}};
                for (int[] pt : pts)
                {
                    if (Math.hypot(pt[0] - px, pt[1] - pz) > 32) continue;
                    for (int dy = 0; dy < 3; dy++) w.spawnParticle(org.bukkit.Particle.END_ROD, pt[0] + 0.5, y + dy, pt[1] + 0.5, 1, 0, 0, 0, 0);
                    drawn++;
                }
            }
        }
    }

    // ================================================================== balance cap + overflow

    public void capInfo(Player p)
    {
        caps.capOf(p.getUniqueId()).thenCombine(caps.nextTier(p.getUniqueId()), (cap, next) -> new Object[]{cap, next}).whenComplete((o, err) -> sync(() ->
        {
            if (err != null)
            {
                lang.send(p, "tx.failed", "reason", "storage error");
                return;
            }
            BigDecimal cap = (BigDecimal) ((Object[]) o)[0];
            @SuppressWarnings("unchecked") Optional<CountriesConfig.Tier> next = (Optional<CountriesConfig.Tier>) ((Object[]) o)[1];
            if (cap == null) lang.send(p, "cap.unlimited");
            else lang.send(p, "cap.info", "cap", money(cap), "mode", caps.mode().name());
            if (cap != null) next.ifPresentOrElse(t -> lang.send(p, "cap.next", "cap", money(t.cap()), "price", money(t.price())), () -> lang.send(p, "cap.max"));
        }));
    }

    public void capUpgrade(Player p)
    {
        if (!p.hasPermission("countries.balancecap.upgrade"))
        {
            lang.send(p, "err.no-permission");
            return;
        }
        if (!caps.enforced(p.getUniqueId()))
        {
            lang.send(p, "cap.unlimited");
            return;
        }
        caps.nextTier(p.getUniqueId()).whenComplete((next, err) -> sync(() ->
        {
            if (err != null || next.isEmpty())
            {
                lang.send(p, err != null ? "tx.failed" : "cap.max", "reason", "storage error");
                return;
            }
            CountriesConfig.Tier tier = next.get();
            var op = new Operation()
            {
                @Override public Optional<Failure> begin() { return Optional.empty(); }

                // the price was withdrawn before this runs; only now is the new cap saved
                @Override public void apply() { caps.setCap(p.getUniqueId(), tier.cap()); }

                @Override public void end() {}
            };
            tx.purchase(p.getUniqueId(), LedgerType.CAP_UPGRADE, tier.price(), null, Map.of("cap", tier.cap().toPlainString()), op).whenComplete((r, e) -> sync(() ->
                    report(p, r, p.getUniqueId(), tier.price(), () -> lang.send(p, "cap.upgraded", "cap", money(tier.cap()), "price", money(tier.price())))));
        }));
    }

    public void overflowClaim(Player p)
    {
        if (tx.isBusy(p.getUniqueId()))
        {
            lang.send(p, "tx.busy");
            return;
        }
        capStore.getOverflow(p.getUniqueId()).thenCompose(before ->
        {
            if (before.signum() <= 0) return java.util.concurrent.CompletableFuture.completedFuture(new BigDecimal[]{before, BigDecimal.ZERO});
            return caps.claimOverflow(p.getUniqueId()).thenApply(paid -> new BigDecimal[]{before, paid});
        }).whenComplete((res, err) -> sync(() ->
        {
            if (err != null) lang.send(p, "tx.failed", "reason", "storage error");
            else if (res[0].signum() <= 0) lang.send(p, "overflow.empty");
            else if (res[1].signum() <= 0) lang.send(p, "overflow.no-room", "amount", money(res[0]));
            else lang.send(p, "overflow.claimed", "paid", money(res[1]), "left", money(res[0].subtract(res[1])));
        }));
    }

    // ================================================================== admin

    public boolean adminSetLimit(String countryName, String key, String value)
    {
        Country c = byName(countryName);
        if (c == null) return false;
        if (!List.of("max-total-area", "max-side-length", "min-side-length", "max-exclaves", "max-exclave-area").contains(key)) return false;
        try
        {
            Long.parseLong(value);
        }
        catch (NumberFormatException e)
        {
            return false;
        }
        c.flags().put("limit." + key, value);
        persist(c);
        return true;
    }

    // ================================================================== GP import support

    /** Registers a country built by the importer. */
    public void adopt(Country c)
    {
        nextId = Math.max(nextId, c.id() + 1);
        register(c);
        persist(c);
    }

    public long newCountryId()
    {
        return nextId++;
    }

    public boolean nameFree(String name)
    {
        return !nameTaken(name);
    }

    public void addClaimTo(Country c, CountryClaim cc)
    {
        c.claims().add(cc);
        byClaim.put(cc.claimId(), c);
        persist(c);
    }

    public void syncTrustOf(Country c)
    {
        syncTrust(c);
    }

    public void forget(UUID player)
    {
        pending.remove(player);
        invites.remove(player);
        sessions.remove(player);
    }

    public @NotNull ReservationBook reservations()
    {
        return book;
    }
}
