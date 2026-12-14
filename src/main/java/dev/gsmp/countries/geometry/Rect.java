package dev.gsmp.countries.geometry;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Axis-aligned rectangle on the X/Z plane with inclusive block coordinates.
 * Pure Java: no Bukkit types, so it can be unit tested.
 *
 * <p>Distances are measured between block coordinates: two rectangles that share an edge line
 * (e.g. maxX = 10 and other minX = 11) are at distance 1, overlapping ones at distance 0.
 */
public record Rect(int minX, int minZ, int maxX, int maxZ)
{
    public Rect
    {
        if (minX > maxX || minZ > maxZ)
        {
            throw new IllegalArgumentException("Invalid rect: " + minX + "," + minZ + " -> " + maxX + "," + maxZ);
        }
    }

    /** Builds a rect from any two opposite corners. */
    public static @NotNull Rect ofCorners(int x1, int z1, int x2, int z2)
    {
        return new Rect(Math.min(x1, x2), Math.min(z1, z2), Math.max(x1, x2), Math.max(z1, z2));
    }

    /** Square of the given side length centred on a block (even sides extend one block further to the +X/+Z side). */
    public static @NotNull Rect centered(int centerX, int centerZ, int side)
    {
        int half = (side - 1) / 2;
        return new Rect(centerX - half, centerZ - half, centerX - half + side - 1, centerZ - half + side - 1);
    }

    public int width()
    {
        return maxX - minX + 1;
    }

    public int depth()
    {
        return maxZ - minZ + 1;
    }

    public long area()
    {
        return (long) width() * depth();
    }

    public boolean contains(int x, int z)
    {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    public boolean contains(@NotNull Rect other)
    {
        return other.minX >= minX && other.maxX <= maxX && other.minZ >= minZ && other.maxZ <= maxZ;
    }

    public boolean intersects(@NotNull Rect other)
    {
        return minX <= other.maxX && maxX >= other.minX && minZ <= other.maxZ && maxZ >= other.minZ;
    }

    /** Whether the rects do not overlap but share an edge segment (corner contact does not count). */
    public boolean isAdjacent(@NotNull Rect other)
    {
        if (intersects(other)) return false;
        boolean xTouch = maxX + 1 == other.minX || other.maxX + 1 == minX;
        boolean zTouch = maxZ + 1 == other.minZ || other.maxZ + 1 == minZ;
        boolean xOverlap = minX <= other.maxX && maxX >= other.minX;
        boolean zOverlap = minZ <= other.maxZ && maxZ >= other.minZ;
        return (xTouch && zOverlap) || (zTouch && xOverlap);
    }

    /** Per-axis gaps between the rects, 0 on an axis where their ranges overlap. */
    private static long gap(int aMin, int aMax, int bMin, int bMax)
    {
        return Math.max(0L, Math.max((long) bMin - aMax, (long) aMin - bMax));
    }

    /** Edge-to-edge distance between two rectangles; 0 when they overlap. */
    public double edgeDistance(@NotNull Rect other, @NotNull DistanceMetric metric)
    {
        long dx = gap(minX, maxX, other.minX, other.maxX);
        long dz = gap(minZ, maxZ, other.minZ, other.maxZ);
        return switch (metric)
        {
            case CHEBYSHEV -> Math.max(dx, dz);
            case EUCLIDEAN -> Math.sqrt((double) (dx * dx + dz * dz));
        };
    }

    public boolean intersectsProtectedZone(@NotNull ProtectedZone zone)
    {
        return zone.intersects(this);
    }

    /**
     * Returns a rect moved on one side (or all four for {@link Direction#ALL}).
     * A negative {@code blocks} shrinks. Throws if the result would be empty.
     */
    public @NotNull Rect expand(@NotNull Direction direction, int blocks)
    {
        return switch (direction)
        {
            case NORTH -> new Rect(minX, minZ - blocks, maxX, maxZ);
            case SOUTH -> new Rect(minX, minZ, maxX, maxZ + blocks);
            case EAST -> new Rect(minX, minZ, maxX + blocks, maxZ);
            case WEST -> new Rect(minX - blocks, minZ, maxX, maxZ);
            case ALL -> new Rect(minX - blocks, minZ - blocks, maxX + blocks, maxZ + blocks);
        };
    }

    /**
     * Union of two rects when that union is itself a rectangle (they overlap or are adjacent and share the
     * same range on one axis, or one contains the other); otherwise null.
     */
    public @Nullable Rect unionIfRectangle(@NotNull Rect other)
    {
        if (contains(other)) return this;
        if (other.contains(this)) return other;
        boolean sameX = minX == other.minX && maxX == other.maxX;
        boolean sameZ = minZ == other.minZ && maxZ == other.maxZ;
        if (sameX && (intersects(other) || isAdjacent(other)))
        {
            return new Rect(minX, Math.min(minZ, other.minZ), maxX, Math.max(maxZ, other.maxZ));
        }
        if (sameZ && (intersects(other) || isAdjacent(other)))
        {
            return new Rect(Math.min(minX, other.minX), minZ, Math.max(maxX, other.maxX), maxZ);
        }
        return null;
    }
}
