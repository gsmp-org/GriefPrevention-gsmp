package dev.gsmp.countries.geometry;

import java.util.Locale;
import java.util.Optional;

/** Compass direction on the X/Z plane. NORTH is -Z, SOUTH is +Z, EAST is +X, WEST is -X (Minecraft convention). */
public enum Direction
{
    NORTH, SOUTH, EAST, WEST, ALL;

    public static Optional<Direction> parse(String text)
    {
        if (text == null) return Optional.empty();
        try
        {
            return Optional.of(valueOf(text.toUpperCase(Locale.ROOT)));
        }
        catch (IllegalArgumentException e)
        {
            return Optional.empty();
        }
    }
}
