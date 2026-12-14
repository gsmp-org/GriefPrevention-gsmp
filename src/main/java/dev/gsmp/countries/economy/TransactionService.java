package dev.gsmp.countries.economy;

import dev.gsmp.countries.sched.Scheduling;
import dev.gsmp.countries.territory.Failure;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * The only class that moves money. Pipeline for a purchase (see README "Money handling"):
 * validate+reserve → ledger PENDING → withdraw → mark WITHDRAWN → apply → ledger COMMITTED, with a refund on any
 * failure after the withdrawal. Payouts apply first and pay second; a failed payout lands in the overflow ledger.
 * Never blocks on a future; every callback hops back to the main thread through {@link Scheduling}.
 */
public final class TransactionService
{
    public static final String NOTE_WITHDRAWN = "WITHDRAWN";
    public static final String NOTE_PAID = "PAID";
    public static final long RECOVERY_AGE_MILLIS = 5 * 60_000L;
    private static final long PROVIDER_TIMEOUT_SECONDS = 30;

    private final Scheduling scheduling;
    private final EconomyGateway gateway;
    private final Stores.LedgerStore ledger;
    private final Stores.CapStore capStore;
    private final CapAwareDeposit capDeposit;
    private final LongSupplier clock;
    private final Logger log;
    private final Set<UUID> busy = new HashSet<>();

    public TransactionService(@NotNull Scheduling scheduling, @NotNull EconomyGateway gateway, @NotNull Stores.LedgerStore ledger,
                              @NotNull Stores.CapStore capStore, @NotNull CapAwareDeposit capDeposit, @NotNull LongSupplier clock,
                              @NotNull Logger log)
    {
        this.scheduling = scheduling;
        this.gateway = gateway;
        this.ledger = ledger;
        this.capStore = capStore;
        this.capDeposit = capDeposit;
        this.clock = clock;
        this.log = log;
    }

    public boolean isBusy(@NotNull UUID player)
    {
        return busy.contains(player);
    }

    private BigDecimal normalize(BigDecimal amount)
    {
        int digits = gateway.available() ? Math.max(0, gateway.fractionalDigits()) : 2;
        return amount.setScale(digits, RoundingMode.HALF_EVEN);
    }

    // ================================================================ purchases

