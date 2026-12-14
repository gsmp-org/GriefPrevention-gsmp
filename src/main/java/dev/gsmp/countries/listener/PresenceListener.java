package dev.gsmp.countries.listener;

import dev.gsmp.countries.economy.BalanceCapService;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.sched.Scheduling;
import dev.gsmp.countries.service.CountryService;
import me.ryanhamshire.GriefPrevention.Claim;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Join (balance clamp), quit (forget session state) and entry/exit messages. */
public final class PresenceListener implements Listener
{
    private final CountryService service;
    private final BalanceCapService caps;
    private final Scheduling scheduling;
    private final Logger log;
    private final Map<UUID, Long> lastCountry = new HashMap<>();

    public PresenceListener(@NotNull CountryService service, @NotNull BalanceCapService caps, @NotNull Scheduling scheduling, @NotNull Logger log)
    {
        this.service = service;
        this.caps = caps;
        this.scheduling = scheduling;
        this.log = log;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event)
    {
        Player p = event.getPlayer();
        UUID id = p.getUniqueId();
        caps.clampOnJoin(id, p.getName()).whenComplete((moved, err) -> scheduling.runSync(() ->
        {
            if (err != null) log.log(Level.WARNING, "clamp-on-join failed for " + id, err);
            else if (moved.signum() > 0 && p.isOnline()) service.lang().send(p, "cap.clamped", "amount", moved.toPlainString());
        }));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event)
    {
        UUID id = event.getPlayer().getUniqueId();
        service.forget(id);
        lastCountry.remove(id);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event)
    {
        Location to = event.getTo();
        Location from = event.getFrom();
        if (to == null || (to.getBlockX() == from.getBlockX() && to.getBlockZ() == from.getBlockZ() && to.getWorld() == from.getWorld())) return;
        Player p = event.getPlayer();
        Claim claim = service.bridge().claimAt(to);
        Country now = claim == null ? null : service.countryAt(claim);
        Long nowId = now == null ? null : now.id();
        Long before = lastCountry.get(p.getUniqueId());
        if (java.util.Objects.equals(before, nowId)) return;
        if (nowId == null) lastCountry.remove(p.getUniqueId());
        else lastCountry.put(p.getUniqueId(), nowId);
        if (before != null)
        {
            Country old = service.all().stream().filter(c -> c.id() == before).findFirst().orElse(null);
            String exit = old == null ? null : old.flags().get("exit-message");
            if (exit != null) service.lang().sendFree(p, exit);
        }
        if (now != null)
        {
            String entry = now.flags().get("entry-message");
            if (entry != null) service.lang().sendFree(p, entry);
        }
    }
}
