package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Used when no provider is registered: paid features are disabled, free ones keep working. */
public final class NoEconomyGateway implements EconomyGateway
{
    @Override public boolean available() { return false; }
    @Override public @NotNull String describe() { return "none"; }
    @Override public int fractionalDigits() { return 2; }
    @Override public @NotNull String format(@NotNull BigDecimal amount) { return amount.toPlainString(); }

    @Override
    public @NotNull CompletableFuture<BigDecimal> balance(@NotNull UUID player)
    {
        return CompletableFuture.failedFuture(new IllegalStateException("no economy provider"));
    }

    @Override
    public @NotNull CompletableFuture<EcoResult> withdraw(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        return CompletableFuture.completedFuture(EcoResult.fail("no economy provider"));
    }

    @Override
    public @NotNull CompletableFuture<EcoResult> deposit(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        return CompletableFuture.completedFuture(EcoResult.fail("no economy provider"));
    }
}
