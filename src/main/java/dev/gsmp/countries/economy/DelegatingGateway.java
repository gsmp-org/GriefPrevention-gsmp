package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Gateway whose provider is chosen after enable (economy plugins register their service late). Starts as
 * {@link NoEconomyGateway}, so paid features report "no economy" until a provider is found.
 */
public final class DelegatingGateway implements EconomyGateway
{
    private volatile EconomyGateway delegate = new NoEconomyGateway();

    public void set(@NotNull EconomyGateway gateway)
    {
        this.delegate = gateway;
    }

    public @NotNull EconomyGateway get()
    {
        return delegate;
    }

    @Override public boolean available() { return delegate.available(); }
    @Override public @NotNull String describe() { return delegate.describe(); }
    @Override public int fractionalDigits() { return delegate.fractionalDigits(); }
    @Override public @NotNull String format(@NotNull BigDecimal amount) { return delegate.format(amount); }
    @Override public @NotNull CompletableFuture<BigDecimal> balance(@NotNull UUID player) { return delegate.balance(player); }
    @Override public @NotNull CompletableFuture<EcoResult> withdraw(@NotNull UUID player, @NotNull BigDecimal amount) { return delegate.withdraw(player, amount); }
    @Override public @NotNull CompletableFuture<EcoResult> deposit(@NotNull UUID player, @NotNull BigDecimal amount) { return delegate.deposit(player, amount); }
}
