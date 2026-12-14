package dev.gsmp.countries.listener;

import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.service.CountryService;
import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.ClaimPermission;
import me.ryanhamshire.GriefPrevention.events.ClaimPermissionCheckEvent;
import me.ryanhamshire.GriefPrevention.events.PreventPvPEvent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Enforces country flags on top of GriefPrevention. A flag set to false always blocks inside the country; set to
 * true it leaves GriefPrevention's own world rules in charge (pvp=true also lifts GP's in-claim PvP protection).
 * Explosions are mapped onto GP's per-claim explosion switch by {@link CountryService}.
 */
public final class FlagListener implements Listener
{
    private final CountryService service;

    public FlagListener(@NotNull CountryService service)
    {
        this.service = service;
    }

    private @Nullable Country countryAt(@NotNull Location loc)
    {
        Claim claim = service.bridge().claimAt(loc);
        return claim == null ? null : service.countryAt(claim);
    }

    /** Whether the flag is off in the country at this location (false outside countries). */
    private boolean blocked(@NotNull Location loc, @NotNull String flag)
    {
        Country c = countryAt(loc);
        return c != null && !service.flag(c, flag);
    }

    // -------------------------------------------------------------- public-interact / public-containers

    @EventHandler(priority = EventPriority.HIGH)
    public void onPermissionCheck(ClaimPermissionCheckEvent event)
    {
        if (event.getDenialReason() == null) return;
        ClaimPermission need = event.getRequiredPermission();
        if (need != ClaimPermission.Access && need != ClaimPermission.Container) return;
        Country c = service.countryAt(event.getClaim());
        if (c == null) return;
        boolean containers = service.flag(c, "public-containers");
        boolean interact = service.flag(c, "public-interact");
        if (containers || (need == ClaimPermission.Access && interact)) event.setDenialReason(null);
    }

    // -------------------------------------------------------------- pvp

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent event)
    {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = attacker(event.getDamager());
        if (attacker == null || attacker.equals(victim)) return;
        if (blocked(victim.getLocation(), "pvp") || blocked(attacker.getLocation(), "pvp"))
        {
            event.setCancelled(true);
            service.lang().send(attacker, "flag.pvp-off");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGpPreventPvp(PreventPvPEvent event)
    {
        Country c = service.countryAt(event.getClaim());
        // cancelling GP's PreventPvPEvent lets the fight happen
        if (c != null && service.flag(c, "pvp")) event.setCancelled(true);
    }

    private static @Nullable Player attacker(Entity damager)
    {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    // -------------------------------------------------------------- fire-spread

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent event)
    {
        if (event.getSource().getType() == Material.FIRE && blocked(event.getBlock().getLocation(), "fire-spread")) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event)
    {
        BlockIgniteEvent.IgniteCause cause = event.getCause();
        if (cause != BlockIgniteEvent.IgniteCause.SPREAD && cause != BlockIgniteEvent.IgniteCause.LAVA && cause != BlockIgniteEvent.IgniteCause.LIGHTNING) return;
        if (blocked(event.getBlock().getLocation(), "fire-spread")) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event)
    {
        if (blocked(event.getBlock().getLocation(), "fire-spread")) event.setCancelled(true);
    }

    // -------------------------------------------------------------- mob-griefing

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMobChangeBlock(EntityChangeBlockEvent event)
    {
        Entity e = event.getEntity();
        if (e instanceof Player || e instanceof FallingBlock) return;
        Block b = event.getBlock();
        if (blocked(b.getLocation(), "mob-griefing")) event.setCancelled(true);
    }
}
