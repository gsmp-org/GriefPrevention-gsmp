package dev.gsmp.countries.sched;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

/** Scheduling on the classic Bukkit scheduler (Spigot and Paper, not Folia). */
public final class BukkitScheduling implements Scheduling
{
    private final Plugin plugin;

    public BukkitScheduling(@NotNull Plugin plugin)
    {
        this.plugin = plugin;
    }

    @Override
    public boolean isMainThread()
    {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public void runSync(@NotNull Runnable task)
    {
        if (Bukkit.isPrimaryThread())
        {
            task.run();
        }
        else if (plugin.isEnabled())
        {
            Bukkit.getScheduler().runTask(plugin, task);
        }
        // plugin disabled: drop the task, the server is shutting down
    }

    @Override
    public void runAsync(@NotNull Runnable task)
    {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, task);
    }

    @Override
    public @NotNull Task runLater(@NotNull Runnable task, long ticks)
    {
        BukkitTask t = Bukkit.getScheduler().runTaskLater(plugin, task, ticks);
        return t::cancel;
    }

    @Override
    public @NotNull Task runTimer(@NotNull Runnable task, long delayTicks, long periodTicks)
    {
        BukkitTask t = Bukkit.getScheduler().runTaskTimer(plugin, task, delayTicks, periodTicks);
        return t::cancel;
    }

    @Override
    public @NotNull Task runAsyncTimer(@NotNull Runnable task, long delayTicks, long periodTicks)
    {
        BukkitTask t = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, task, delayTicks, periodTicks);
        return t::cancel;
    }
}
