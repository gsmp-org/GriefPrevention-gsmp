package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Gateway straight onto {@link BuiltinCore}: no provider round trip, completes immediately. */
public final class BuiltinGateway implements EconomyGateway
{
    private final BuiltinCore core;
    private final String symbol;

    public BuiltinGateway(@NotNull BuiltinCore core, @NotNull String symbol)
    {
        this.core = core;
        this.symbol = symbol;
    }

    @Override public boolean available() { return true; }
    @Override public @NotNull String describe() { return "Countries built-in economy"; }
    @Override public int fractionalDigits() { return core.digits(); }
    @Override public @NotNull String format(@NotNull BigDecimal amount) { return amount.setScale(core.digits(), java.math.RoundingMode.HALF_EVEN).toPlainString() + symbol; }
    @Override public @NotNull CompletableFuture<BigDecimal> balance(@NotNull UUID p) { return CompletableFuture.completedFuture(core.balance(p)); }
    @Override public @NotNull CompletableFuture<EcoResult> withdraw(@NotNull UUID p, @NotNull BigDecimal a) { return CompletableFuture.completedFuture(core.withdraw(p, a)); }
    @Override public @NotNull CompletableFuture<EcoResult> deposit(@NotNull UUID p, @NotNull BigDecimal a) { return CompletableFuture.completedFuture(core.deposit(p, a)); }
}
