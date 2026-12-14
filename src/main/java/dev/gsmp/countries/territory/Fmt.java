package dev.gsmp.countries.territory;

import java.util.Locale;

/** Number formatting for messages: 41 200 style grouping, no locale surprises. */
public final class Fmt
{
    private Fmt() {}

    public static String num(long n)
    {
        return String.format(Locale.ROOT, "%,d", n).replace(',', ' ');
    }

    public static String dist(double d)
    {
        return String.format(Locale.ROOT, "%.0f", d);
    }
}
