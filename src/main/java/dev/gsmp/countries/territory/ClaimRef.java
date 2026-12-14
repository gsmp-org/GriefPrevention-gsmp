package dev.gsmp.countries.territory;

import dev.gsmp.countries.geometry.Rect;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A rectangle someone holds on the map, as seen by the validator.
 *
 * @param id         GP claim id, or a negative id for a pending reservation
 * @param countryId  owning country, or null for admin claims, unimported legacy claims and reservations without country
 * @param label      human name used in messages (country name, "admin claim", ...)
 * @param reservedBy player holding a reservation, or null for real claims
 */
public record ClaimRef(long id, @Nullable Long countryId, boolean admin, @NotNull String label, @NotNull String worldKey,
                       @NotNull Rect rect, @Nullable java.util.UUID reservedBy)
{
}
