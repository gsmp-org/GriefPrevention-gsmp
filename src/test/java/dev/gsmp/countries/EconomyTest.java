package dev.gsmp.countries;

import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.economy.BalanceCapService;
import dev.gsmp.countries.economy.LedgerEntry;
import dev.gsmp.countries.economy.LedgerStatus;
import dev.gsmp.countries.economy.LedgerType;
import dev.gsmp.countries.economy.Operation;
import dev.gsmp.countries.economy.TransactionService;
import dev.gsmp.countries.economy.TxResult;
import dev.gsmp.countries.economy.TxResult.Outcome;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.territory.Actor;
import dev.gsmp.countries.territory.Failure;
import dev.gsmp.countries.territory.ReservationBook;
import dev.gsmp.countries.territory.TerritoryValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

class EconomyTest
{
    final Logger log = Logger.getLogger("test");
    Fakes.FakeEconomy eco;
    Fakes.MemoryStores stores;
    Map<String, Object> cfgMap;
    CountriesConfig cfg;
    BalanceCapService caps;
    TransactionService tx;
    long now = 10_000_000;
    UUID p = UUID.randomUUID();

    @BeforeEach
    void setUp()
    {
        eco = new Fakes.FakeEconomy();
        stores = new Fakes.MemoryStores();
        cfgMap = new HashMap<>();
        build();
        eco.give(p, "1000");
    }

    void build()
    {
        cfg = CountriesConfig.load(cfgMap);
        caps = new BalanceCapService(() -> cfg, stores, eco, id -> false, log);
        tx = new TransactionService(new Fakes.DirectScheduling(), eco, stores, stores, caps, () -> now, log);
    }

    static class Op implements Operation
    {
        final AtomicInteger begun = new AtomicInteger(), applied = new AtomicInteger(), ended = new AtomicInteger();
        Failure rejectWith;
        boolean throwOnApply;

        @Override public Optional<Failure> begin() { begun.incrementAndGet(); return Optional.ofNullable(rejectWith); }
        @Override public void apply() { applied.incrementAndGet(); if (throwOnApply) throw new IllegalStateException("boom"); }
        @Override public void end() { ended.incrementAndGet(); }
    }

    private TxResult buy(Op op, String amount)
    {
        return tx.purchase(p, LedgerType.FOUNDING, new BigDecimal(amount), 1L, Map.of("k", "v"), op).join();
    }

    // ------------------------------------------------------------ purchases

    @Test
    void purchaseCommitsAndLedgerIsCommitted()
    {
        Op op = new Op();
        TxResult r = buy(op, "500");
        assertThat(r.outcome()).isEqualTo(Outcome.COMMITTED);
        assertThat(eco.bal(p)).isEqualByComparingTo("500");
        assertThat(eco.withdrawCalls).isEqualTo(1);
        assertThat(op.applied.get()).isEqualTo(1);
        assertThat(op.ended.get()).isEqualTo(1);
        assertThat(stores.only().status()).isEqualTo(LedgerStatus.COMMITTED);
        assertThat(stores.only().payload()).contains("\"k\":\"v\"");
        assertThat(tx.isBusy(p)).isFalse();
    }

    @Test
    void insufficientFundsAppliesNothing()
    {
        Op op = new Op();
        TxResult r = buy(op, "5000");
        assertThat(r.outcome()).isEqualTo(Outcome.INSUFFICIENT_FUNDS);
        assertThat(op.applied.get()).isZero();
        assertThat(eco.bal(p)).isEqualByComparingTo("1000");
        assertThat(stores.only().status()).isEqualTo(LedgerStatus.REFUNDED);
        assertThat(tx.isBusy(p)).isFalse();
    }

