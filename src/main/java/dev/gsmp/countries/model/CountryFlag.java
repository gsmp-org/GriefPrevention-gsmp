package dev.gsmp.countries.model;

import java.util.List;

public final class CountryFlag
{
    public static final List<String> BOOLEAN_FLAGS = List.of("pvp", "explosions", "fire-spread", "mob-griefing", "public-interact", "public-containers");
    public static final List<String> TEXT_FLAGS = List.of("entry-message", "exit-message");

    private CountryFlag() {}

    public static boolean isBoolean(String flag)
    {
        return BOOLEAN_FLAGS.contains(flag);
    }

    public static boolean isKnown(String flag)
    {
        return isBoolean(flag) || TEXT_FLAGS.contains(flag);
    }

    public static List<String> all()
    {
        return java.util.stream.Stream.concat(BOOLEAN_FLAGS.stream(), TEXT_FLAGS.stream()).toList();
    }
}
