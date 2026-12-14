package dev.gsmp.countries.storage;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * N single-thread executors. Work with the same key always lands on the same stripe, so it runs in submission
 * order; different keys may run in parallel (MySQL). With one stripe this is the single SQLite writer.
 */
public final class StripedExecutor
{
    private final ExecutorService[] stripes;
    private volatile boolean accepting = true;

    public StripedExecutor(int stripeCount)
    {
        stripes = new ExecutorService[stripeCount];
        for (int i = 0; i < stripeCount; i++)
        {
            final int n = i;
            stripes[i] = Executors.newSingleThreadExecutor(r ->
            {
                Thread t = new Thread(r, "Countries-DB-" + n);
                t.setDaemon(true);
                return t;
            });
        }
    }

    public int stripeCount()
    {
        return stripes.length;
    }

    public <T> @NotNull CompletableFuture<T> submit(@NotNull Object key, @NotNull Supplier<T> work)
    {
        CompletableFuture<T> future = new CompletableFuture<>();
        if (!accepting)
        {
            future.completeExceptionally(new RejectedExecutionException("storage is shutting down"));
            return future;
        }
        int idx = Math.floorMod(key.hashCode(), stripes.length);
        try
        {
            stripes[idx].execute(() ->
            {
                try
                {
                    future.complete(work.get());
                }
                catch (Throwable t)
                {
                    future.completeExceptionally(t);
                }
            });
        }
        catch (RejectedExecutionException e)
        {
            future.completeExceptionally(e);
        }
        return future;
    }

    /** Stops accepting new work, lets queued work finish. Returns whether everything finished in time. */
    public boolean shutdownAndAwait(long timeout, @NotNull TimeUnit unit)
    {
        accepting = false;
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        boolean clean = true;
        for (ExecutorService s : stripes) s.shutdown();
        for (ExecutorService s : stripes)
        {
            try
            {
                long left = Math.max(0, deadline - System.nanoTime());
                if (!s.awaitTermination(left, TimeUnit.NANOSECONDS))
                {
                    clean = false;
                    s.shutdownNow();
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                clean = false;
                s.shutdownNow();
            }
        }
        return clean;
    }
}
