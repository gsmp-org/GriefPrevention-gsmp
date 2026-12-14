package dev.gsmp.countries.territory;

import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;

/** A rejection: a message key (see messages_*.yml, prefix {@code err.}) plus placeholder values with the numbers. */
public record Failure(@NotNull String key, @NotNull Map<String, String> args)
{
    public static Failure of(String key, String... kv)
    {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return new Failure(key, m);
    }
}