    @Test
    void ruleRejectionMovesNoMoney()
    {
        Op op = new Op();
        op.rejectWith = Failure.of("err.zone", "radius", "200");
        TxResult r = buy(op, "500");
        assertThat(r.outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(r.failure().key()).isEqualTo("err.zone");
        assertThat(eco.withdrawCalls).isZero();
        assertThat(stores.ledger).isEmpty();
        assertThat(op.ended.get()).isEqualTo(1);
    }

    @Test
    void failureAfterWithdrawRefunds()
    {
        Op op = new Op();
        op.throwOnApply = true;
        TxResult r = buy(op, "500");
        assertThat(r.outcome()).isEqualTo(Outcome.FAILED_REFUNDED);
        assertThat(eco.bal(p)).isEqualByComparingTo("1000");
        assertThat(eco.withdrawCalls).isEqualTo(1);
        assertThat(eco.depositCalls).isEqualTo(1);
        assertThat(stores.only().status()).isEqualTo(LedgerStatus.REFUNDED);
        assertThat(tx.isBusy(p)).isFalse();
    }

    @Test
    void failedRefundIsRecordedForAdmin()
    {
        Op op = new Op();
        op.throwOnApply = true;
        eco.failDeposit = true;
        TxResult r = buy(op, "500");
        assertThat(r.outcome()).isEqualTo(Outcome.FAILED_REFUND_FAILED);
        assertThat(stores.only().status()).isEqualTo(LedgerStatus.REFUND_FAILED);
        assertThat(eco.bal(p)).isEqualByComparingTo("500");
        // admin retries once the provider is back
        eco.failDeposit = false;
        assertThat(tx.resolve(stores.only().id(), true).join()).startsWith("refunded");
        assertThat(eco.bal(p)).isEqualByComparingTo("1000");
        assertThat(stores.only().status()).isEqualTo(LedgerStatus.REFUNDED);
        assertThat(tx.resolve(stores.only().id(), true).join()).contains("nothing to resolve");
    }

    @Test
    void ledgerDownMeansNoWithdraw()
    {
        stores.failInsert = true;
        Op op = new Op();
        TxResult r = buy(op, "500");
        assertThat(r.outcome()).isEqualTo(Outcome.FAILED);
        assertThat(eco.withdrawCalls).isZero();
        assertThat(op.applied.get()).isZero();
    }

    @Test
    void zeroPriceSkipsEconomyEntirely()
    {
        eco.available = false;
        Op op = new Op();
        TxResult r = buy(op, "0");
        assertThat(r.outcome()).isEqualTo(Outcome.COMMITTED);
        assertThat(eco.withdrawCalls).isZero();
        assertThat(op.applied.get()).isEqualTo(1);
    }

    @Test
    void noEconomyDisablesPaidFeatures()
    {
        eco.available = false;
        Op op = new Op();
        TxResult r = buy(op, "500");
        assertThat(r.outcome()).isEqualTo(Outcome.NO_ECONOMY);
        assertThat(op.begun.get()).isZero();
        assertThat(tx.isBusy(p)).isFalse();
    }

    @Test
    void secondOperationWhileOneIsPendingIsBusy()
    {
        eco.deferWithdraw = true;
        Op first = new Op();
        CompletableFuture<TxResult> f1 = tx.purchase(p, LedgerType.EXPANSION, new BigDecimal("10"), 1L, Map.of(), first);
        assertThat(f1).isNotDone();
        Op second = new Op();
        TxResult r2 = tx.purchase(p, LedgerType.EXPANSION, new BigDecimal("10"), 1L, Map.of(), second).join();
        assertThat(r2.outcome()).isEqualTo(Outcome.BUSY);
        assertThat(second.begun.get()).isZero();
        eco.completePending();
        assertThat(f1.join().outcome()).isEqualTo(Outcome.COMMITTED);
        assertThat(eco.withdrawCalls).isEqualTo(1);
    }

    @Test
    void amountsAreRoundedHalfEvenToProviderDigits()
    {
        Op op = new Op();
        buy(op, "10.005");
        assertThat(stores.only().amount()).isEqualByComparingTo("10.00");
        assertThat(eco.bal(p)).isEqualByComparingTo("990.00");
    }

    // ------------------------------------------------------------ concurrency

    @Test
    void overlappingPurchasesOnlyOneSucceedsWithOneWithdrawal()
    {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        eco.give(a, "1000");
        eco.give(b, "1000");
        eco.deferWithdraw = true;
        ReservationBook book = new ReservationBook(() -> now);
        TerritoryValidator validator = new TerritoryValidator(cfg, book.combined(w -> List.of()));
        List<String> founded = new java.util.ArrayList<>();

        class FoundOp implements Operation
        {
            final UUID who; final Rect rect; final String name; ReservationBook.Reservation res;
            FoundOp(UUID who, Rect rect, String name) { this.who = who; this.rect = rect; this.name = name; }
            @Override public Optional<Failure> begin()
            {
                Actor actor = new Actor(who, cfg.limits(), false, false, false);
                Optional<Failure> f = validator.validateFounding(actor, "minecraft:overworld", "NORMAL", rect, name, 0, n -> false);
                if (f.isEmpty()) res = book.reserve(who, "minecraft:overworld", rect, name, null);
                return f;
            }
            @Override public void apply() { founded.add(name); }
            @Override public void end() { book.release(res); }
        }

        // A and B pick overlapping land 40 blocks apart (also inside the 200 block minimum distance)
        CompletableFuture<TxResult> fa = tx.purchase(a, LedgerType.FOUNDING, new BigDecimal("500"), null, Map.of(), new FoundOp(a, Rect.centered(1000, 1000, 21), "Alpha"));
        CompletableFuture<TxResult> fb = tx.purchase(b, LedgerType.FOUNDING, new BigDecimal("500"), null, Map.of(), new FoundOp(b, Rect.centered(1010, 1000, 21), "Beta"));
        assertThat(fb.isDone()).as("B is rejected immediately, A holds the reservation").isTrue();
        assertThat(fb.join().outcome()).isEqualTo(Outcome.REJECTED);
        eco.completePending();
        assertThat(fa.join().outcome()).isEqualTo(Outcome.COMMITTED);
        assertThat(eco.withdrawCalls).isEqualTo(1);
        assertThat(founded).containsExactly("Alpha");
        assertThat(eco.bal(b)).isEqualByComparingTo("1000");
        assertThat(book.size()).isZero();
    }

    @Test
    void reservationsExpireAfter60Seconds()
    {
        ReservationBook book = new ReservationBook(() -> now);
        book.reserve(p, "w", new Rect(0, 0, 5, 5), "x", null);
        assertThat(book.claimsIn("w")).hasSize(1);
        now += 59_999;
        assertThat(book.claimsIn("w")).hasSize(1);
        now += 2;
        assertThat(book.claimsIn("w")).isEmpty();
    }

    // ------------------------------------------------------------ payouts

    @Test
    void payoutAppliesThenPays()
    {
        Op op = new Op();
        TxResult r = tx.payout(p, LedgerType.SHRINK_REFUND, new BigDecimal("50"), 1L, Map.of(), op).join();
        assertThat(r.outcome()).isEqualTo(Outcome.COMMITTED);
        assertThat(eco.bal(p)).isEqualByComparingTo("1050");
        assertThat(stores.only().status()).isEqualTo(LedgerStatus.COMMITTED);
        assertThat(stores.only().note()).contains("paid");
    }

    @Test
    void payoutRespectsCapAndOverflowsTheRest()
    {
        cfgMap.put("economy.balance-cap.mode", "SOFT");
        cfgMap.put("economy.balance-cap.default-cap", 1000);
        build();
        eco.give(p, "980");
        TxResult r = tx.payout(p, LedgerType.SHRINK_REFUND, new BigDecimal("50"), 1L, Map.of(), new Op()).join();
        assertThat(r.outcome()).isEqualTo(Outcome.COMMITTED);
        assertThat(eco.bal(p)).isEqualByComparingTo("1000");
        assertThat(stores.overflow.get(p)).isEqualByComparingTo("30");
    }

    @Test
    void payoutProviderFailureGoesToOverflow()
    {
        eco.failDeposit = true;
        TxResult r = tx.payout(p, LedgerType.DISBAND_REFUND, new BigDecimal("50"), 1L, Map.of(), new Op()).join();
        assertThat(r.outcome()).isEqualTo(Outcome.COMMITTED);
        assertThat(stores.overflow.get(p)).isEqualByComparingTo("50");
        assertThat(eco.bal(p)).isEqualByComparingTo("1000");
    }

    @Test
    void payoutApplyFailureMovesNoMoney()
    {
        Op op = new Op();
        op.throwOnApply = true;
        TxResult r = tx.payout(p, LedgerType.SHRINK_REFUND, new BigDecimal("50"), 1L, Map.of(), op).join();
        assertThat(r.outcome()).isEqualTo(Outcome.FAILED);
        assertThat(eco.depositCalls).isZero();
        assertThat(stores.only().status()).isEqualTo(LedgerStatus.REFUNDED);
    }

    // ------------------------------------------------------------ ledger state machine + recovery

    @Test
    void ledgerStateMachine()
    {
        assertThat(LedgerStatus.PENDING.canTransitionTo(LedgerStatus.COMMITTED)).isTrue();
        assertThat(LedgerStatus.PENDING.canTransitionTo(LedgerStatus.REFUNDED)).isTrue();
        assertThat(LedgerStatus.PENDING.canTransitionTo(LedgerStatus.REFUND_FAILED)).isTrue();
        assertThat(LedgerStatus.PENDING.canTransitionTo(LedgerStatus.RESOLVED)).isFalse();
        assertThat(LedgerStatus.REFUND_FAILED.canTransitionTo(LedgerStatus.REFUNDED)).isTrue();
        assertThat(LedgerStatus.REFUND_FAILED.canTransitionTo(LedgerStatus.RESOLVED)).isTrue();
        assertThat(LedgerStatus.REFUND_FAILED.canTransitionTo(LedgerStatus.COMMITTED)).isFalse();
        for (LedgerStatus s : new LedgerStatus[]{LedgerStatus.COMMITTED, LedgerStatus.REFUNDED, LedgerStatus.RESOLVED})
        {
            assertThat(s.isTerminal()).isTrue();
            for (LedgerStatus t : LedgerStatus.values()) assertThat(s.canTransitionTo(t)).isFalse();
        }
    }

    private LedgerEntry add(LedgerType type, String note, long createdAt)
    {
        LedgerEntry e = Fakes.pending(p, type, "100", note, createdAt, 1L);
        stores.ledger.put(e.id(), e);
        return e;
    }

    @Test
    void recoveryResolvesPendingPurchases()
    {
        LedgerEntry changed = add(LedgerType.FOUNDING, "WITHDRAWN", now - 6 * 60_000);
        LedgerEntry withdrawnNoChange = add(LedgerType.EXPANSION, "WITHDRAWN", now - 6 * 60_000);
        LedgerEntry neverWithdrawn = add(LedgerType.EXCLAVE, "", now - 6 * 60_000);
        LedgerEntry young = add(LedgerType.FOUNDING, "WITHDRAWN", now - 60_000);
        eco.give(p, "0");
        List<String> report = tx.recover(e -> e.id().equals(changed.id())).join();
        assertThat(report).hasSize(3);
        assertThat(stores.get(changed.id()).status()).isEqualTo(LedgerStatus.COMMITTED);
        assertThat(stores.get(withdrawnNoChange.id()).status()).isEqualTo(LedgerStatus.REFUNDED);
        assertThat(eco.bal(p)).as("only the withdrawn-without-change row is refunded").isEqualByComparingTo("100");
        assertThat(stores.get(neverWithdrawn.id()).status()).isEqualTo(LedgerStatus.REFUNDED);
        assertThat(stores.get(young.id()).status()).as("younger than 5 minutes is left alone").isEqualTo(LedgerStatus.PENDING);
    }

    @Test
    void recoveryRefundFailureIsFlagged()
    {
        LedgerEntry e = add(LedgerType.FOUNDING, "WITHDRAWN", now - 10 * 60_000);
        eco.failDeposit = true;
        tx.recover(x -> false).join();
        assertThat(stores.get(e.id()).status()).isEqualTo(LedgerStatus.REFUND_FAILED);
    }

    @Test
    void recoveryNeverPaysAPayoutTwice()
    {
        LedgerEntry paid = add(LedgerType.SHRINK_REFUND, "PAID", now - 10 * 60_000);
        LedgerEntry unconfirmed = add(LedgerType.SHRINK_REFUND, "", now - 10 * 60_000);
        LedgerEntry notApplied = add(LedgerType.DISBAND_REFUND, "", now - 10 * 60_000);
        tx.recover(e -> e.id().equals(unconfirmed.id())).join();
        assertThat(stores.get(paid.id()).status()).isEqualTo(LedgerStatus.COMMITTED);
        assertThat(stores.get(unconfirmed.id()).status()).isEqualTo(LedgerStatus.REFUND_FAILED);
        assertThat(stores.get(notApplied.id()).status()).isEqualTo(LedgerStatus.REFUNDED);
        assertThat(eco.depositCalls).isZero();
    }

    // ------------------------------------------------------------ balance cap modes

    private void mode(String mode, int cap, boolean clamp)
    {
        cfgMap.put("economy.balance-cap.mode", mode);
        cfgMap.put("economy.balance-cap.default-cap", cap);
        cfgMap.put("economy.balance-cap.clamp-on-join", clamp);
        build();
    }

    @Test
    void capModeOffIsUnlimited()
    {
        mode("OFF", 1000, true);
        eco.give(p, "999");
        var out = caps.deposit(p, new BigDecimal("5000")).join();
        assertThat(out.success()).isTrue();
        assertThat(out.overflow().signum()).isZero();
        assertThat(eco.bal(p)).isEqualByComparingTo("5999");
        assertThat(caps.capOf(p).join()).isNull();
        assertThat(caps.clampOnJoin(p, "x").join().signum()).isZero();
    }

    @Test
    void capModeSoftClampsDepositsAndOverflows()
    {
        mode("SOFT", 1000, false);
        eco.give(p, "900");
        var out = caps.deposit(p, new BigDecimal("250")).join();
        assertThat(out.paid()).isEqualByComparingTo("100");
        assertThat(out.overflow()).isEqualByComparingTo("150");
        assertThat(eco.bal(p)).isEqualByComparingTo("1000");
        assertThat(stores.overflow.get(p)).isEqualByComparingTo("150");
        // full: everything overflows, provider untouched
        int before = eco.depositCalls;
        var full = caps.deposit(p, new BigDecimal("10")).join();
        assertThat(full.overflow()).isEqualByComparingTo("10");
        assertThat(eco.depositCalls).isEqualTo(before);
        // spend, then claim: only what fits is paid
        eco.give(p, "950");
        assertThat(caps.claimOverflow(p).join()).isEqualByComparingTo("50");
        assertThat(stores.overflow.get(p)).isEqualByComparingTo("110");
        assertThat(eco.bal(p)).isEqualByComparingTo("1000");
        // nothing fits -> nothing happens
        assertThat(caps.claimOverflow(p).join().signum()).isZero();
    }

    @Test
    void overflowClaimIsRestoredWhenDepositFails()
    {
        mode("SOFT", 1000, false);
        stores.overflow.put(p, new BigDecimal("40"));
        eco.give(p, "0");
        eco.failDeposit = true;
        assertThat(caps.claimOverflow(p).join().signum()).isZero();
        assertThat(stores.overflow.get(p)).isEqualByComparingTo("40");
    }

    @Test
    void capBypassPermission()
    {
        mode("SOFT", 1000, false);
        caps = new BalanceCapService(() -> cfg, stores, eco, id -> true, log);
        eco.give(p, "999");
        assertThat(caps.deposit(p, new BigDecimal("500")).join().overflow().signum()).isZero();
        assertThat(eco.bal(p)).isEqualByComparingTo("1499");
        assertThat(caps.capOf(p).join()).isNull();
    }

    @Test
    void clampOnJoinOnlyWhenSoftAndEnabled()
    {
        mode("SOFT", 1000, false);
        eco.give(p, "1500");
        assertThat(caps.clampOnJoin(p, "Steve").join().signum()).isZero();
        assertThat(eco.bal(p)).isEqualByComparingTo("1500");
        mode("SOFT", 1000, true);
        assertThat(caps.clampOnJoin(p, "Steve").join()).isEqualByComparingTo("500");
        assertThat(eco.bal(p)).isEqualByComparingTo("1000");
        assertThat(stores.overflow.get(p)).isEqualByComparingTo("500");
        mode("BUILTIN", 1000, true);
        eco.give(p, "1500");
        assertThat(caps.clampOnJoin(p, "Steve").join().signum()).as("BUILTIN never clamps on join").isZero();
    }

    @Test
    void tiersAreBoughtInOrderAndUpgradeUsesStoredCap()
    {
        mode("SOFT", 100_000, false);
        assertThat(caps.nextTier(p).join()).hasValueSatisfying(t -> assertThat(t.cap()).isEqualByComparingTo("250000"));
        // upgrade price is withdrawn before the cap is saved
        Op op = new Op()
        {
            @Override public void apply()
            {
                assertThat(eco.bal(p)).as("price already withdrawn").isEqualByComparingTo("1000");
                caps.setCap(p, new BigDecimal("250000")).join();
            }
        };
        eco.give(p, "11000");
        TxResult r = tx.purchase(p, LedgerType.CAP_UPGRADE, new BigDecimal("10000"), null, Map.of(), op).join();
        assertThat(r.outcome()).isEqualTo(Outcome.COMMITTED);
        assertThat(caps.capOf(p).join()).isEqualByComparingTo("250000");
        assertThat(caps.nextTier(p).join()).hasValueSatisfying(t -> assertThat(t.cap()).isEqualByComparingTo("500000"));
        stores.caps.put(p, new BigDecimal("1000000"));
        assertThat(caps.nextTier(p).join()).isEmpty();
    }
}
