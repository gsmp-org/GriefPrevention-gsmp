package dev.gsmp.countries.territory;

import org.jetbrains.annotations.NotNull;

import java.util.Collection;

/** Read access to everything that occupies land in a world: real claims plus live reservations. */
public interface TerritoryView
{
    @NotNull Collection<ClaimRef> claimsIn(@NotNull String worldKey);
}
