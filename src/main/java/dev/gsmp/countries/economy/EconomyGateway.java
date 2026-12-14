package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The only door to an economy provider. Futures may complete on any thread: callers hop back to the main thread
 * with {@code Scheduling}. Implementations must be safe to call from the main thread without blocking it, and
 * must never block on a future themselves.
 */
public interface EconomyGateway
{
    boolean available();

    /** Short description for logs and /countryadmin, e.g. "VaultUnlocked (Essentials)". */
    @NotNull String describe();

    int fractionalDigits();

    @NotNull String format(@NotNull BigDecimal amount);

    @NotNull CompletableFuture<BigDecimal> balance(@NotNull UUID player);

    /** Checks the player can afford it first, then withdraws. Fails (success=false) without taking money otherwise. */
    @NotNull CompletableFuture<EcoResult> withdraw(@NotNull UUID player, @NotNull BigDecimal amount);

    @NotNull CompletableFuture<EcoResult> deposit(@NotNull UUID player, @NotNull BigDecimal amount);
}
