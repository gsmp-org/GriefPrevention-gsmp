package dev.gsmp.countries;

import dev.gsmp.countries.economy.Json;
import dev.gsmp.countries.economy.LedgerEntry;
import dev.gsmp.countries.economy.LedgerStatus;
import dev.gsmp.countries.economy.LedgerType;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.model.ClaimKind;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryClaim;
import dev.gsmp.countries.service.RecoveryProbe;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RecoveryProbeTest
{
    private static final UUID P = UUID.randomUUID();

    private static LedgerEntry row(LedgerType type, Map<String, String> payload)
    {
        return new LedgerEntry("id", P, type, BigDecimal.TEN, LedgerStatus.PENDING, Json.write(payload), 1L, 0, 0, "WITHDRAWN");
    }

    private static RecoveryProbe probe(BigDecimal cap)
    {
        Country c = new Country(1, "Avalon", P, "minecraft:overworld", 0);
        c.claims().add(new CountryClaim(10, 1, ClaimKind.MAIN, "minecraft:overworld", new Rect(0, 0, 20, 20), false));
        c.claims().add(new CountryClaim(11, 1, ClaimKind.EXCLAVE, "minecraft:overworld", new Rect(500, 500, 510, 510), false));
        return new RecoveryProbe(List.of(c), u -> cap);
    }

    @Test
    void eachLedgerTypeIsProbedAgainstTheData()
    {
        RecoveryProbe p = probe(new BigDecimal("250000"));
        assertThat(p.test(row(LedgerType.FOUNDING, Map.of("name", "avalon", "world", "minecraft:overworld", "rect", "0,0,20,20")))).isTrue();
        assertThat(p.test(row(LedgerType.FOUNDING, Map.of("name", "Other")))).isFalse();
        assertThat(p.test(row(LedgerType.EXPANSION, Map.of("country", "Avalon", "claim", "10", "to", "0,0,20,20", "from", "0,0,10,10")))).isTrue();
        assertThat(p.test(row(LedgerType.EXPANSION, Map.of("country", "Avalon", "claim", "10", "to", "0,0,30,30", "from", "0,0,20,20")))).isFalse();
        assertThat(p.test(row(LedgerType.SHRINK_REFUND, Map.of("country", "Avalon", "claim", "99", "abandon", "exclave")))).isTrue();
        assertThat(p.test(row(LedgerType.SHRINK_REFUND, Map.of("country", "Avalon", "claim", "11", "abandon", "exclave")))).isFalse();
        assertThat(p.test(row(LedgerType.EXCLAVE, Map.of("country", "Avalon", "world", "minecraft:overworld", "rect", "501,501,505,505")))).isTrue();
        assertThat(p.test(row(LedgerType.EXCLAVE, Map.of("country", "Avalon", "world", "minecraft:overworld", "rect", "900,900,905,905")))).isFalse();
        assertThat(p.test(row(LedgerType.DISBAND_REFUND, Map.of("country", "Avalon")))).isFalse();
        assertThat(p.test(row(LedgerType.DISBAND_REFUND, Map.of("country", "Gone")))).isTrue();
        assertThat(p.test(row(LedgerType.CAP_UPGRADE, Map.of("cap", "250000")))).isTrue();
        assertThat(p.test(row(LedgerType.CAP_UPGRADE, Map.of("cap", "500000")))).isFalse();
        assertThat(probe(null).test(row(LedgerType.CAP_UPGRADE, Map.of("cap", "250000")))).isFalse();
    }
}
