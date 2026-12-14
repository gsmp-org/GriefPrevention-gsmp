package dev.gsmp.countries.model;

import dev.gsmp.countries.geometry.Rect;
import org.jetbrains.annotations.NotNull;

/**
 * A country's top-level GriefPrevention claim. {@code overLimit} marks imported legacy claims that exceed the
 * limits: they stay protected but may not grow.
 */
public record CountryClaim(long claimId, long countryId, @NotNull ClaimKind kind, @NotNull String worldKey,
                           @NotNull Rect rect, boolean overLimit)
{
    public CountryClaim withRect(Rect newRect)
    {
        return new CountryClaim(claimId, countryId, kind, worldKey, newRect, overLimit);
    }

    public CountryClaim withKind(ClaimKind newKind)
    {
        return new CountryClaim(claimId, countryId, newKind, worldKey, rect, overLimit);
    }
}
