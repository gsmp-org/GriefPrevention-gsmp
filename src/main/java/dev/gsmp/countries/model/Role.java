package dev.gsmp.countries.model;

import java.util.Locale;
import java.util.Optional;

/** Country role. Higher rank outranks lower. Mapped onto GriefPrevention trust levels by the GP bridge. */
public enum Role
{
    GUEST(0), CITIZEN(1), OFFICER(2), OWNER(3);

    private final int rank;

    Role(int rank)
    {
        this.rank = rank;
    }

    public int rank()
    {
        return rank;
    }

    public boolean outranks(Role other)
    {
        return rank > other.rank;
    }

    public static Optional<Role> parse(String s)
    {
        try
        {
            return Optional.of(valueOf(s.toUpperCase(Locale.ROOT)));
        }
        catch (RuntimeException e)
        {
            return Optional.empty();
        }
    }
}
