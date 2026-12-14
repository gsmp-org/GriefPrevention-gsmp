package me.ryanhamshire.GriefPrevention;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Extension points the Countries module plugs into. The default instance does nothing, so GriefPrevention behaves
 * exactly as before when Countries is not active.
 */
public class CountryHooks
{
    public static volatile @NotNull CountryHooks instance = new CountryHooks();

    /** Whether the claim is a top-level claim managed by a country (full height, never auto-extended or expired). */
    public boolean isCountryClaim(@NotNull Claim claim)
    {
        return false;
    }

    /**
     * Asked before a real (not dry-run) player-owned top-level claim is created. Return true to deny: every
     * player-owned claim must belong to a country, so plain claims are refused.
     */
    public boolean denyPlainClaim(@NotNull UUID owner, @Nullable Player creator)
    {
        return false;
    }

    /**
     * Asked when a player finishes a shovel resize. Return true when the module took over (it prices, validates and
     * applies the change itself, asynchronously) so GP must not resize.
     */
    public boolean interceptResize(@NotNull Player player, @NotNull Claim claim, int newx1, int newx2, int newz1, int newz2)
    {
        return false;
    }

    /**
     * Called for every modification-tool click on a block. Return true to consume the click (GP does nothing more).
     */
    public boolean handleShovelClick(@NotNull Player player, @NotNull org.bukkit.block.Block block, @NotNull org.bukkit.event.block.Action action)
    {
        return false;
    }

    /** Return true to forbid abandoning this claim with the GP commands (the module tells the player why). */
    public boolean denyAbandon(@NotNull Player player, @NotNull Claim claim)
    {
        return false;
    }
}
