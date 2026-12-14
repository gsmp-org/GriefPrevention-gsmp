package dev.gsmp.countries;

import dev.gsmp.countries.economy.EcoResult;
import dev.gsmp.countries.economy.EconomyGateway;
import dev.gsmp.countries.economy.LedgerEntry;
import dev.gsmp.countries.economy.LedgerStatus;
import dev.gsmp.countries.economy.LedgerType;
import dev.gsmp.countries.economy.Stores;
import dev.gsmp.countries.sched.Scheduling;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class Fakes
{
    private Fakes() {}

    /** Runs everything inline. */
    static final class DirectScheduling implements Scheduling
    {
        @Override public boolean isMainThread() { return true; }
        @Override public void runSync(@NotNull Runnable task) { task.run(); }
        @Override public void runAsync(@NotNull Runnable task) { task.run(); }
        @Override public @NotNull Task runLater(@NotNull Runnable task, long ticks) { return () -> {}; }
        @Override public @NotNull Task runTimer(@NotNull Runnable task, long d, long p) { return () -> {}; }
        @Override public @NotNull Task runAsyncTimer(@NotNull Runnable task, long d, long p) { return () -> {}; }
    }

    static final class FakeEconomy implements EconomyGateway
    {
        final Map<UUID, BigDecimal> balances = new HashMap<>();
        boolean available = true;
        boolean failDeposit = false;
        /** When true, withdraw futures stay pending until {@link #completePending()}. */
        boolean deferWithdraw = false;
        int withdrawCalls = 0;
        int depositCalls = 0;
        final List<Runnable> pending = new ArrayList<>();

        void give(UUID p, String amount) { balances.put(p, new BigDecimal(amount)); }
        BigDecimal bal(UUID p) { return balances.getOrDefault(p, BigDecimal.ZERO); }

        void completePending()
        {
            List<Runnable> copy = new ArrayList<>(pending);
            pending.clear();
            copy.forEach(Runnable::run);
        }

        @Override public boolean available() { return available; }
        @Override public @NotNull String describe() { return "fake"; }
        @Override public int fractionalDigits() { return 2; }
        @Override public @NotNull String format(@NotNull BigDecimal a) { return a.toPlainString(); }
        @Override public @NotNull CompletableFuture<BigDecimal> balance(@NotNull UUID p) { return CompletableFuture.completedFuture(bal(p)); }

        @Override
        public @NotNull CompletableFuture<EcoResult> withdraw(@NotNull UUID p, @NotNull BigDecimal a)
        {
            withdrawCalls++;
            CompletableFuture<EcoResult> f = new CompletableFuture<>();
            Runnable r = () ->
            {
                if (bal(p).compareTo(a) < 0) f.complete(EcoResult.fail("Insufficient funds"));
                else
                {
                    balances.put(p, bal(p).subtract(a));
                    f.complete(EcoResult.ok(bal(p)));
                }
            };
            if (deferWithdraw) pending.add(r); else r.run();
            return f;
        }

        @Override
        public @NotNull CompletableFuture<EcoResult> deposit(@NotNull UUID p, @NotNull BigDecimal a)
        {
            depositCalls++;
            if (failDeposit) return CompletableFuture.completedFuture(EcoResult.fail("provider down"));
            balances.put(p, bal(p).add(a));
            return CompletableFuture.completedFuture(EcoResult.ok(bal(p)));
        }
    }

    static final class MemoryStores implements Stores.LedgerStore, Stores.CapStore
    {
        final Map<String, LedgerEntry> ledger = new LinkedHashMap<>();
        final Map<UUID, BigDecimal> caps = new HashMap<>();
        final Map<UUID, BigDecimal> overflow = new HashMap<>();
        boolean failInsert = false;

        LedgerEntry get(String id) { return ledger.get(id); }
        LedgerEntry only() { assert ledger.size() == 1 : ledger.size(); return ledger.values().iterator().next(); }

        @Override public @NotNull CompletableFuture<Void> insert(@NotNull LedgerEntry e)
        {
            if (failInsert) return CompletableFuture.failedFuture(new IllegalStateException("db down"));
            ledger.put(e.id(), e);
            return CompletableFuture.completedFuture(null);
        }

        @Override public @NotNull CompletableFuture<Void> updateStatus(@NotNull String id, @NotNull LedgerStatus s, @NotNull String note)
        {
            LedgerEntry e = ledger.get(id);
            if (e == null) return CompletableFuture.failedFuture(new IllegalStateException("missing"));
            if (!e.status().canTransitionTo(s)) return CompletableFuture.failedFuture(new IllegalStateException("illegal " + e.status() + "->" + s));
            ledger.put(id, e.withStatus(s, note, e.updatedAt()));
            return CompletableFuture.completedFuture(null);
        }

        @Override public @NotNull CompletableFuture<Void> setNote(@NotNull String id, @NotNull String note)
        {
            LedgerEntry e = ledger.get(id);
            ledger.put(id, e.withStatus(e.status(), note, e.updatedAt()));
            return CompletableFuture.completedFuture(null);
        }

        @Override public @NotNull CompletableFuture<Optional<LedgerEntry>> find(@NotNull String id) { return CompletableFuture.completedFuture(Optional.ofNullable(ledger.get(id))); }

        @Override public @NotNull CompletableFuture<List<LedgerEntry>> pendingOlderThan(long before)
        {
            return CompletableFuture.completedFuture(ledger.values().stream().filter(e -> e.status() == LedgerStatus.PENDING && e.createdAt() < before).toList());
        }

        @Override public @NotNull CompletableFuture<List<LedgerEntry>> recent(UUID p, int limit)
        {
            return CompletableFuture.completedFuture(ledger.values().stream().filter(e -> p == null || e.player().equals(p)).limit(limit).toList());
        }

        @Override public @NotNull CompletableFuture<BigDecimal> netSpent(long countryId)
        {
            BigDecimal sum = BigDecimal.ZERO;
            for (LedgerEntry e : ledger.values())
            {
                if (e.status() != LedgerStatus.COMMITTED || e.countryId() == null || e.countryId() != countryId) continue;
                sum = e.type().isPurchase() ? sum.add(e.amount()) : sum.subtract(e.amount());
            }
            return CompletableFuture.completedFuture(sum);
        }

        @Override public @NotNull CompletableFuture<Optional<BigDecimal>> getCap(@NotNull UUID p) { return CompletableFuture.completedFuture(Optional.ofNullable(caps.get(p))); }
        @Override public @NotNull CompletableFuture<Void> setCap(@NotNull UUID p, @NotNull BigDecimal c) { caps.put(p, c); return CompletableFuture.completedFuture(null); }
        @Override public @NotNull CompletableFuture<BigDecimal> getOverflow(@NotNull UUID p) { return CompletableFuture.completedFuture(overflow.getOrDefault(p, BigDecimal.ZERO)); }
        @Override public @NotNull CompletableFuture<Void> addOverflow(@NotNull UUID p, @NotNull BigDecimal a) { overflow.merge(p, a, BigDecimal::add); return CompletableFuture.completedFuture(null); }
        @Override public @NotNull CompletableFuture<Void> setOverflow(@NotNull UUID p, @NotNull BigDecimal r) { overflow.put(p, r); return CompletableFuture.completedFuture(null); }
    }

    static LedgerEntry pending(UUID player, LedgerType type, String amount, String note, long createdAt, Long countryId)
    {
        return new LedgerEntry(UUID.randomUUID().toString(), player, type, new BigDecimal(amount), LedgerStatus.PENDING, "{}", countryId, createdAt, createdAt, note);
    }
}
