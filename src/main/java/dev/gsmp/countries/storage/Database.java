package dev.gsmp.countries.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.gsmp.countries.config.CountriesConfig;
import org.jetbrains.annotations.NotNull;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** HikariCP pool plus versioned SQL migrations. Methods that touch JDBC are checked by the thread guard. */
public final class Database implements AutoCloseable
{
    public interface SqlFunction<T>
    {
        T apply(Connection connection) throws SQLException;
    }

    private final HikariDataSource dataSource;
    private final ThreadGuard guard;
    private final boolean sqlite;

    public Database(@NotNull CountriesConfig.Storage cfg, @NotNull Path dataFolder, @NotNull ThreadGuard guard)
    {
        this.guard = guard;
        this.sqlite = cfg.type() == CountriesConfig.StorageType.SQLITE;
        HikariConfig hc = new HikariConfig();
        hc.setPoolName("Countries-Hikari");
        hc.setConnectionTimeout(cfg.connectionTimeoutMs());
        if (sqlite)
        {
            hc.setJdbcUrl("jdbc:sqlite:" + dataFolder.resolve(cfg.sqliteFile()).toAbsolutePath());
            hc.setDriverClassName("org.sqlite.JDBC");
            // single writer: one connection
            hc.setMaximumPoolSize(1);
            hc.setMinimumIdle(1);
            hc.addDataSourceProperty("journal_mode", "WAL");
            hc.addDataSourceProperty("busy_timeout", "5000");
            hc.addDataSourceProperty("synchronous", "NORMAL");
        }
        else
        {
            CountriesConfig.MySql m = cfg.mysql();
            String params = m.params().isBlank() ? "" : "?" + m.params();
            hc.setJdbcUrl("jdbc:mariadb://" + m.host() + ":" + m.port() + "/" + m.database() + params);
            hc.setDriverClassName("org.mariadb.jdbc.Driver");
            hc.setUsername(m.username());
            hc.setPassword(m.password());
            hc.setMaximumPoolSize(cfg.maxPoolSize());
            hc.setMinimumIdle(cfg.minIdle());
        }
        this.dataSource = new HikariDataSource(hc);
    }

    /** Test helper: wraps an in-process SQLite file. */
    public static Database sqliteFile(Path file, ThreadGuard guard)
    {
        CountriesConfig cfg = CountriesConfig.load(new java.util.HashMap<>());
        CountriesConfig.Storage s = new CountriesConfig.Storage(CountriesConfig.StorageType.SQLITE, file.getFileName().toString(),
                cfg.storage().mysql(), 1, 1, 10_000, 15);
        return new Database(s, file.toAbsolutePath().getParent(), guard);
    }

    public boolean isSqlite()
    {
        return sqlite;
    }

    public int stripeCount(@NotNull CountriesConfig.Storage cfg)
    {
        return sqlite ? 1 : Math.max(1, cfg.maxPoolSize());
    }

    public <T> T call(@NotNull SqlFunction<T> fn)
    {
        guard.check();
        try (Connection c = dataSource.getConnection())
        {
            return fn.apply(c);
        }
        catch (SQLException e)
        {
            throw new StorageException(e);
        }
    }

    /** Runs the function in one transaction. */
    public <T> T transaction(@NotNull SqlFunction<T> fn)
    {
        guard.check();
        try (Connection c = dataSource.getConnection())
        {
            boolean old = c.getAutoCommit();
            c.setAutoCommit(false);
            try
            {
                T result = fn.apply(c);
                c.commit();
                return result;
            }
            catch (SQLException | RuntimeException e)
            {
                try { c.rollback(); } catch (SQLException ignored) { /* original error wins */ }
                throw e;
            }
            finally
            {
                c.setAutoCommit(old);
            }
        }
        catch (SQLException e)
        {
            throw new StorageException(e);
        }
    }

    /** Applies every {@code db/migrations/V<n>__*.sql} newer than the stored version. Returns the new version. */
    public int migrate(@NotNull Logger log)
    {
        guard.check();
        call(c ->
        {
            try (Statement st = c.createStatement())
            {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL PRIMARY KEY, applied_at BIGINT NOT NULL)");
            }
            return null;
        });
        int current = call(c ->
        {
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT MAX(version) FROM schema_version"))
            {
                return rs.next() ? rs.getInt(1) : 0;
            }
        });
        int version = current;
        for (int v = current + 1; v < 1000; v++)
        {
            List<String> statements = readMigration(v);
            if (statements == null) break;
            final int target = v;
            call(c ->
            {
                for (String sql : statements)
                {
                    try (Statement st = c.createStatement())
                    {
                        st.executeUpdate(sql);
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO schema_version (version, applied_at) VALUES (?, ?)"))
                {
                    ps.setInt(1, target);
                    ps.setLong(2, System.currentTimeMillis());
                    ps.executeUpdate();
                }
                return null;
            });
            log.info("Applied database migration V" + v);
            version = v;
        }
        return version;
    }

    private static List<String> readMigration(int version)
    {
        String prefix = "db/migrations/V" + version + "__";
        // names are discovered through an index so it also works from inside the jar
        try (InputStream idx = Database.class.getClassLoader().getResourceAsStream("db/migrations/index.txt"))
        {
            if (idx == null) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(idx, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null)
            {
                line = line.trim();
                if (!line.startsWith("V" + version + "__")) continue;
                try (InputStream in = Database.class.getClassLoader().getResourceAsStream("db/migrations/" + line))
                {
                    if (in == null) return null;
                    return splitStatements(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        catch (IOException e)
        {
            throw new StorageException(e);
        }
        return null;
    }

    static List<String> splitStatements(String script)
    {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String line : script.split("\\R"))
        {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("--")) continue;
            cur.append(line).append('\n');
            if (t.endsWith(";"))
            {
                String s = cur.toString().trim();
                out.add(s.substring(0, s.length() - 1));
                cur.setLength(0);
            }
        }
        if (!cur.toString().isBlank()) out.add(cur.toString().trim());
        return out;
    }

    @Override
    public void close()
    {
        dataSource.close();
    }
}
