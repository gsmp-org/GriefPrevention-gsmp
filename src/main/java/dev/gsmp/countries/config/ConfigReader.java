package dev.gsmp.countries.config;

import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Typed, validating reader over a flat {@code dotted.path -> value} map. Invalid values never throw: they add a
 * warning and fall back to the default.
 */
public final class ConfigReader
{
    private final Map<String, Object> values;
    private final List<String> warnings = new ArrayList<>();

    public ConfigReader(@NotNull Map<String, Object> values)
    {
        this.values = values;
    }

    public @NotNull List<String> warnings()
    {
        return warnings;
    }

    public void warn(@NotNull String message)
    {
        warnings.add(message);
    }

    public Map<String, Object> raw()
    {
        return values;
    }

    public boolean has(@NotNull String path)
    {
        return values.containsKey(path);
    }

    public int getInt(@NotNull String path, int def, int min, int max)
    {
        Object o = values.get(path);
        if (o == null) return def;
        long v;
        if (o instanceof Number n && !(o instanceof Double) && !(o instanceof Float)) v = n.longValue();
        else if (o instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) v = n.longValue();
        else
        {
            try
            {
                v = Long.parseLong(String.valueOf(o).trim());
            }
            catch (NumberFormatException e)
            {
                warn(path + ": '" + o + "' is not an integer, using " + def);
                return def;
            }
        }
        if (v < min || v > max)
        {
            warn(path + ": " + v + " out of range [" + min + ", " + max + "], using " + def);
            return def;
        }
        return (int) v;
    }

    public long getLong(@NotNull String path, long def, long min, long max)
    {
        Object o = values.get(path);
        if (o == null) return def;
        long v;
        try
        {
            v = o instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(o).trim());
        }
        catch (NumberFormatException e)
        {
            warn(path + ": '" + o + "' is not a number, using " + def);
            return def;
        }
        if (v < min || v > max)
        {
            warn(path + ": " + v + " out of range [" + min + ", " + max + "], using " + def);
            return def;
        }
        return v;
    }

    public @NotNull BigDecimal getMoney(@NotNull String path, double def, double min, double max)
    {
        BigDecimal fallback = BigDecimal.valueOf(def);
        Object o = values.get(path);
        if (o == null) return fallback;
        BigDecimal v;
        try
        {
            v = o instanceof Number n ? new BigDecimal(n.toString()) : new BigDecimal(String.valueOf(o).trim());
        }
        catch (NumberFormatException e)
        {
            warn(path + ": '" + o + "' is not a number, using " + def);
            return fallback;
        }
        if (v.compareTo(BigDecimal.valueOf(min)) < 0 || v.compareTo(BigDecimal.valueOf(max)) > 0)
        {
            warn(path + ": " + v + " out of range [" + min + ", " + max + "], using " + def);
            return fallback;
        }
        return v;
    }

    public double getDouble(@NotNull String path, double def, double min, double max)
    {
        return getMoney(path, def, min, max).doubleValue();
    }

    public boolean getBoolean(@NotNull String path, boolean def)
    {
        Object o = values.get(path);
        if (o == null) return def;
        if (o instanceof Boolean b) return b;
        String s = String.valueOf(o).trim().toLowerCase(Locale.ROOT);
        if (s.equals("true")) return true;
        if (s.equals("false")) return false;
        warn(path + ": '" + o + "' is not true/false, using " + def);
        return def;
    }

    public @NotNull String getString(@NotNull String path, @NotNull String def)
    {
        Object o = values.get(path);
        return o == null ? def : String.valueOf(o);
    }

    public <E extends Enum<E>> @NotNull E getEnum(@NotNull String path, @NotNull Class<E> type, @NotNull E def)
    {
        Object o = values.get(path);
        if (o == null) return def;
        // YAML 1.1 reads unquoted OFF / ON as booleans
        if (o instanceof Boolean b) o = b ? "ON" : "OFF";
        try
        {
            return Enum.valueOf(type, String.valueOf(o).trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            warn(path + ": '" + o + "' is not one of " + List.of(type.getEnumConstants()) + ", using " + def);
            return def;
        }
    }

    public @NotNull List<String> getStringList(@NotNull String path)
    {
        Object o = values.get(path);
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> list)
        {
            for (Object item : list) out.add(String.valueOf(item));
        }
        return out;
    }

    public Object get(@NotNull String path)
    {
        return values.get(path);
    }
}
