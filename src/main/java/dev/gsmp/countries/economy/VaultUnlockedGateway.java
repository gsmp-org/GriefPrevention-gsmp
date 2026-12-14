package dev.gsmp.countries.economy;

import dev.gsmp.countries.sched.Scheduling;
import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyFutures;
import net.milkbowl.vault2.economy.EconomyResponse;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * VaultUnlocked (net.milkbowl.vault2) adapter. Providers that report {@code supportsAsync()} are called through
 * {@link EconomyFutures}; others run on the main thread.
 */
public final class VaultUnlockedGateway implements EconomyGateway
{
    private final Economy eco;
    private final String pluginName;
    private final @Nullable String currency;
    private final Scheduling scheduling;

    public VaultUnlockedGateway(@NotNull Economy eco, @NotNull String pluginName, @Nullable String currency, @NotNull Scheduling scheduling)
    {
        this.eco = eco;
        this.pluginName = pluginName;
        this.currency = currency == null || currency.isBlank() ? null : currency;
        this.scheduling = scheduling;
    }

    @Override public boolean available() { return eco.isEnabled(); }
    @Override public @NotNull String describe() { return "VaultUnlocked (" + eco.getName() + ")"; }

    @Override
    public int fractionalDigits()
    {
        try
        {
            String cur = currency != null ? currency : eco.getDefaultCurrency(pluginName);
            return Math.max(0, eco.fractionalDigits(cur));
        }
        catch (RuntimeException e)
        {
            return 2;
        }
    }

    @Override
    public @NotNull String format(@NotNull BigDecimal amount)
    {
        return currency != null ? eco.format(pluginName, amount, currency) : eco.format(pluginName, amount);
    }

    private BigDecimal round(BigDecimal a)
    {
        return a.setScale(fractionalDigits(), RoundingMode.HALF_EVEN);
    }

    private <T> CompletableFuture<T> onMain(Supplier<T> call)
    {
        CompletableFuture<T> f = new CompletableFuture<>();
        scheduling.runSync(() ->
        {
            try
            {
                f.complete(call.get());
            }
            catch (Throwable t)
            {
                f.completeExceptionally(t);
            }
        });
        return f;
    }

    @Override
    public @NotNull CompletableFuture<BigDecimal> balance(@NotNull UUID player)
    {
        if (eco.supportsAsync())
        {
            return currency != null ? EconomyFutures.balance(eco, pluginName, player, currency) : EconomyFutures.balance(eco, pluginName, player);
        }
        return onMain(() -> currency != null ? eco.balance(pluginName, player, currency) : eco.balance(pluginName, player));
    }

    @Override
    public @NotNull CompletableFuture<EcoResult> withdraw(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        BigDecimal a = round(amount);
        if (eco.supportsAsync())
        {
            CompletableFuture<Boolean> has = currency != null ? EconomyFutures.has(eco, pluginName, player, currency, a) : EconomyFutures.has(eco, pluginName, player, a);
            return has.thenCompose(ok ->
            {
                if (!ok) return CompletableFuture.completedFuture(EcoResult.fail("Insufficient funds"));
                CompletableFuture<EconomyResponse> w = currency != null ? EconomyFutures.withdraw(eco, pluginName, player, currency, a) : EconomyFutures.withdraw(eco, pluginName, player, a);
                return w.thenApply(VaultUnlockedGateway::convert);
            });
        }
        return onMain(() ->
        {
            boolean ok = currency != null ? eco.has(pluginName, player, currency, a) : eco.has(pluginName, player, a);
            if (!ok) return EcoResult.fail("Insufficient funds");
            return convert(currency != null ? eco.withdraw(pluginName, player, currency, a) : eco.withdraw(pluginName, player, a));
        });
    }

    @Override
    public @NotNull CompletableFuture<EcoResult> deposit(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        BigDecimal a = round(amount);
        if (eco.supportsAsync())
        {
            CompletableFuture<EconomyResponse> d = currency != null ? EconomyFutures.deposit(eco, pluginName, player, currency, a) : EconomyFutures.deposit(eco, pluginName, player, a);
            return d.thenApply(VaultUnlockedGateway::convert);
        }
        return onMain(() -> convert(currency != null ? eco.deposit(pluginName, player, currency, a) : eco.deposit(pluginName, player, a)));
    }

    private static EcoResult convert(@Nullable EconomyResponse r)
    {
        if (r == null) return EcoResult.fail("provider returned no response");
        return r.transactionSuccess() ? EcoResult.ok(r.balance) : EcoResult.fail(r.errorMessage != null && !r.errorMessage.isBlank() ? r.errorMessage : r.type.name());
    }
}
