package dev.gsmp.countries;

import dev.gsmp.countries.economy.LedgerEntry;
import dev.gsmp.countries.economy.LedgerStatus;
import dev.gsmp.countries.economy.LedgerType;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.model.ClaimKind;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryClaim;
import dev.gsmp.countries.model.Role;
import dev.gsmp.countries.storage.Database;
import dev.gsmp.countries.storage.SqlStorage;
import dev.gsmp.countries.storage.StripedExecutor;
import dev.gsmp.countries.storage.ThreadGuard;
import dev.gsmp.countries.storage.WriteBehind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StorageTest
{
    @TempDir Path dir;
    Database db;
    StripedExecutor exec;
    SqlStorage storage;
    final Logger log = Logger.getLogger("test");

    @BeforeEach
    void setUp()
    {
        // the JUnit thread is called "main": treat it as the primary thread to exercise the guard
        ThreadGuard guard = new ThreadGuard(true, () -> Thread.currentThread().getName().equals("main"));
        db = Database.sqliteFile(dir.resolve("t.db"), guard);
        exec = new StripedExecutor(1);
        storage = new SqlStorage(db, exec);
        assertThat(exec.submit("m", () -> db.migrate(log)).join()).isEqualTo(1);
    }

    @AfterEach
    void tearDown()
    {
        exec.shutdownAndAwait(5, java.util.concurrent.TimeUnit.SECONDS);
        db.close();
    }

    @Test
    void migrationsAreIdempotentAndGuardRejectsPrimaryThread()
    {
        assertThat(exec.submit("m", () -> db.migrate(log)).join()).isEqualTo(1);
        assertThatThrownBy(() -> db.call(c -> null)).isInstanceOf(IllegalStateException.class).hasMessageContaining("primary thread");
    }

    private Country sample()
    {
        UUID owner = UUID.randomUUID();
        Country c = new Country(7, "Atlantis", owner, "minecraft:overworld", 1234L);
        c.members().put(UUID.randomUUID(), Role.CITIZEN);
        c.flags().put("pvp", "true");
        c.claims().add(new CountryClaim(11, 7, ClaimKind.MAIN, "minecraft:overworld", new Rect(0, 0, 20, 20), false));
        c.claims().add(new CountryClaim(12, 7, ClaimKind.EXCLAVE, "minecraft:overworld", new Rect(500, 500, 510, 510), true));
        return c;
    }

    @Test
    void countryRoundTripAndDelete() throws Exception
    {
        Country c = sample();
        exec.submit("c", () -> { storage.writeCountry(c.snapshot(false)); return null; }).get();
        List<Country> loaded = storage.loadCountries().get();
        assertThat(loaded).hasSize(1);
        Country l = loaded.get(0);
        assertThat(l.name()).isEqualTo("Atlantis");
        assertThat(l.owner()).isEqualTo(c.owner());
        assertThat(l.members()).isEqualTo(c.members());
        assertThat(l.flags()).containsEntry("pvp", "true");
        assertThat(l.claims()).containsExactlyInAnyOrderElementsOf(c.claims());
        assertThat(l.main()).isPresent();
        assertThat(l.totalArea()).isEqualTo(21 * 21 + 11 * 11);

        exec.submit("c", () -> { storage.writeCountry(c.snapshot(true)); return null; }).get();
        assertThat(storage.loadCountries().get()).isEmpty();
    }

    @Test
    void ledgerTransitionsAndRecoveryQuery() throws Exception
    {
        UUID p = UUID.randomUUID();
        LedgerEntry e = new LedgerEntry("id-1", p, LedgerType.FOUNDING, new BigDecimal("500.25"), LedgerStatus.PENDING, "{}", 7L, 1000, 1000, "");
        storage.insert(e).get();
        assertThat(storage.pendingOlderThan(2000).get()).hasSize(1);
        assertThat(storage.pendingOlderThan(500).get()).isEmpty();
        storage.updateStatus("id-1", LedgerStatus.COMMITTED, "ok").get();
        assertThat(storage.find("id-1").get().orElseThrow().status()).isEqualTo(LedgerStatus.COMMITTED);
        assertThatThrownBy(() -> storage.updateStatus("id-1", LedgerStatus.REFUNDED, "x").get())
                .isInstanceOf(ExecutionException.class).hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(storage.netSpent(7).get()).isEqualByComparingTo("500.25");
        LedgerEntry refund = new LedgerEntry("id-2", p, LedgerType.SHRINK_REFUND, new BigDecimal("100"), LedgerStatus.COMMITTED, "{}", 7L, 1001, 1001, "");
        storage.insert(refund).get();
        assertThat(storage.netSpent(7).get()).isEqualByComparingTo("400.25");
        assertThat(storage.recent(p, 10).get()).extracting(LedgerEntry::id).containsExactly("id-2", "id-1");
        assertThat(storage.recent(null, 1).get()).hasSize(1);
    }

    @Test
    void capsOverflowAndBalances() throws Exception
    {
        UUID p = UUID.randomUUID();
        assertThat(storage.getCap(p).get()).isEmpty();
        storage.setCap(p, new BigDecimal("250000")).get();
        assertThat(storage.getCap(p).get()).contains(new BigDecimal("250000"));
        storage.addOverflow(p, new BigDecimal("10.5")).get();
        storage.addOverflow(p, new BigDecimal("0.25")).get();
        assertThat(storage.getOverflow(p).get()).isEqualByComparingTo("10.75");
        storage.setOverflow(p, BigDecimal.ZERO).get();
        assertThat(storage.getOverflow(p).get()).isEqualByComparingTo("0");
        exec.submit("b", () -> { storage.writeBalance(p, new BigDecimal("12.34")); return null; }).get();
        assertThat(storage.loadBalances().get()).containsEntry(p, new BigDecimal("12.34"));
        storage.setMeta("k", "v").get();
        assertThat(storage.getMeta("k").get()).contains("v");
    }

    @Test
    void writeBehindCoalescesAndKeepsPerKeyOrder() throws Exception
    {
        WriteBehind wb = new WriteBehind(exec, log);
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        wb.mark("country:1", () -> order.add("1-a"));
        wb.mark("country:2", () -> order.add("2-a"));
        wb.mark("country:1", () -> order.add("1-b")); // replaces 1-a before flush
        assertThat(wb.pendingCount()).isEqualTo(2);
        wb.flush().get();
        assertThat(order).containsExactly("2-a", "1-b");
        wb.mark("country:1", () -> order.add("1-c"));
        wb.flush().get();
        assertThat(order).containsExactly("2-a", "1-b", "1-c");
        assertThat(wb.closeAndFlush(5)).isTrue();
        assertThatThrownBy(() -> wb.mark("x", () -> {})).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shutdownFlushWritesPendingCountry() throws Exception
    {
        WriteBehind wb = new WriteBehind(exec, log);
        Country c = sample();
        Map<String, Runnable> unused = Map.of();
        wb.mark("country:" + c.id(), () -> storage.writeCountry(c.snapshot(false)));
        assertThat(wb.closeAndFlush(5)).isTrue();
        // executor is shut down; read through a fresh one
        StripedExecutor second = new StripedExecutor(1);
        List<Country> loaded = new SqlStorage(db, second).loadCountries().get();
        second.shutdownAndAwait(5, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(loaded).hasSize(1);
    }
}
