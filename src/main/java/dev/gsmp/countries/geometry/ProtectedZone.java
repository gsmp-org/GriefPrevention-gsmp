package dev.gsmp.countries.geometry;

import org.jetbrains.annotations.NotNull;

/** A neutral spawn area. Circles and squares are tested against the whole rectangle, not just its corners. */
public record ProtectedZone(int centerX, int centerZ, int radius, @NotNull ZoneShape shape)
{
    public boolean intersects(@NotNull Rect rect)
    {
        return switch (shape)
        {
            case SQUARE -> rect.minX() <= centerX + radius && rect.maxX() >= centerX - radius
                    && rect.minZ() <= centerZ + radius && rect.maxZ() >= centerZ - radius;
            case CIRCLE ->
            {
                // closest point of the rectangle to the centre
                long cx = Math.max(rect.minX(), Math.min(centerX, rect.maxX()));
                long cz = Math.max(rect.minZ(), Math.min(centerZ, rect.maxZ()));
                long dx = cx - centerX;
                long dz = cz - centerZ;
                yield dx * dx + dz * dz <= (long) radius * radius;
            }
        };
    }

    /** Distance from the zone edge to a point, negative inside. Used to decide when to show the edge. */
    public double distanceToEdge(int x, int z)
    {
        return switch (shape)
        {
            case CIRCLE -> Math.hypot(x - centerX, z - centerZ) - radius;
            case SQUARE -> Math.max(Math.abs(x - centerX), Math.abs(z - centerZ)) - radius;
        };
    }
}
