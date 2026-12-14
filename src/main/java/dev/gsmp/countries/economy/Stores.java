package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Async persistence ports used by the economy layer. Implemented by the SQL storage and by in-memory fakes in tests. */
public final class Stores
{
    private Stores() {}

    public interface LedgerStore
    {
        @NotNull CompletableFuture<Void> insert(@NotNull LedgerEntry entry);

        /** Moves a row to a new state. Fails the future with IllegalStateException on an illegal transition. */
        @NotNull CompletableFuture<Void> updateStatus(@NotNull String id, @NotNull LedgerStatus status, @NotNull String note);

        /** Sets the note without changing the state (used for stage markers such as WITHDRAWN and PAID). */
        @NotNull CompletableFuture<Void> setNote(@NotNull String id, @NotNull String note);

        @NotNull CompletableFuture<Optional<LedgerEntry>> find(@NotNull String id);

        @NotNull CompletableFuture<List<LedgerEntry>> pendingOlderThan(long createdBeforeMillis);

        /** Newest first. {@code player} may be null for all players. */
        @NotNull CompletableFuture<List<LedgerEntry>> recent(UUID player, int limit);

        /** Money spent by a country: committed purchases minus committed payouts. */
        @NotNull CompletableFuture<BigDecimal> netSpent(long countryId);
    }

    public interface CapStore
    {
        /** Purchased cap for a player, or empty if never upgraded. */
        @NotNull CompletableFuture<Optional<BigDecimal>> getCap(@NotNull UUID player);

        @NotNull CompletableFuture<Void> setCap(@NotNull UUID player, @NotNull BigDecimal cap);

        @NotNull CompletableFuture<BigDecimal> getOverflow(@NotNull UUID player);

        @NotNull CompletableFuture<Void> addOverflow(@NotNull UUID player, @NotNull BigDecimal amount);

        /** Sets overflow to {@code remaining} (usually zero after a payout). */
        @NotNull CompletableFuture<Void> setOverflow(@NotNull UUID player, @NotNull BigDecimal remaining);
    }
}
