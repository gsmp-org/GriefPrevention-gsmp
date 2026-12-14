package dev.gsmp.countries.economy;

import dev.gsmp.countries.config.CountriesConfig;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Balance cap rules.
 * <ul>
 *   <li>OFF: no cap.</li>
 *   <li>SOFT: this plugin never deposits above the cap (the excess goes to the overflow ledger). It cannot stop other
 *   plugins from depositing.</li>
 *   <li>BUILTIN: same logic here; additionally the built-in provider rejects any deposit above the cap.</li>
 * </ul>
 */
public final class BalanceCapService implements CapAwareDeposit
{
    private final Supplier<CountriesConfig> config;
    private final Stores.CapStore store;
    private final EconomyGateway gateway;
    private final Predicate<UUID> hasBypass;
    private final Logger log;

    public BalanceCapService(@NotNull Supplier<CountriesConfig> config, @NotNull Stores.CapStore store, @NotNull EconomyGateway gateway,
                             @NotNull Predicate<UUID> hasBypass, @NotNull Logger log)
    {
        this.config = config;
        this.store = store;
        this.gateway = gateway;
        this.hasBypass = hasBypass;
        this.log = log;
    }

    public CountriesConfig.CapMode mode()
    {
        return config.get().economy().balanceCap().mode();
    }

    public boolean enforced(@NotNull UUID player)
    {
        return mode() != CountriesConfig.CapMode.OFF && !hasBypass.test(player);
    }

    /** The player's cap, or null when unlimited (mode OFF or bypass permission). */
    public @NotNull CompletableFuture<@Nullable BigDecimal> capOf(@NotNull UUID player)
    {
        if (!enforced(player)) return CompletableFuture.completedFuture(null);
        BigDecimal def = config.get().economy().balanceCap().defaultCap();
        return store.getCap(player).thenApply(o -> o.map(c -> c.max(def)).orElse(def));
    }

    /** The next purchasable tier above the player's current cap. */
    public @NotNull CompletableFuture<Optional<CountriesConfig.Tier>> nextTier(@NotNull UUID player)
    {
        BigDecimal def = config.get().economy().balanceCap().defaultCap();
        return store.getCap(player).thenApply(o ->
        {
            BigDecimal current = o.map(c -> c.max(def)).orElse(def);
            return config.get().economy().balanceCap().tiers().stream().filter(t -> t.cap().compareTo(current) > 0).findFirst();
        });
    }

    /** Persists a new cap. Called by the upgrade operation after the price was withdrawn. */
    public @NotNull CompletableFuture<Void> setCap(@NotNull UUID player, @NotNull BigDecimal cap)
    {
        return store.setCap(player, cap);
    }

    @Override
    public @NotNull CompletableFuture<Outcome> deposit(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        if (amount.signum() <= 0) return CompletableFuture.completedFuture(new Outcome(true, BigDecimal.ZERO, BigDecimal.ZERO, ""));
        return capOf(player).thenCompose(cap ->
        {
            if (cap == null) return payDirect(player, amount);
            return gateway.balance(player).thenCompose(balance ->
            {
                BigDecimal room = cap.subtract(balance).max(BigDecimal.ZERO);
                BigDecimal pay = amount.min(room);
                BigDecimal over = amount.subtract(pay);
                if (pay.signum() == 0) return creditOverflow(player, over, BigDecimal.ZERO);
                return gateway.deposit(player, pay).thenCompose(r ->
                {
                    if (!r.success())
                    {
                        // nothing was paid: keep the whole amount safe in the overflow ledger
                        return creditOverflow(player, amount, BigDecimal.ZERO).thenApply(o -> o.success()
                                ? new Outcome(true, BigDecimal.ZERO, amount, "deposit failed (" + r.error() + "), credited to overflow")
                                : o);
                    }
                    if (over.signum() == 0) return CompletableFuture.completedFuture(new Outcome(true, pay, BigDecimal.ZERO, ""));
                    return creditOverflow(player, over, pay);
                });
            });
        }).exceptionally(t -> new Outcome(false, BigDecimal.ZERO, BigDecimal.ZERO, String.valueOf(t.getMessage())));
    }

    private CompletableFuture<Outcome> payDirect(UUID player, BigDecimal amount)
    {
        return gateway.deposit(player, amount).thenApply(r -> r.success()
                ? new Outcome(true, amount, BigDecimal.ZERO, "")
                : new Outcome(false, BigDecimal.ZERO, BigDecimal.ZERO, r.error()));
    }

    private CompletableFuture<Outcome> creditOverflow(UUID player, BigDecimal over, BigDecimal paid)
    {
        return store.addOverflow(player, over).handle((v, t) ->
        {
            if (t != null)
            {
                log.severe("Could not credit overflow " + over + " to " + player + ": " + t);
                return new Outcome(false, paid, BigDecimal.ZERO, "overflow ledger write failed");
            }
            return new Outcome(true, paid, over, "");
        });
    }

    /**
     * Pays out as much overflow as the cap allows. Reduces the stored overflow before depositing and restores it if
     * the deposit fails, so money is never created twice.
     */
    public @NotNull CompletableFuture<BigDecimal> claimOverflow(@NotNull UUID player)
    {
        return store.getOverflow(player).thenCompose(overflow ->
        {
            if (overflow.signum() <= 0) return CompletableFuture.completedFuture(BigDecimal.ZERO);
            return capOf(player).thenCompose(cap -> gateway.balance(player).thenCompose(balance ->
            {
                BigDecimal room = cap == null ? overflow : cap.subtract(balance).max(BigDecimal.ZERO);
                BigDecimal pay = overflow.min(room);
                if (pay.signum() <= 0) return CompletableFuture.completedFuture(BigDecimal.ZERO);
                return store.setOverflow(player, overflow.subtract(pay)).thenCompose(v -> gateway.deposit(player, pay).thenCompose(r ->
                {
                    if (r.success()) return CompletableFuture.completedFuture(pay);
                    return store.setOverflow(player, overflow).thenApply(x -> BigDecimal.ZERO);
                }));
            }));
        });
    }

    /**
     * clamp-on-join: moves money above the cap into the overflow ledger. Returns the amount moved (zero if none).
     * Logs every clamp.
     */
    public @NotNull CompletableFuture<BigDecimal> clampOnJoin(@NotNull UUID player, @NotNull String playerName)
    {
        CountriesConfig.BalanceCap c = config.get().economy().balanceCap();
        if (c.mode() != CountriesConfig.CapMode.SOFT || !c.clampOnJoin() || !enforced(player))
        {
            return CompletableFuture.completedFuture(BigDecimal.ZERO);
        }
        return capOf(player).thenCompose(cap -> gateway.balance(player).thenCompose(balance ->
        {
            if (cap == null || balance.compareTo(cap) <= 0) return CompletableFuture.completedFuture(BigDecimal.ZERO);
            BigDecimal excess = balance.subtract(cap);
            return gateway.withdraw(player, excess).thenCompose(w ->
            {
                if (!w.success()) return CompletableFuture.completedFuture(BigDecimal.ZERO);
                return store.addOverflow(player, excess).handle((v, t) ->
                {
                    if (t != null)
                    {
                        log.severe("Clamp of " + excess + " for " + playerName + " withdrew money but the overflow write failed: " + t);
                        gateway.deposit(player, excess); // give it back
                        return BigDecimal.ZERO;
                    }
                    log.info("Balance cap clamp: moved " + excess + " from " + playerName + " (" + player + ") to the overflow ledger (balance " + balance + ", cap " + cap + ")");
                    return excess;
                });
            });
        }));
    }
}
