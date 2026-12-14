package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Balance ledger of the BUILTIN economy. Thread-safe. It rejects any deposit that would take a balance above the
 * player's cap, no matter which plugin calls it. Persistence is delegated through {@code persist} (write-behind).
 */
public final class BuiltinCore
{
    private final int digits;
    private final BigDecimal startingBalance;
    private final Function<UUID, BigDecimal> capLookup;
    private final BiConsumer<UUID, BigDecimal> persist;
    private final Map<UUID, BigDecimal> balances = new HashMap<>();

    /**
     * @param capLookup returns the player's cap, or null for unlimited (cap mode off, or bypass permission)
     */
    public BuiltinCore(int digits, @NotNull BigDecimal startingBalance, @NotNull Function<UUID, BigDecimal> capLookup,
                       @NotNull BiConsumer<UUID, BigDecimal> persist, @NotNull Map<UUID, BigDecimal> loaded)
    {
        this.digits = digits;
        this.startingBalance = startingBalance.setScale(digits, RoundingMode.HALF_EVEN);
        this.capLookup = capLookup;
        this.persist = persist;
        this.balances.putAll(loaded);
    }

    public int digits() { return digits; }

    private BigDecimal round(BigDecimal a)
    {
        return a.setScale(digits, RoundingMode.HALF_EVEN);
    }

    public synchronized boolean hasAccount(@NotNull UUID p)
    {
        return balances.containsKey(p);
    }

    public synchronized boolean createAccount(@NotNull UUID p)
    {
        if (balances.containsKey(p)) return false;
        balances.put(p, startingBalance);
        persist.accept(p, startingBalance);
        return true;
    }

    public synchronized @NotNull BigDecimal balance(@NotNull UUID p)
    {
        return balances.getOrDefault(p, startingBalance);
    }

    public synchronized boolean has(@NotNull UUID p, @NotNull BigDecimal amount)
    {
        return balance(p).compareTo(round(amount)) >= 0;
    }

    public synchronized @NotNull Map<UUID, BigDecimal> snapshot()
    {
        return new HashMap<>(balances);
    }

    public synchronized @NotNull EcoResult withdraw(@NotNull UUID p, @NotNull BigDecimal raw)
    {
        BigDecimal a = round(raw);
        if (a.signum() < 0) return EcoResult.fail("Cannot withdraw negative funds");
        BigDecimal bal = balance(p);
        if (bal.compareTo(a) < 0) return EcoResult.fail("Insufficient funds");
        BigDecimal now = bal.subtract(a);
        balances.put(p, now);
        persist.accept(p, now);
        return EcoResult.ok(now);
    }

    public synchronized @NotNull EcoResult deposit(@NotNull UUID p, @NotNull BigDecimal raw)
    {
        BigDecimal a = round(raw);
        if (a.signum() < 0) return EcoResult.fail("Cannot deposit negative funds");
        BigDecimal now = balance(p).add(a);
        BigDecimal cap = capLookup.apply(p);
        if (cap != null && now.compareTo(cap) > 0)
        {
            return EcoResult.fail("Balance cap exceeded (cap " + cap.toPlainString() + ")");
        }
        balances.put(p, now);
        persist.accept(p, now);
        return EcoResult.ok(now);
    }

    public synchronized @Nullable BigDecimal setBalanceUnchecked(@NotNull UUID p, @NotNull BigDecimal value)
    {
        BigDecimal v = round(value);
        balances.put(p, v);
        persist.accept(p, v);
        return v;
    }
}
