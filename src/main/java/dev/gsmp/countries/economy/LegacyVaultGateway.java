package dev.gsmp.countries.economy;

import dev.gsmp.countries.sched.Scheduling;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Original Vault API adapter. Doubles only cross this boundary; every call runs on the main thread. */
public final class LegacyVaultGateway implements EconomyGateway
{
    private final Economy eco;
    private final Scheduling scheduling;

    public LegacyVaultGateway(@NotNull Economy eco, @NotNull Scheduling scheduling)
    {
        this.eco = eco;
        this.scheduling = scheduling;
    }

    @Override public boolean available() { return eco.isEnabled(); }
    @Override public @NotNull String describe() { return "Vault (" + eco.getName() + ")"; }
    @Override public int fractionalDigits() { return Math.max(0, eco.fractionalDigits() < 0 ? 2 : eco.fractionalDigits()); }
    @Override public @NotNull String format(@NotNull BigDecimal amount) { return eco.format(amount.doubleValue()); }

    private double toDouble(BigDecimal a)
    {
        return a.setScale(fractionalDigits(), RoundingMode.HALF_EVEN).doubleValue();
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
        return onMain(() -> BigDecimal.valueOf(eco.getBalance(Bukkit.getOfflinePlayer(player))));
    }

    @Override
    public @NotNull CompletableFuture<EcoResult> withdraw(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        return onMain(() ->
        {
            var op = Bukkit.getOfflinePlayer(player);
            double d = toDouble(amount);
            if (!eco.has(op, d)) return EcoResult.fail("Insufficient funds");
            return convert(eco.withdrawPlayer(op, d));
        });
    }

    @Override
    public @NotNull CompletableFuture<EcoResult> deposit(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        return onMain(() -> convert(eco.depositPlayer(Bukkit.getOfflinePlayer(player), toDouble(amount))));
    }

    private static EcoResult convert(EconomyResponse r)
    {
        if (r == null) return EcoResult.fail("provider returned no response");
        return r.transactionSuccess() ? EcoResult.ok(BigDecimal.valueOf(r.balance)) : EcoResult.fail(r.errorMessage == null || r.errorMessage.isBlank() ? r.type.name() : r.errorMessage);
    }
}
