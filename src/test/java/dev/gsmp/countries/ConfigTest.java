package dev.gsmp.countries;

import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.geometry.DistanceMetric;
import dev.gsmp.countries.geometry.ProtectedZone;
import dev.gsmp.countries.geometry.ZoneShape;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigTest
{
    @Test
    void defaultsAreValidAndMatchSpec()
    {
        CountriesConfig c = CountriesConfig.load(new HashMap<>());
        assertThat(c.warnings()).isEmpty();
        assertThat(c.founding().cost()).isEqualByComparingTo("500");
        assertThat(c.founding().initialSize()).isEqualTo(21);
        assertThat(c.founding().minDistance()).isEqualTo(200);
        assertThat(c.founding().metric()).isEqualTo(DistanceMetric.EUCLIDEAN);
        assertThat(c.limits().maxTotalArea()).isEqualTo(40_000);
        assertThat(c.limits().maxSideLength()).isEqualTo(250);
        assertThat(c.limits().maxExclaves()).isEqualTo(5);
        assertThat(c.limits().maxExclaveArea()).isEqualTo(2_500);
        assertThat(c.expansion().borderBuffer()).isEqualTo(10);
        assertThat(c.shrinkRefundRatio()).isEqualByComparingTo("0.5");
        assertThat(c.exclaves().baseFee()).isEqualByComparingTo("100");
        assertThat(c.economy().balanceCap().mode()).isEqualTo(CountriesConfig.CapMode.OFF);
        assertThat(c.economy().balanceCap().tiers()).hasSize(3);
        assertThat(c.claimBlockMode()).isEqualTo(CountriesConfig.ClaimBlockMode.DISABLED);
        assertThat(c.zones().zoneFor("minecraft:overworld", "NORMAL")).isEqualTo(new ProtectedZone(0, 0, 200, ZoneShape.CIRCLE));
        assertThat(c.zones().zoneFor("minecraft:the_nether", "NETHER")).isNotNull();
        assertThat(c.zones().zoneFor("minecraft:the_end", "THE_END")).isNotNull();
        assertThat(c.country().nameRegex().matcher("Abc_1-x").matches()).isTrue();
        assertThat(c.country().nameRegex().matcher("ab").matches()).isFalse();
        assertThat(c.isWorldAllowed("minecraft:overworld")).isTrue();
    }

    @Test
    void invalidValuesFallBackWithWarnings()
    {
        Map<String, Object> m = new HashMap<>();
        m.put("founding.initial-size", 20);
        m.put("founding.cost", -5);
        m.put("founding.distance-metric", "MANHATTAN");
        m.put("limits.max-side-length", "lots");
        m.put("locale", "de");
        m.put("country.name-regex", "([");
        m.put("economy.balance-cap.tiers", List.of(Map.of("cap", 500, "price", 1), Map.of("cap", 400, "price", 2)));
        CountriesConfig c = CountriesConfig.load(m);
        assertThat(c.founding().initialSize()).isEqualTo(21);
        assertThat(c.founding().cost()).isEqualByComparingTo("500");
        assertThat(c.founding().metric()).isEqualTo(DistanceMetric.EUCLIDEAN);
        assertThat(c.limits().maxSideLength()).isEqualTo(250);
        assertThat(c.locale()).isEqualTo("en");
        assertThat(c.country().nameRegex().pattern()).startsWith("^[A-Za-z0-9_");
        assertThat(c.economy().balanceCap().tiers()).hasSize(3);
        assertThat(c.warnings()).hasSizeGreaterThanOrEqualTo(7);
    }

    @Test
    void tiersMustAscendAndExceedDefaultCap()
    {
        Map<String, Object> m = new HashMap<>();
        m.put("economy.balance-cap.default-cap", 1000);
        m.put("economy.balance-cap.tiers", List.of(Map.of("cap", 2000, "price", 10), Map.of("cap", 3000, "price", 20)));
        CountriesConfig ok = CountriesConfig.load(m);
        assertThat(ok.warnings()).isEmpty();
        assertThat(ok.economy().balanceCap().tiers()).extracting(CountriesConfig.Tier::cap)
                .usingElementComparator(BigDecimal::compareTo).containsExactly(BigDecimal.valueOf(2000), BigDecimal.valueOf(3000));
        m.put("economy.balance-cap.tiers", List.of(Map.of("cap", 500, "price", 10)));
        assertThat(CountriesConfig.load(m).warnings()).isNotEmpty();
    }

    @Test
    void perWorldZoneOverridesAndInheritance()
    {
        Map<String, Object> m = new HashMap<>();
        m.put("protected-zones.per-world.minecraft:overworld.radius", 300);
        m.put("protected-zones.per-world.minecraft:overworld.shape", "SQUARE");
        m.put("protected-zones.defaults.NETHER.enabled", false);
        CountriesConfig c = CountriesConfig.load(m);
        assertThat(c.zones().zoneFor("minecraft:overworld", "NORMAL")).isEqualTo(new ProtectedZone(0, 0, 300, ZoneShape.SQUARE));
        assertThat(c.zones().zoneFor("custom:world", "NORMAL").radius()).isEqualTo(200);
        assertThat(c.zones().zoneFor("minecraft:the_nether", "NETHER")).isNull();
    }

    @Test
    void permissionLimitOverridesPickHighest()
    {
        Map<String, Object> m = new HashMap<>();
        m.put("limits.permission-overrides.vip.max-total-area", 80_000);
        m.put("limits.permission-overrides.vip.max-exclaves", 10);
        m.put("limits.permission-overrides.mvp.max-total-area", 120_000);
        CountriesConfig c = CountriesConfig.load(m);
        assertThat(c.limitsFor(p -> false).maxTotalArea()).isEqualTo(40_000);
        assertThat(c.limitsFor(p -> p.equals("countries.limit.vip")).maxTotalArea()).isEqualTo(80_000);
        assertThat(c.limitsFor(p -> p.equals("countries.limit.vip")).maxExclaves()).isEqualTo(10);
        assertThat(c.limitsFor(p -> true).maxTotalArea()).isEqualTo(120_000);
        assertThat(c.limitsFor(p -> true).maxExclaves()).isEqualTo(10);
    }

    @Test
    void worldFilter()
    {
        Map<String, Object> m = new HashMap<>();
        m.put("worlds.enabled", List.of("minecraft:overworld"));
        m.put("worlds.disabled", List.of("minecraft:the_end"));
        CountriesConfig c = CountriesConfig.load(m);
        assertThat(c.isWorldAllowed("minecraft:overworld")).isTrue();
        assertThat(c.isWorldAllowed("minecraft:the_nether")).isFalse();
        assertThat(c.isWorldAllowed("minecraft:the_end")).isFalse();
    }

    @Test
    void unquotedYamlOffIsReadAsOff()
    {
        Map<String, Object> m = new HashMap<>();
        m.put("economy.balance-cap.mode", false);
        CountriesConfig c = CountriesConfig.load(m);
        assertThat(c.warnings()).isEmpty();
        assertThat(c.economy().balanceCap().mode()).isEqualTo(CountriesConfig.CapMode.OFF);
    }
}
