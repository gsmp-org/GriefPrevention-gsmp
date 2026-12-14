package dev.gsmp.countries.gp;

import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.service.CountryService;
import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.CountryHooks;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** Plugs the Countries rules into GriefPrevention's flows (see {@link CountryHooks} for the call sites). */
public final class CountryHooksImpl extends CountryHooks
{
    private final CountryService service;

    public CountryHooksImpl(@NotNull CountryService service)
    {
        this.service = service;
    }

    @Override
    public boolean isCountryClaim(@NotNull Claim claim)
    {
        return service.isCountryClaim(claim);
    }

    @Override
    public boolean denyPlainClaim(@NotNull UUID owner, @Nullable Player creator)
    {
        // Countries' own claims go through the bridge; COEXIST keeps plain GP claims for servers that want both.
        if (service.bridge().isBridgeActive()) return false;
        if (service.cfg().claimBlockMode() == CountriesConfig.ClaimBlockMode.COEXIST) return false;
        if (creator != null) service.lang().send(creator, "err.plain-claim");
        return true;
    }

    @Override
    public boolean interceptResize(@NotNull Player player, @NotNull Claim claim, int newx1, int newx2, int newz1, int newz2)
    {
        return service.interceptShovelResize(player, claim, newx1, newx2, newz1, newz2);
    }

    @Override
    public boolean handleShovelClick(@NotNull Player player, @NotNull Block block, @NotNull Action action)
    {
        service.showZoneEdge(player);
        return service.onShovelClick(player, block, action);
    }

    @Override
    public boolean denyAbandon(@NotNull Player player, @NotNull Claim claim)
    {
        if (!service.isCountryClaim(claim) || claim.parent != null) return false;
        service.lang().send(player, "err.abandon-country-claim");
        return true;
    }
}
