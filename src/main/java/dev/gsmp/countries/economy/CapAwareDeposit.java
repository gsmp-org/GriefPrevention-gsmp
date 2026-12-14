package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Pays money to a player without ever exceeding their balance cap; the remainder goes to the overflow ledger. */
public interface CapAwareDeposit
{
    /**
     * @param paid     amount actually deposited
     * @param overflow amount credited to the overflow ledger instead
     */
    record Outcome(boolean success, @NotNull BigDecimal paid, @NotNull BigDecimal overflow, @NotNull String error) {}

    @NotNull CompletableFuture<Outcome> deposit(@NotNull UUID player, @NotNull BigDecimal amount);
}
