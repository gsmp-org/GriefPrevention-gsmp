package dev.gsmp.countries.sched;

import org.jetbrains.annotations.NotNull;

/**
 * All scheduling used by Countries goes through this interface so a Folia (region/global) implementation can be
 * added later without touching feature code.
 */
public interface Scheduling
{
    /** Handle for a repeating or delayed task. */
    interface Task
    {
        void cancel();
    }

    boolean isMainThread();

    /** Runs on the main (global) thread soon. May run inline when already on it. */
    void runSync(@NotNull Runnable task);

    /** Runs on a worker thread. Must not touch world, entity, player or inventory state. */
    void runAsync(@NotNull Runnable task);

    /** Runs on the main thread after {@code ticks}. */
    @NotNull Task runLater(@NotNull Runnable task, long ticks);

    /** Runs repeatedly on the main thread. */
    @NotNull Task runTimer(@NotNull Runnable task, long delayTicks, long periodTicks);

    /** Runs repeatedly on a worker thread. */
    @NotNull Task runAsyncTimer(@NotNull Runnable task, long delayTicks, long periodTicks);
}
