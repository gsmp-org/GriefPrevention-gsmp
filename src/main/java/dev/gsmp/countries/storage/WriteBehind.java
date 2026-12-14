package dev.gsmp.countries.storage;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Coalescing write queue. {@link #mark} replaces any not-yet-flushed writer for the same key, so rapid changes to
 * one entity collapse into one write of the latest snapshot. Writers must capture immutable data only.
 * Per-key ordering is guaranteed by {@link StripedExecutor}.
 */
public final class WriteBehind
{
    private final StripedExecutor executor;
    private final Logger log;
    private final Map<String, Runnable> pending = new LinkedHashMap<>();
    private boolean closed;

    public WriteBehind(@NotNull StripedExecutor executor, @NotNull Logger log)
    {
        this.executor = executor;
        this.log = log;
    }

    public synchronized void mark(@NotNull String key, @NotNull Runnable writer)
    {
        if (closed)
        {
            throw new IllegalStateException("write-behind queue is closed");
        }
        pending.remove(key); // keeps insertion order == order of the latest change
        pending.put(key, writer);
    }

    public synchronized int pendingCount()
    {
        return pending.size();
    }

    /** Hands every pending writer to the executor. The future completes when all of them have run. */
    public @NotNull CompletableFuture<Void> flush()
    {
        Map<String, Runnable> batch;
        synchronized (this)
        {
            batch = new LinkedHashMap<>(pending);
            pending.clear();
        }
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (Map.Entry<String, Runnable> e : batch.entrySet())
        {
            futures.add(executor.submit(e.getKey(), () ->
            {
                e.getValue().run();
                return (Void) null;
            }).exceptionally(t ->
            {
                log.log(Level.SEVERE, "Write of " + e.getKey() + " failed, will retry", t);
                synchronized (this)
                {
                    if (!closed) pending.putIfAbsent(e.getKey(), e.getValue());
                }
                return null;
            }));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
    }

    /** Stops accepting writes, flushes what is queued and waits up to the timeout for the executor. */
    public boolean closeAndFlush(long timeoutSeconds)
    {
        // Shutdown path only: blocking here is intended, it is the last chance to save data.
        flush().join();
        boolean retry;
        synchronized (this)
        {
            retry = !pending.isEmpty();
        }
        if (retry) flush().join();
        synchronized (this)
        {
            closed = true;
            if (!pending.isEmpty())
            {
                log.severe(pending.size() + " pending writes could not be saved: " + pending.keySet());
            }
        }
        return executor.shutdownAndAwait(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
    }
}
