package dev.gsmp.countries.config;

import dev.gsmp.countries.geometry.DistanceMetric;
import dev.gsmp.countries.geometry.ProtectedZone;
import dev.gsmp.countries.geometry.ZoneShape;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Immutable, validated plugin configuration. Build with {@link #load(Map)}. */
public record CountriesConfig(
        String locale,
        List<String> enabledWorlds,
        List<String> disabledWorlds,
        Founding founding,
        Zones zones,
        Limits limits,
        Map<String, Limits> permissionLimits,
        Expansion expansion,
        BigDecimal shrinkRefundRatio,
        Exclaves exclaves,
        BigDecimal disbandRefundRatio,
        ClaimBlockMode claimBlockMode,
        boolean confirmRequired,
        int confirmTimeoutSeconds,
        Economy economy,
        CountrySettings country,
        Storage storage,
        boolean threadGuards,
        List<String> warnings)
{
    public enum ClaimBlockMode { DISABLED, COEXIST }

    public enum CapMode { OFF, SOFT, BUILTIN }

    public enum StorageType { SQLITE, MYSQL, MARIADB }

    public enum GuestTrust { ACCESS, CONTAINER }

    public record Founding(BigDecimal cost, int initialSize, int maxInitialSize, int minDistance, DistanceMetric metric,
                           boolean ignoreAdminClaims, boolean broadcast) {}

    public record ZoneDef(boolean enabled, ProtectedZone zone) {}

    public record Zones(Map<String, ZoneDef> byEnvironment, Map<String, ZoneDef> byWorldKey)
    {
        /** Active zone for a world, or null when none applies. {@code environment} is NORMAL, NETHER or THE_END. */
        public @Nullable ProtectedZone zoneFor(@NotNull String worldKey, @NotNull String environment)
        {
            ZoneDef def = byWorldKey.get(worldKey);
            if (def == null) def = byEnvironment.get(environment);
            return def != null && def.enabled() ? def.zone() : null;
        }
    }

    public record Limits(long maxTotalArea, int maxSideLength, int minSideLength, int maxExclaves, long maxExclaveArea) {}

    public record Expansion(BigDecimal pricePerBlock, int borderBuffer, boolean progressive, BigDecimal maxMultiplier) {}

    public record Exclaves(BigDecimal baseFee, BigDecimal pricePerBlock, BigDecimal priceMultiplier, int minSideLength,
                           boolean allowOtherWorlds, int maxDistanceFromCapital) {}

    public record Tier(BigDecimal cap, BigDecimal price) {}

    public record BalanceCap(CapMode mode, BigDecimal defaultCap, boolean clampOnJoin, List<Tier> tiers) {}

    public record Economy(String currency, boolean officersPaySelf, BalanceCap balanceCap, BigDecimal builtinStartingBalance,
                          int builtinFractionalDigits) {}

    public record CountrySettings(int maxPerPlayer, Pattern nameRegex, GuestTrust guestTrust, Map<String, String> defaultFlags) {}

    public record MySql(String host, int port, String database, String username, String password, String params) {}

    public record Storage(StorageType type, String sqliteFile, MySql mysql, int maxPoolSize, int minIdle,
                          long connectionTimeoutMs, int shutdownFlushSeconds) {}

    private static final String[] LIMIT_KEYS = {"max-total-area", "max-side-length", "min-side-length", "max-exclaves", "max-exclave-area"};
    private static final String[] ZONE_FIELDS = {"enabled", "center-x", "center-z", "radius", "shape"};

    /** Copy with another balance-cap mode (BUILTIN falls back to SOFT when another economy provider wins). */
    public @NotNull CountriesConfig withCapMode(@NotNull CapMode mode)
    {
        BalanceCap b = economy.balanceCap;
        Economy e = new Economy(economy.currency, economy.officersPaySelf, new BalanceCap(mode, b.defaultCap, b.clampOnJoin, b.tiers),
                economy.builtinStartingBalance, economy.builtinFractionalDigits);
        return new CountriesConfig(locale, enabledWorlds, disabledWorlds, founding, zones, limits, permissionLimits, expansion,
                shrinkRefundRatio, exclaves, disbandRefundRatio, claimBlockMode, confirmRequired, confirmTimeoutSeconds, e, country,
                storage, threadGuards, warnings);
    }

    public boolean isWorldAllowed(@NotNull String worldKey)
    {
        if (disabledWorlds.contains(worldKey)) return false;
        return enabledWorlds.isEmpty() || enabledWorlds.contains(worldKey);
    }

    /** Limits for a player: highest value per key across the base limits and every override whose permission is held. */
    public @NotNull Limits limitsFor(@NotNull Predicate<String> hasPermission)
    {
        Limits best = limits;
        for (Map.Entry<String, Limits> e : permissionLimits.entrySet())
        {
            if (!hasPermission.test("countries.limit." + e.getKey())) continue;
            Limits o = e.getValue();
            best = new Limits(
                    Math.max(best.maxTotalArea, o.maxTotalArea),
                    Math.max(best.maxSideLength, o.maxSideLength),
                    Math.min(best.minSideLength, o.minSideLength),
                    Math.max(best.maxExclaves, o.maxExclaves),
                    Math.max(best.maxExclaveArea, o.maxExclaveArea));
        }
        return best;
    }

    public static @NotNull CountriesConfig load(@NotNull Map<String, Object> flat)
    {
        ConfigReader r = new ConfigReader(flat);

        String locale = r.getString("locale", "en").toLowerCase(Locale.ROOT);
        if (!locale.equals("en") && !locale.equals("pl"))
        {
            r.warn("locale: '" + locale + "' unsupported (en | pl), using en");
            locale = "en";
        }

        List<String> enabledWorlds = r.getStringList("worlds.enabled");
        List<String> disabledWorlds = r.getStringList("worlds.disabled");

        // limits first: founding depends on min side length
        Limits limits = readLimits(r, "limits.", new Limits(40_000, 250, 5, 5, 2_500));
        if (limits.minSideLength > limits.maxSideLength)
        {
            r.warn("limits: min-side-length > max-side-length, using defaults");
            limits = new Limits(limits.maxTotalArea, 250, 5, limits.maxExclaves, limits.maxExclaveArea);
        }
        Map<String, Limits> overrides = readOverrides(r, limits);

        int maxInit = r.getInt("founding.max-initial-size", 51, 1, 10_000);
        int init = r.getInt("founding.initial-size", 21, 1, 10_000);
        if (init % 2 == 0)
        {
            r.warn("founding.initial-size: " + init + " is not odd, using 21");
            init = 21;
        }
        if (init > maxInit || init < limits.minSideLength || init > limits.maxSideLength)
        {
            r.warn("founding.initial-size: " + init + " conflicts with max-initial-size / side limits, using 21");
            init = 21;
            maxInit = Math.max(maxInit, init);
        }
        Founding founding = new Founding(
                r.getMoney("founding.cost", 500.0, 0, 1e15),
                init, maxInit,
                r.getInt("founding.min-distance", 200, 0, 1_000_000),
                r.getEnum("founding.distance-metric", DistanceMetric.class, DistanceMetric.EUCLIDEAN),
                r.getBoolean("founding.ignore-admin-claims", false),
                r.getBoolean("founding.broadcast", true));

        Zones zones = readZones(r);

        Expansion expansion = new Expansion(
                r.getMoney("expansion.price-per-block", 1.0, 0, 1e12),
                r.getInt("expansion.border-buffer", 10, 0, 1_000_000),
                r.getBoolean("expansion.progressive.enabled", true),
                r.getMoney("expansion.progressive.max-multiplier", 2.0, 1.0, 1000));

        BigDecimal shrinkRatio = r.getMoney("shrink.refund-ratio", 0.5, 0, 1);
        BigDecimal disbandRatio = r.getMoney("disband.refund-ratio", 0.0, 0, 1);

        Exclaves exclaves = new Exclaves(
                r.getMoney("exclaves.base-fee", 100.0, 0, 1e12),
                r.getMoney("exclaves.price-per-block", 2.0, 0, 1e12),
                r.getMoney("exclaves.price-multiplier", 1.5, 0, 1e6),
                r.getInt("exclaves.min-side-length", 1, 1, 10_000),
                r.getBoolean("exclaves.allow-other-worlds", false),
                r.getInt("exclaves.max-distance-from-capital", 0, 0, 100_000_000));

        ClaimBlockMode cbm = r.getEnum("claim-blocks.mode", ClaimBlockMode.class, ClaimBlockMode.DISABLED);

        Economy economy = readEconomy(r);

        Pattern nameRegex = readNameRegex(r);
        Map<String, String> flags = new LinkedHashMap<>();
        for (String f : new String[]{"pvp", "explosions", "fire-spread", "mob-griefing", "public-interact", "public-containers"})
        {
            flags.put(f, String.valueOf(r.getBoolean("country.default-flags." + f, false)));
        }
        for (String f : new String[]{"entry-message", "exit-message"})
        {
            String v = r.getString("country.default-flags." + f, "");
            if (!v.isEmpty()) flags.put(f, v);
        }
        CountrySettings country = new CountrySettings(
                r.getInt("country.max-per-player", 1, 1, 1000),
                nameRegex,
                r.getEnum("country.guest-trust", GuestTrust.class, GuestTrust.ACCESS),
                Map.copyOf(flags));

        StorageType st = r.getEnum("storage.type", StorageType.class, StorageType.SQLITE);
        int pool = r.getInt("storage.pool.maximum-pool-size", 8, 1, 256);
        int idle = r.getInt("storage.pool.minimum-idle", 2, 0, 256);
        if (idle > pool)
        {
            r.warn("storage.pool.minimum-idle > maximum-pool-size, using " + pool);
            idle = pool;
        }
        Storage storage = new Storage(
                st,
                r.getString("storage.sqlite-file", "countries.db"),
                new MySql(
                        r.getString("storage.mysql.host", "localhost"),
                        r.getInt("storage.mysql.port", 3306, 1, 65535),
                        r.getString("storage.mysql.database", "countries"),
                        r.getString("storage.mysql.username", "root"),
                        r.getString("storage.mysql.password", ""),
                        r.getString("storage.mysql.params", "useSSL=false")),
                pool, idle,
                r.getLong("storage.pool.connection-timeout-ms", 10_000, 250, 600_000),
                r.getInt("storage.shutdown-flush-timeout-seconds", 15, 1, 600));

        return new CountriesConfig(
                locale, enabledWorlds, disabledWorlds, founding, zones, limits, overrides, expansion, shrinkRatio,
                exclaves, disbandRatio, cbm,
                r.getBoolean("confirm-required", true),
                r.getInt("confirm-timeout-seconds", 30, 1, 3600),
                economy, country, storage,
                r.getBoolean("debug.thread-guards", false),
                List.copyOf(r.warnings()));
    }

    private static Limits readLimits(ConfigReader r, String prefix, Limits def)
    {
        return new Limits(
                r.getLong(prefix + "max-total-area", def.maxTotalArea, 1, Long.MAX_VALUE / 4),
                r.getInt(prefix + "max-side-length", def.maxSideLength, 1, 1_000_000),
                r.getInt(prefix + "min-side-length", def.minSideLength, 1, 1_000_000),
                r.getInt(prefix + "max-exclaves", def.maxExclaves, 0, 10_000),
                r.getLong(prefix + "max-exclave-area", def.maxExclaveArea, 1, Long.MAX_VALUE / 4));
    }

    private static Map<String, Limits> readOverrides(ConfigReader r, Limits base)
    {
        String prefix = "limits.permission-overrides.";
        Map<String, Limits> out = new LinkedHashMap<>();
        for (String key : r.raw().keySet())
        {
            if (!key.startsWith(prefix)) continue;
            for (String limitKey : LIMIT_KEYS)
            {
                if (key.endsWith("." + limitKey))
                {
                    String name = key.substring(prefix.length(), key.length() - limitKey.length() - 1);
                    out.putIfAbsent(name, null);
                }
            }
        }
        for (String name : new ArrayList<>(out.keySet()))
        {
            out.put(name, readLimits(r, prefix + name + ".", base));
        }
        return out;
    }

    private static Zones readZones(ConfigReader r)
    {
        Map<String, ZoneDef> env = new LinkedHashMap<>();
        for (String e : new String[]{"NORMAL", "NETHER", "THE_END"})
        {
            env.put(e, readZone(r, "protected-zones.defaults." + e + ".", null));
        }
        Map<String, ZoneDef> perWorld = new LinkedHashMap<>();
        String prefix = "protected-zones.per-world.";
        for (String key : r.raw().keySet())
        {
            if (!key.startsWith(prefix)) continue;
            for (String field : ZONE_FIELDS)
            {
                if (key.endsWith("." + field))
                {
                    String worldKey = key.substring(prefix.length(), key.length() - field.length() - 1);
                    perWorld.putIfAbsent(worldKey, null);
                }
            }
        }
        for (String worldKey : new ArrayList<>(perWorld.keySet()))
        {
            // unspecified fields inherit from the NORMAL default
            perWorld.put(worldKey, readZone(r, prefix + worldKey + ".", env.get("NORMAL")));
        }
        return new Zones(Map.copyOf(env), Map.copyOf(perWorld));
    }

    private static ZoneDef readZone(ConfigReader r, String p, @Nullable ZoneDef inherit)
    {
        ProtectedZone base = inherit != null ? inherit.zone() : new ProtectedZone(0, 0, 200, ZoneShape.CIRCLE);
        boolean enabled = r.getBoolean(p + "enabled", inherit == null || inherit.enabled());
        int cx = r.getInt(p + "center-x", base.centerX(), -30_000_000, 30_000_000);
        int cz = r.getInt(p + "center-z", base.centerZ(), -30_000_000, 30_000_000);
        int radius = r.getInt(p + "radius", base.radius(), 0, 30_000_000);
        ZoneShape shape = r.getEnum(p + "shape", ZoneShape.class, base.shape());
        return new ZoneDef(enabled, new ProtectedZone(cx, cz, radius, shape));
    }

    private static Economy readEconomy(ConfigReader r)
    {
        String p = "economy.balance-cap.";
        CapMode mode = r.getEnum(p + "mode", CapMode.class, CapMode.OFF);
        BigDecimal defCap = r.getMoney(p + "default-cap", 100_000, 1, 1e15);
        List<Tier> tiers = new ArrayList<>();
        boolean tiersOk = true;
        Object raw = r.get(p + "tiers");
        if (raw == null)
        {
            tiers.add(new Tier(BigDecimal.valueOf(250_000), BigDecimal.valueOf(10_000)));
            tiers.add(new Tier(BigDecimal.valueOf(500_000), BigDecimal.valueOf(50_000)));
            tiers.add(new Tier(BigDecimal.valueOf(1_000_000), BigDecimal.valueOf(150_000)));
        }
        else if (raw instanceof List<?> list)
        {
            BigDecimal last = defCap;
            for (Object item : list)
            {
                if (!(item instanceof Map<?, ?> m) || m.get("cap") == null || m.get("price") == null)
                {
                    tiersOk = false;
                    break;
                }
                try
                {
                    BigDecimal cap = new BigDecimal(String.valueOf(m.get("cap")));
                    BigDecimal price = new BigDecimal(String.valueOf(m.get("price")));
                    if (cap.compareTo(last) <= 0 || price.signum() < 0)
                    {
                        tiersOk = false;
                        break;
                    }
                    tiers.add(new Tier(cap, price));
                    last = cap;
                }
                catch (NumberFormatException e)
                {
                    tiersOk = false;
                    break;
                }
            }
        }
        else tiersOk = false;
        if (!tiersOk)
        {
            r.warn(p + "tiers: must be a list of {cap, price} with strictly ascending caps above default-cap; using defaults");
            tiers = new ArrayList<>(List.of(
                    new Tier(BigDecimal.valueOf(250_000), BigDecimal.valueOf(10_000)),
                    new Tier(BigDecimal.valueOf(500_000), BigDecimal.valueOf(50_000)),
                    new Tier(BigDecimal.valueOf(1_000_000), BigDecimal.valueOf(150_000))));
            // defaults must still be above the configured default cap
            BigDecimal floor = defCap;
            tiers.removeIf(t -> t.cap().compareTo(floor) <= 0);
        }
        BalanceCap cap = new BalanceCap(mode, defCap, r.getBoolean(p + "clamp-on-join", false), List.copyOf(tiers));
        return new Economy(
                r.getString("economy.currency", ""),
                r.getBoolean("economy.officers-pay-self", false),
                cap,
                r.getMoney("economy.builtin.starting-balance", 0, 0, 1e15),
                r.getInt("economy.builtin.fractional-digits", 2, 0, 8));
    }

    private static Pattern readNameRegex(ConfigReader r)
    {
        String def = "^[A-Za-z0-9_\\-]{3,24}$";
        String s = r.getString("country.name-regex", def);
        try
        {
            return Pattern.compile(s);
        }
        catch (PatternSyntaxException e)
        {
            r.warn("country.name-regex: invalid pattern, using default");
            return Pattern.compile(def);
        }
    }
}