    /** Main thread only. Completes on the main thread. */
    public @NotNull CompletableFuture<TxResult> purchase(@NotNull UUID player, @NotNull LedgerType type, @NotNull BigDecimal rawAmount,
                                                          @Nullable Long countryId, @NotNull Map<String, String> payload,
                                                          @NotNull Operation op)
    {
        CompletableFuture<TxResult> done = new CompletableFuture<>();
        if (!busy.add(player))
        {
            done.complete(TxResult.of(TxResult.Outcome.BUSY, rawAmount, null, "transaction in progress"));
            return done;
        }
        BigDecimal amount = normalize(rawAmount);
        boolean free = amount.signum() == 0;
        if (!free && !gateway.available())
        {
            busy.remove(player);
            done.complete(TxResult.of(TxResult.Outcome.NO_ECONOMY, amount, null, "no economy"));
            return done;
        }
        Optional<Failure> rejected;
        try
        {
            rejected = op.begin();
        }
        catch (RuntimeException e)
        {
            finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED, amount, null, "begin threw: " + e));
            log.log(java.util.logging.Level.SEVERE, "operation begin failed", e);
            return done;
        }
        if (rejected.isPresent())
        {
            finish(player, op, done, new TxResult(TxResult.Outcome.REJECTED, rejected.get(), amount, null, "rejected"));
            return done;
        }
        long now = clock.getAsLong();
        LedgerEntry entry = new LedgerEntry(UUID.randomUUID().toString(), player, type, amount, LedgerStatus.PENDING,
                Json.write(payload), countryId, now, now, "");
        ledger.insert(entry).whenComplete((v, err) -> scheduling.runSync(() ->
        {
            if (err != null)
            {
                log.log(java.util.logging.Level.SEVERE, "ledger insert failed, nothing withdrawn", err);
                finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED, amount, entry.id(), "ledger unavailable"));
                return;
            }
            if (free) applyAndCommit(player, op, done, entry, false);
            else withdrawStep(player, op, done, entry);
        }));
        return done;
    }

    private void withdrawStep(UUID player, Operation op, CompletableFuture<TxResult> done, LedgerEntry entry)
    {
        gateway.withdraw(player, entry.amount()).orTimeout(PROVIDER_TIMEOUT_SECONDS, TimeUnit.SECONDS).whenComplete((res, err) -> scheduling.runSync(() ->
        {
            if (err != null)
            {
                // we cannot know whether the provider took the money: park it for an admin, never guess
                log.severe("Withdraw of " + entry.amount() + " from " + player + " did not complete (" + err + "). Ledger " + entry.id() + " needs review.");
                ledger.updateStatus(entry.id(), LedgerStatus.REFUND_FAILED, "withdraw outcome unknown: " + err.getMessage());
                finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED_REFUND_FAILED, entry.amount(), entry.id(), "withdraw outcome unknown"));
                return;
            }
            if (!res.success())
            {
                ledger.updateStatus(entry.id(), LedgerStatus.REFUNDED, "withdraw refused, nothing taken: " + res.error());
                boolean funds = res.error().toLowerCase().contains("insufficient") || res.error().toLowerCase().contains("funds") || res.error().toLowerCase().contains("enough");
                finish(player, op, done, TxResult.of(funds ? TxResult.Outcome.INSUFFICIENT_FUNDS : TxResult.Outcome.FAILED, entry.amount(), entry.id(), res.error()));
                return;
            }
            // money is gone: record it before touching state, so recovery knows a refund is owed
            ledger.setNote(entry.id(), NOTE_WITHDRAWN).whenComplete((v, e2) -> scheduling.runSync(() ->
            {
                if (e2 != null)
                {
                    log.log(java.util.logging.Level.SEVERE, "could not mark ledger WITHDRAWN, refunding", e2);
                    refund(player, op, done, entry, "ledger write failed after withdraw");
                    return;
                }
                applyAndCommit(player, op, done, entry, true);
            }));
        }));
    }

    private void applyAndCommit(UUID player, Operation op, CompletableFuture<TxResult> done, LedgerEntry entry, boolean withdrawn)
    {
        try
        {
            op.apply();
        }
        catch (RuntimeException e)
        {
            log.log(java.util.logging.Level.SEVERE, "apply failed after withdraw=" + withdrawn, e);
            if (withdrawn)
            {
                refund(player, op, done, entry, "apply failed: " + e);
            }
            else
            {
                ledger.updateStatus(entry.id(), LedgerStatus.REFUNDED, "apply failed, nothing taken");
                finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED, entry.amount(), entry.id(), "apply failed"));
            }
            return;
        }
        ledger.updateStatus(entry.id(), LedgerStatus.COMMITTED, withdrawn ? "paid" : "free").whenComplete((v, e) ->
        {
            // a failed status write leaves PENDING; startup recovery sees the change exists and commits it
            if (e != null) log.log(java.util.logging.Level.WARNING, "could not mark ledger " + entry.id() + " COMMITTED", e);
        });
        finish(player, op, done, TxResult.of(TxResult.Outcome.COMMITTED, entry.amount(), entry.id(), ""));
    }

    private void refund(UUID player, Operation op, CompletableFuture<TxResult> done, LedgerEntry entry, String reason)
    {
        gateway.deposit(player, entry.amount()).orTimeout(PROVIDER_TIMEOUT_SECONDS, TimeUnit.SECONDS).whenComplete((res, err) -> scheduling.runSync(() ->
        {
            if (err == null && res.success())
            {
                ledger.updateStatus(entry.id(), LedgerStatus.REFUNDED, reason);
                finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED_REFUNDED, entry.amount(), entry.id(), reason));
            }
            else
            {
                String why = err != null ? String.valueOf(err.getMessage()) : res.error();
                log.severe("REFUND FAILED: " + entry.amount() + " owed to " + player + " (ledger " + entry.id() + "): " + why);
                ledger.updateStatus(entry.id(), LedgerStatus.REFUND_FAILED, reason + "; refund failed: " + why);
                finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED_REFUND_FAILED, entry.amount(), entry.id(), why));
            }
        }));
    }

    // ================================================================ payouts

    /**
     * Applies the change first, then pays {@code rawAmount} through the balance cap rules. If the deposit fails the
     * whole amount is credited to the overflow ledger, so the player can still claim it.
     */
    public @NotNull CompletableFuture<TxResult> payout(@NotNull UUID player, @NotNull LedgerType type, @NotNull BigDecimal rawAmount,
                                                        @Nullable Long countryId, @NotNull Map<String, String> payload,
                                                        @NotNull Operation op)
    {
        CompletableFuture<TxResult> done = new CompletableFuture<>();
        if (!busy.add(player))
        {
            done.complete(TxResult.of(TxResult.Outcome.BUSY, rawAmount, null, "transaction in progress"));
            return done;
        }
        BigDecimal amount = normalize(rawAmount);
        Optional<Failure> rejected;
        try
        {
            rejected = op.begin();
        }
        catch (RuntimeException e)
        {
            log.log(java.util.logging.Level.SEVERE, "operation begin failed", e);
            finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED, amount, null, "begin threw"));
            return done;
        }
        if (rejected.isPresent())
        {
            finish(player, op, done, new TxResult(TxResult.Outcome.REJECTED, rejected.get(), amount, null, "rejected"));
            return done;
        }
        long now = clock.getAsLong();
        LedgerEntry entry = new LedgerEntry(UUID.randomUUID().toString(), player, type, amount, LedgerStatus.PENDING,
                Json.write(payload), countryId, now, now, "");
        ledger.insert(entry).whenComplete((v, err) -> scheduling.runSync(() ->
        {
            if (err != null)
            {
                log.log(java.util.logging.Level.SEVERE, "ledger insert failed, payout not applied", err);
                finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED, amount, entry.id(), "ledger unavailable"));
                return;
            }
            try
            {
                op.apply();
            }
            catch (RuntimeException e)
            {
                log.log(java.util.logging.Level.SEVERE, "payout apply failed", e);
                ledger.updateStatus(entry.id(), LedgerStatus.REFUNDED, "apply failed, nothing paid");
                finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED, amount, entry.id(), "apply failed"));
                return;
            }
            if (amount.signum() == 0 || !gateway.available())
            {
                // no provider: credit the overflow ledger so nothing is lost
                if (amount.signum() > 0)
                {
                    capStore.addOverflow(player, amount).whenComplete((x, e) -> scheduling.runSync(() -> settlePayout(player, op, done, entry, e == null, "no economy, credited to overflow")));
                }
                else settlePayout(player, op, done, entry, true, "free");
                return;
            }
            capDeposit.deposit(player, amount).orTimeout(PROVIDER_TIMEOUT_SECONDS, TimeUnit.SECONDS).whenComplete((out, e) -> scheduling.runSync(() ->
            {
                if (e == null && out.success())
                {
                    ledger.setNote(entry.id(), NOTE_PAID);
                    settlePayout(player, op, done, entry, true, out.overflow().signum() > 0 ? "paid " + out.paid() + ", overflow " + out.overflow() : "paid");
                }
                else
                {
                    String why = e != null ? String.valueOf(e.getMessage()) : out.error();
                    capStore.addOverflow(player, amount).whenComplete((x, e2) -> scheduling.runSync(() ->
                            settlePayout(player, op, done, entry, e2 == null, "deposit failed (" + why + "), credited to overflow")));
                }
            }));
        }));
        return done;
    }

    private void settlePayout(UUID player, Operation op, CompletableFuture<TxResult> done, LedgerEntry entry, boolean ok, String note)
    {
        if (ok)
        {
            ledger.updateStatus(entry.id(), LedgerStatus.COMMITTED, note);
            finish(player, op, done, TxResult.of(TxResult.Outcome.COMMITTED, entry.amount(), entry.id(), note));
        }
        else
        {
            log.severe("PAYOUT LOST: " + entry.amount() + " owed to " + player + " (ledger " + entry.id() + ")");
            ledger.updateStatus(entry.id(), LedgerStatus.REFUND_FAILED, note + "; could not be saved");
            finish(player, op, done, TxResult.of(TxResult.Outcome.FAILED_REFUND_FAILED, entry.amount(), entry.id(), note));
        }
    }

    private void finish(UUID player, Operation op, CompletableFuture<TxResult> done, TxResult result)
    {
        try
        {
            op.end();
        }
        catch (RuntimeException e)
        {
            log.log(java.util.logging.Level.WARNING, "operation end failed", e);
        }
        busy.remove(player);
        done.complete(result);
    }

    // ================================================================ recovery + admin

    /** Decides whether the change a ledger row describes made it into the data. */
    public interface ChangeProbe extends Predicate<LedgerEntry> {}

    /**
     * Startup recovery for PENDING rows older than 5 minutes.
     * <ul>
     * <li>Purchase, change exists → COMMITTED.</li>
     * <li>Purchase, no change, money was withdrawn → refund → REFUNDED (or REFUND_FAILED).</li>
     * <li>Purchase, no change, money never withdrawn → REFUNDED (void).</li>
     * <li>Payout, paid → COMMITTED; change applied but payment unconfirmed → REFUND_FAILED for admin review
     *     (we never pay twice); change not applied → REFUNDED (void).</li>
     * </ul>
     */
    public @NotNull CompletableFuture<List<String>> recover(@NotNull ChangeProbe probe)
    {
        return ledger.pendingOlderThan(clock.getAsLong() - RECOVERY_AGE_MILLIS).thenCompose(rows ->
        {
            List<CompletableFuture<String>> work = new ArrayList<>();
            for (LedgerEntry e : rows) work.add(recoverOne(e, probe));
            return CompletableFuture.allOf(work.toArray(new CompletableFuture[0])).thenApply(v -> work.stream().map(CompletableFuture::join).toList());
        });
    }

    private CompletableFuture<String> recoverOne(LedgerEntry e, ChangeProbe probe)
    {
        boolean changeExists;
        try
        {
            changeExists = probe.test(e);
        }
        catch (RuntimeException ex)
        {
            return CompletableFuture.completedFuture(e.id() + ": probe failed " + ex);
        }
        if (e.type().isPurchase())
        {
            if (changeExists) return ledger.updateStatus(e.id(), LedgerStatus.COMMITTED, "recovered: change exists").thenApply(v -> e.id() + ": COMMITTED");
            if (!NOTE_WITHDRAWN.equals(e.note())) return ledger.updateStatus(e.id(), LedgerStatus.REFUNDED, "recovered: never withdrawn").thenApply(v -> e.id() + ": REFUNDED (void)");
            return gateway.deposit(e.player(), e.amount()).handle((r, t) -> r != null && t == null && r.success()).thenCompose(ok -> ok
                    ? ledger.updateStatus(e.id(), LedgerStatus.REFUNDED, "recovered: refunded").thenApply(v -> e.id() + ": REFUNDED")
                    : ledger.updateStatus(e.id(), LedgerStatus.REFUND_FAILED, "recovered: refund failed").thenApply(v ->
                    {
                        log.severe("REFUND FAILED during recovery: " + e.amount() + " owed to " + e.player() + " (ledger " + e.id() + ")");
                        return e.id() + ": REFUND_FAILED";
                    }));
        }
        if (NOTE_PAID.equals(e.note())) return ledger.updateStatus(e.id(), LedgerStatus.COMMITTED, "recovered: paid").thenApply(v -> e.id() + ": COMMITTED");
        if (changeExists) return ledger.updateStatus(e.id(), LedgerStatus.REFUND_FAILED, "recovered: change applied, payment unconfirmed - review").thenApply(v -> e.id() + ": REFUND_FAILED (review)");
        return ledger.updateStatus(e.id(), LedgerStatus.REFUNDED, "recovered: change not applied, nothing paid").thenApply(v -> e.id() + ": REFUNDED (void)");
    }

    /** /countryadmin resolve: retry the refund (retry=true) or accept the loss manually (retry=false). */
    public @NotNull CompletableFuture<String> resolve(@NotNull String ledgerId, boolean retryRefund)
    {
        return ledger.find(ledgerId).thenCompose(opt ->
        {
            if (opt.isEmpty()) return CompletableFuture.completedFuture("no such ledger entry");
            LedgerEntry e = opt.get();
            if (!e.status().canTransitionTo(retryRefund ? LedgerStatus.REFUNDED : LedgerStatus.RESOLVED))
            {
                return CompletableFuture.completedFuture("entry is " + e.status() + ", nothing to resolve");
            }
            if (!retryRefund) return ledger.updateStatus(e.id(), LedgerStatus.RESOLVED, "resolved manually").thenApply(v -> "marked RESOLVED");
            return capDeposit.deposit(e.player(), e.amount()).thenCompose(out -> out.success()
                    ? ledger.updateStatus(e.id(), LedgerStatus.REFUNDED, "refund retried").thenApply(v -> "refunded " + e.amount())
                    : CompletableFuture.completedFuture("refund failed again: " + out.error()));
        });
    }
}
