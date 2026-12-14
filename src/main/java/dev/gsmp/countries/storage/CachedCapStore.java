package dev.gsmp.countries.storage;

import dev.gsmp.countries.economy.Stores;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Purchased caps live in memory (loaded at startup) so the built-in economy can check them synchronously; changes
 * are saved through the write-behind queue (with retry and shutdown flush). Overflow stays direct and awaited.
 */
public final class CachedCapStore implements Stores.CapStore
{
    private final SqlStorage sql;
    private final WriteBehind writeBehind;
    private final Map<UUID, BigDecimal> cache = new ConcurrentHashMap<>();

    public CachedCapStore(@NotNull SqlStorage sql, @NotNull WriteBehind writeBehind)
    {
        this.sql = sql;
        this.writeBehind = writeBehind;
    }

    public void load(@NotNull Map<UUID, BigDecimal> caps)
    {
        cache.putAll(caps);
    }

    /** Cap bought by this player or null if none (thread-safe). */
    public @Nullable BigDecimal cached(@NotNull UUID player)
    {
        return cache.get(player);
    }

    @Override
    public @NotNull CompletableFuture<Optional<BigDecimal>> getCap(@NotNull UUID player)
    {
        return CompletableFuture.completedFuture(Optional.ofNullable(cache.get(player)));
    }

    @Override
    public @NotNull CompletableFuture<Void> setCap(@NotNull UUID player, @NotNull BigDecimal cap)
    {
        cache.put(player, cap);
        writeBehind.mark("cap:" + player, () -> sql.writeCap(player, cap));
        return CompletableFuture.completedFuture(null);
    }

    @Override public @NotNull CompletableFuture<BigDecimal> getOverflow(@NotNull UUID player) { return sql.getOverflow(player); }
    @Override public @NotNull CompletableFuture<Void> addOverflow(@NotNull UUID player, @NotNull BigDecimal amount) { return sql.addOverflow(player, amount); }
    @Override public @NotNull CompletableFuture<Void> setOverflow(@NotNull UUID player, @NotNull BigDecimal remaining) { return sql.setOverflow(player, remaining); }
}
