package dev.gsmp.countries.listener;

import dev.gsmp.countries.service.CountryService;
import io.papermc.paper.event.entity.EntityBreakByEntityEvent;
import io.papermc.paper.event.entity.EntityBreakEvent;
import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.ClaimPermission;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import me.ryanhamshire.GriefPrevention.TextMode;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Paper 26.3 entity events GriefPrevention does not cover: breaking "cushion"-style entities
 * ({@link EntityBreakEvent} / {@link EntityBreakByEntityEvent}) and placing entities ({@link EntityPlaceEvent}).
 * Applies to every GP claim (country or admin), needs Build trust. Registered only when the classes exist.
 */
public final class PaperEntityListener implements Listener
{
    private final CountryService service;

    public PaperEntityListener(@NotNull CountryService service)
    {
        this.service = service;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreak(EntityBreakEvent event)
    {
        Claim claim = service.bridge().claimAt(event.getEntity().getLocation());
        if (claim == null) return;
        if (event instanceof EntityBreakByEntityEvent byEntity)
        {
            Player p = player(byEntity.getRemover());
            if (p != null)
            {
                deny(event, claim, p);
                return;
            }
            // a mob or a non-player projectile: treat like mob griefing / explosions
            if (byEntity.getCause() != EntityBreakEvent.RemoveCause.EXPLOSION)
            {
                var c = service.countryAt(claim);
                if (c != null && !service.flag(c, "mob-griefing")) event.setCancelled(true);
                return;
            }
        }
        if (event.getCause() == EntityBreakEvent.RemoveCause.EXPLOSION && !claim.areExplosivesAllowed) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlace(EntityPlaceEvent event)
    {
        Player p = event.getPlayer();
        if (p == null) return;
        Claim claim = service.bridge().claimAt(event.getBlock().getLocation());
        if (claim != null) deny(event, claim, p);
    }

    private static void deny(org.bukkit.event.Cancellable event, Claim claim, Player p)
    {
        Supplier<String> denial = claim.checkPermission(p, ClaimPermission.Build, (org.bukkit.event.Event) event);
        if (denial == null) return;
        event.setCancelled(true);
        GriefPrevention.sendMessage(p, TextMode.Err, denial.get());
    }

    private static @Nullable Player player(@Nullable Entity e)
    {
        if (e instanceof Player p) return p;
        if (e instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }
}
