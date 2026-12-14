package dev.gsmp.countries;

import dev.gsmp.countries.economy.BuiltinCore;
import dev.gsmp.countries.economy.EcoResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BuiltinTest
{
    final UUID p = UUID.randomUUID();
    final Map<UUID, BigDecimal> saved = new HashMap<>();

    BuiltinCore core(BigDecimal cap)
    {
        return new BuiltinCore(2, new BigDecimal("10"), id -> cap, saved::put, new HashMap<>());
    }

    @Test
    void depositAboveCapIsRejectedWhoeverCalls()
    {
        BuiltinCore c = core(new BigDecimal("100"));
        assertThat(c.deposit(p, new BigDecimal("90")).success()).isTrue();
        assertThat(c.balance(p)).isEqualByComparingTo("100");
        EcoResult r = c.deposit(p, new BigDecimal("0.01"));
        assertThat(r.success()).isFalse();
        assertThat(r.error()).contains("cap");
        assertThat(c.balance(p)).isEqualByComparingTo("100");
        assertThat(saved.get(p)).isEqualByComparingTo("100");
    }

    @Test
    void unlimitedWhenNoCapAndStartingBalance()
    {
        BuiltinCore c = core(null);
        assertThat(c.balance(p)).isEqualByComparingTo("10");
        assertThat(c.deposit(p, new BigDecimal("1000000")).success()).isTrue();
        assertThat(c.hasAccount(p)).isTrue();
    }

    @Test
    void withdrawRulesAndRounding()
    {
        BuiltinCore c = core(null);
        assertThat(c.withdraw(p, new BigDecimal("10.01")).success()).isFalse();
        assertThat(c.withdraw(p, new BigDecimal("-1")).success()).isFalse();
        assertThat(c.withdraw(p, new BigDecimal("2.345")).success()).isTrue();
        assertThat(c.balance(p)).isEqualByComparingTo("7.66"); // 2.345 -> 2.34 (HALF_EVEN)
        assertThat(c.has(p, new BigDecimal("7.66"))).isTrue();
        assertThat(c.has(p, new BigDecimal("7.67"))).isFalse();
    }

    @Test
    void accountsPersistAndLoad()
    {
        BuiltinCore c = core(null);
        assertThat(c.createAccount(p)).isTrue();
        assertThat(c.createAccount(p)).isFalse();
        BuiltinCore loaded = new BuiltinCore(2, BigDecimal.ZERO, id -> null, (a, b) -> {}, Map.of(p, new BigDecimal("42.5")));
        assertThat(loaded.balance(p)).isEqualByComparingTo("42.5");
    }
}
