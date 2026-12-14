package dev.gsmp.countries.territory;

import dev.gsmp.countries.geometry.Rect;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Pending reservations of land while a payment is in flight, so two concurrent purchases cannot take the same
 * land or break the distance rules. Main thread only. Reservations expire after 60 s.
 */
public final class ReservationBook implements TerritoryView
{
    public static final long EXPIRY_MILLIS = 60_000;

    public record Reservation(long id, @NotNull UUID player, @NotNull String worldKey, @NotNull Rect rect, @NotNull String label,
                              @Nullable Long countryId, long expiresAt) {}

    private final LongSupplier clock;
    private final List<Reservation> reservations = new ArrayList<>();
    private long nextId = -1;

    public ReservationBook(@NotNull LongSupplier clock)
    {
        this.clock = clock;
    }

    public Reservation reserve(@NotNull UUID player, @NotNull String worldKey, @NotNull Rect rect, @NotNull String label, @Nullable Long countryId)
    {
        purge();
        Reservation r = new Reservation(nextId--, player, worldKey, rect, label, countryId, clock.getAsLong() + EXPIRY_MILLIS);
        reservations.add(r);
        return r;
    }

    public void release(@Nullable Reservation r)
    {
        if (r != null) reservations.remove(r);
    }

    /** Whether a live reservation uses this label (country name), case-insensitive. */
    public boolean hasLabel(@NotNull String label)
    {
        purge();
        return reservations.stream().anyMatch(r -> r.label().equalsIgnoreCase(label));
    }

    public int size()
    {
        purge();
        return reservations.size();
    }

    private void purge()
    {
        long now = clock.getAsLong();
        reservations.removeIf(r -> r.expiresAt() <= now);
    }

    /** Reservations as claim refs (negative ids). */
    @Override
    public @NotNull Collection<ClaimRef> claimsIn(@NotNull String worldKey)
    {
        purge();
        List<ClaimRef> out = new ArrayList<>();
        for (Reservation r : reservations)
        {
            if (r.worldKey().equals(worldKey)) out.add(new ClaimRef(r.id(), r.countryId(), false, r.label(), r.worldKey(), r.rect(), r.player()));
        }
        return out;
    }

    /** Combines real claims with live reservations. */
    public @NotNull TerritoryView combined(@NotNull TerritoryView real)
    {
        return world ->
        {
            List<ClaimRef> all = new ArrayList<>(real.claimsIn(world));
            all.addAll(claimsIn(world));
            return all;
        };
    }
}
