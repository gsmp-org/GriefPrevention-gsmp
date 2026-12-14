package dev.gsmp.countries.storage;

import dev.gsmp.countries.economy.LedgerEntry;
import dev.gsmp.countries.economy.LedgerStatus;
import dev.gsmp.countries.economy.LedgerType;
import dev.gsmp.countries.economy.Stores;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.model.ClaimKind;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryClaim;
import dev.gsmp.countries.model.CountrySnapshot;
import dev.gsmp.countries.model.Role;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * All JDBC lives here (and in {@link Database}). Every public method hops to the storage executor, so none of it
 * runs on the primary thread. Amounts are stored as plain-string BigDecimal for exactness on both backends.
 * Uses {@code REPLACE INTO} (valid on SQLite and MySQL/MariaDB) and no foreign keys.
 */
public final class SqlStorage implements Stores.LedgerStore, Stores.CapStore
{
    private final Database db;
    private final StripedExecutor exec;

    public SqlStorage(@NotNull Database db, @NotNull StripedExecutor exec)
    {
        this.db = db;
        this.exec = exec;
    }

    // ---------------------------------------------------------------- countries

    public @NotNull CompletableFuture<List<Country>> loadCountries()
    {
        return exec.submit("load", () -> db.call(c ->
        {
            Map<Long, Country> byId = new HashMap<>();
            Map<Long, Long> mainIds = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT id, name, owner_uuid, world_key, created_at, main_claim_id FROM countries");
                 ResultSet rs = ps.executeQuery())
            {
                while (rs.next())
                {
                    Country country = new Country(rs.getLong(1), rs.getString(2), UUID.fromString(rs.getString(3)), rs.getString(4), rs.getLong(5));
                    byId.put(country.id(), country);
                    long main = rs.getLong(6);
                    if (!rs.wasNull()) mainIds.put(country.id(), main);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT country_id, player_uuid, member_role FROM country_members");
                 ResultSet rs = ps.executeQuery())
            {
                while (rs.next())
                {
                    Country country = byId.get(rs.getLong(1));
                    if (country == null) continue;
                    Role role = Role.parse(rs.getString(3)).orElse(Role.GUEST);
                    country.members().put(UUID.fromString(rs.getString(2)), role);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT country_id, flag, flag_value FROM country_flags");
                 ResultSet rs = ps.executeQuery())
            {
                while (rs.next())
                {
                    Country country = byId.get(rs.getLong(1));
                    if (country != null) country.flags().put(rs.getString(2), rs.getString(3));
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT claim_id, country_id, claim_kind, world_key, min_x, min_z, max_x, max_z, over_limit FROM claims ORDER BY claim_id");
                 ResultSet rs = ps.executeQuery())
            {
                while (rs.next())
                {
                    Country country = byId.get(rs.getLong(2));
                    if (country == null) continue;
                    country.claims().add(new CountryClaim(rs.getLong(1), country.id(), ClaimKind.valueOf(rs.getString(3)),
                            rs.getString(4), new Rect(rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8)), rs.getInt(9) != 0));
                }
            }
            return new ArrayList<>(byId.values());
        }));
    }

    /** Writes one country (and its members, flags, claims) in one transaction. Call from a write-behind writer. */
    public void writeCountry(@NotNull CountrySnapshot s)
    {
        db.transaction(c ->
        {
            deleteChildren(c, s.id());
            if (s.deleted())
            {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM countries WHERE id = ?"))
                {
                    ps.setLong(1, s.id());
                    ps.executeUpdate();
                }
                return null;
            }
            try (PreparedStatement ps = c.prepareStatement("REPLACE INTO countries (id, name, name_lower, owner_uuid, world_key, created_at, main_claim_id) VALUES (?,?,?,?,?,?,?)"))
            {
                ps.setLong(1, s.id());
                ps.setString(2, s.name());
                ps.setString(3, s.name().toLowerCase(Locale.ROOT));
                ps.setString(4, s.owner().toString());
                ps.setString(5, s.worldKey());
                ps.setLong(6, s.createdAtMillis());
                if (s.mainClaimId() == null) ps.setNull(7, java.sql.Types.BIGINT);
                else ps.setLong(7, s.mainClaimId());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO country_members (country_id, player_uuid, member_role) VALUES (?,?,?)"))
            {
                for (Map.Entry<UUID, Role> e : s.members().entrySet())
                {
                    ps.setLong(1, s.id());
                    ps.setString(2, e.getKey().toString());
                    ps.setString(3, e.getValue().name());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO country_flags (country_id, flag, flag_value) VALUES (?,?,?)"))
            {
                for (Map.Entry<String, String> e : s.flags().entrySet())
                {
                    ps.setLong(1, s.id());
                    ps.setString(2, e.getKey());
                    ps.setString(3, e.getValue());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO claims (claim_id, country_id, claim_kind, world_key, min_x, min_z, max_x, max_z, over_limit, owner_uuid) VALUES (?,?,?,?,?,?,?,?,?,?)"))
            {
                for (CountryClaim cl : s.claims())
                {
                    ps.setLong(1, cl.claimId());
                    ps.setLong(2, s.id());
                    ps.setString(3, cl.kind().name());
                    ps.setString(4, cl.worldKey());
                    ps.setInt(5, cl.rect().minX());
                    ps.setInt(6, cl.rect().minZ());
                    ps.setInt(7, cl.rect().maxX());
                    ps.setInt(8, cl.rect().maxZ());
                    ps.setInt(9, cl.overLimit() ? 1 : 0);
                    ps.setString(10, s.owner().toString());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
    }

    private static void deleteChildren(Connection c, long countryId) throws SQLException
    {
        for (String table : new String[]{"country_members", "country_flags", "claims"})
        {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + table + " WHERE country_id = ?"))
            {
                ps.setLong(1, countryId);
                ps.executeUpdate();
            }
        }
    }

    // ---------------------------------------------------------------- meta

    public @NotNull CompletableFuture<Optional<String>> getMeta(@NotNull String key)
    {
        return exec.submit("meta", () -> db.call(c ->
        {
            try (PreparedStatement ps = c.prepareStatement("SELECT meta_value FROM meta WHERE meta_key = ?"))
            {
                ps.setString(1, key);
                try (ResultSet rs = ps.executeQuery())
                {
                    return rs.next() ? Optional.of(rs.getString(1)) : Optional.<String>empty();
                }
            }
        }));
    }

    public @NotNull CompletableFuture<Void> setMeta(@NotNull String key, @NotNull String value)
    {
        return exec.submit("meta", () -> db.call(c ->
        {
            try (PreparedStatement ps = c.prepareStatement("REPLACE INTO meta (meta_key, meta_value) VALUES (?, ?)"))
            {
                ps.setString(1, key);
                ps.setString(2, value);
                ps.executeUpdate();
            }
            return (Void) null;
        }));
    }

    // ---------------------------------------------------------------- ledger

    @Override
    public @NotNull CompletableFuture<Void> insert(@NotNull LedgerEntry e)
    {
        return exec.submit(e.id(), () -> db.call(c ->
        {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO ledger (id, player_uuid, entry_type, amount, entry_status, payload, country_id, created_at, updated_at, note) VALUES (?,?,?,?,?,?,?,?,?,?)"))
            {
                ps.setString(1, e.id());
                ps.setString(2, e.player().toString());
                ps.setString(3, e.type().name());
                ps.setString(4, e.amount().toPlainString());
                ps.setString(5, e.status().name());
                ps.setString(6, e.payload());
                if (e.countryId() == null) ps.setNull(7, java.sql.Types.BIGINT);
                else ps.setLong(7, e.countryId());
                ps.setLong(8, e.createdAt());
                ps.setLong(9, e.updatedAt());
                ps.setString(10, e.note());
                ps.executeUpdate();
            }
            return (Void) null;
        }));
    }

    @Override
    public @NotNull CompletableFuture<Void> updateStatus(@NotNull String id, @NotNull LedgerStatus status, @NotNull String note)
    {
        return exec.submit(id, () -> db.transaction(c ->
        {
            LedgerStatus current;
            try (PreparedStatement ps = c.prepareStatement("SELECT entry_status FROM ledger WHERE id = ?"))
            {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery())
                {
                    if (!rs.next()) throw new IllegalStateException("no ledger entry " + id);
                    current = LedgerStatus.valueOf(rs.getString(1));
                }
            }
            if (!current.canTransitionTo(status))
            {
                throw new IllegalStateException("illegal ledger transition " + current + " -> " + status + " for " + id);
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE ledger SET entry_status = ?, note = ?, updated_at = ? WHERE id = ?"))
            {
                ps.setString(1, status.name());
                ps.setString(2, note);
                ps.setLong(3, System.currentTimeMillis());
                ps.setString(4, id);
                ps.executeUpdate();
            }
            return (Void) null;
        }));
    }

    @Override
    public @NotNull CompletableFuture<Void> setNote(@NotNull String id, @NotNull String note)
    {
        return exec.submit(id, () -> db.call(c ->
        {
            try (PreparedStatement ps = c.prepareStatement("UPDATE ledger SET note = ?, updated_at = ? WHERE id = ?"))
            {
                ps.setString(1, note);
                ps.setLong(2, System.currentTimeMillis());
                ps.setString(3, id);
                ps.executeUpdate();
            }
            return (Void) null;
        }));
    }

    private static final String LEDGER_COLS = "id, player_uuid, entry_type, amount, entry_status, payload, country_id, created_at, updated_at, note";

    private static LedgerEntry readLedger(ResultSet rs) throws SQLException
    {
        long cid = rs.getLong(7);
        Long countryId = rs.wasNull() ? null : cid;
        return new LedgerEntry(rs.getString(1), UUID.fromString(rs.getString(2)), LedgerType.valueOf(rs.getString(3)),
                new BigDecimal(rs.getString(4)), LedgerStatus.valueOf(rs.getString(5)), rs.getString(6), countryId,
                rs.getLong(8), rs.getLong(9), rs.getString(10));
    }

    @Override
    public @NotNull CompletableFuture<Optional<LedgerEntry>> find(@NotNull String id)
    {
        return exec.submit(id, () -> db.call(c ->
        {
            try (PreparedStatement ps = c.prepareStatement("SELECT " + LEDGER_COLS + " FROM ledger WHERE id = ?"))
            {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery())
                {
                    return rs.next() ? Optional.of(readLedger(rs)) : Optional.<LedgerEntry>empty();
                }
            }
        }));
    }

    @Override
    public @NotNull CompletableFuture<List<LedgerEntry>> pendingOlderThan(long createdBeforeMillis)
    {
        return exec.submit("ledger-read", () -> db.call(c ->
        {
            try (PreparedStatement ps = c.prepareStatement("SELECT " + LEDGER_COLS + " FROM ledger WHERE entry_status = 'PENDING' AND created_at < ? ORDER BY created_at"))
            {
                ps.setLong(1, createdBeforeMillis);
                return readAll(ps);
            }
        }));
    }

    @Override
    public @NotNull CompletableFuture<List<LedgerEntry>> recent(UUID player, int limit)
    {
        return exec.submit("ledger-read", () -> db.call(c ->
        {
            String sql = "SELECT " + LEDGER_COLS + " FROM ledger " + (player != null ? "WHERE player_uuid = ? " : "") + "ORDER BY created_at DESC LIMIT ?";
            try (PreparedStatement ps = c.prepareStatement(sql))
            {
                int i = 1;
                if (player != null) ps.setString(i++, player.toString());
                ps.setInt(i, limit);
                return readAll(ps);
            }
        }));
    }

    private static List<LedgerEntry> readAll(PreparedStatement ps) throws SQLException
    {
        List<LedgerEntry> out = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery())
        {
            while (rs.next()) out.add(readLedger(rs));
        }
        return out;
    }

    @Override
    public @NotNull CompletableFuture<BigDecimal> netSpent(long countryId)
    {
        return exec.submit("ledger-read", () -> db.call(c ->
        {
            BigDecimal sum = BigDecimal.ZERO;
            try (PreparedStatement ps = c.prepareStatement("SELECT entry_type, amount FROM ledger WHERE country_id = ? AND entry_status = 'COMMITTED'"))
            {
                ps.setLong(1, countryId);
                try (ResultSet rs = ps.executeQuery())
                {
                    while (rs.next())
                    {
                        BigDecimal amount = new BigDecimal(rs.getString(2));
                        sum = LedgerType.valueOf(rs.getString(1)).isPurchase() ? sum.add(amount) : sum.subtract(amount);
                    }
                }
            }
            return sum.max(BigDecimal.ZERO);
        }));
    }

    // ---------------------------------------------------------------- balance caps + overflow

    @Override
    public @NotNull CompletableFuture<Optional<BigDecimal>> getCap(@NotNull UUID player)
    {
        return exec.submit(player.toString(), () -> db.call(c -> readAmount(c, "SELECT cap_amount FROM balance_caps WHERE player_uuid = ?", player)));
    }

    @Override
    public @NotNull CompletableFuture<Void> setCap(@NotNull UUID player, @NotNull BigDecimal cap)
    {
        return exec.submit(player.toString(), () -> db.call(c -> writeAmount(c, "REPLACE INTO balance_caps (player_uuid, cap_amount) VALUES (?, ?)", player, cap)));
    }

    @Override
    public @NotNull CompletableFuture<BigDecimal> getOverflow(@NotNull UUID player)
    {
        return exec.submit(player.toString(), () -> db.call(c -> readAmount(c, "SELECT amount FROM overflow WHERE player_uuid = ?", player).orElse(BigDecimal.ZERO)));
    }

    @Override
    public @NotNull CompletableFuture<Void> addOverflow(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        return exec.submit(player.toString(), () -> db.transaction(c ->
        {
            BigDecimal now = readAmount(c, "SELECT amount FROM overflow WHERE player_uuid = ?", player).orElse(BigDecimal.ZERO);
            return writeAmount(c, "REPLACE INTO overflow (player_uuid, amount) VALUES (?, ?)", player, now.add(amount));
        }));
    }

    @Override
    public @NotNull CompletableFuture<Void> setOverflow(@NotNull UUID player, @NotNull BigDecimal remaining)
    {
        return exec.submit(player.toString(), () -> db.call(c -> writeAmount(c, "REPLACE INTO overflow (player_uuid, amount) VALUES (?, ?)", player, remaining)));
    }

    /** Synchronous cap write for write-behind writers (already on a storage thread). */
    public void writeCap(@NotNull UUID player, @NotNull BigDecimal cap)
    {
        db.call(c -> writeAmount(c, "REPLACE INTO balance_caps (player_uuid, cap_amount) VALUES (?, ?)", player, cap));
    }

    public @NotNull CompletableFuture<Map<UUID, BigDecimal>> loadCaps()
    {
        return exec.submit("caps-read", () -> db.call(c ->
        {
            Map<UUID, BigDecimal> out = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT player_uuid, cap_amount FROM balance_caps"); ResultSet rs = ps.executeQuery())
            {
                while (rs.next()) out.put(UUID.fromString(rs.getString(1)), new BigDecimal(rs.getString(2)));
            }
            return out;
        }));
    }

    // ---------------------------------------------------------------- BUILTIN balances

    public @NotNull CompletableFuture<Map<UUID, BigDecimal>> loadBalances()
    {
        return exec.submit("balances-read", () -> db.call(c ->
        {
            Map<UUID, BigDecimal> out = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT player_uuid, amount FROM balances"); ResultSet rs = ps.executeQuery())
            {
                while (rs.next()) out.put(UUID.fromString(rs.getString(1)), new BigDecimal(rs.getString(2)));
            }
            return out;
        }));
    }

    /** Write-behind writer body for one BUILTIN balance. */
    public void writeBalance(@NotNull UUID player, @NotNull BigDecimal amount)
    {
        db.call(c -> writeAmount(c, "REPLACE INTO balances (player_uuid, amount) VALUES (?, ?)", player, amount));
    }

    private static Optional<BigDecimal> readAmount(Connection c, String sql, UUID player) throws SQLException
    {
        try (PreparedStatement ps = c.prepareStatement(sql))
        {
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery())
            {
                return rs.next() ? Optional.of(new BigDecimal(rs.getString(1))) : Optional.empty();
            }
        }
    }

    private static Void writeAmount(Connection c, String sql, UUID player, BigDecimal amount) throws SQLException
    {
        try (PreparedStatement ps = c.prepareStatement(sql))
        {
            ps.setString(1, player.toString());
            ps.setString(2, amount.toPlainString());
            ps.executeUpdate();
        }
        return null;
    }
}
