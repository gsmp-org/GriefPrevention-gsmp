package dev.gsmp.countries.territory;

import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.model.CountryClaim;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What buying an exclave will do. When {@code mergeTarget} is set the area is merged into that claim and
 * {@code resultRect} is the merged rectangle; otherwise {@code resultRect} is the new exclave.
 *
 * @param purchasedRect the rectangle the player chose
 * @param addedArea     blocks that are new to the country (the price is computed from this)
 */
public record ExclavePlan(@NotNull Rect purchasedRect, @NotNull Rect resultRect, @Nullable CountryClaim mergeTarget, long addedArea)
{
}
