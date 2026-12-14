package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;

/** Minimal flat JSON object codec (string keys, string values) for ledger payloads. */
public final class Json
{
    private Json() {}

    public static @NotNull String write(@NotNull Map<String, String> map)
    {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> e : map.entrySet())
        {
            if (!first) sb.append(',');
            first = false;
            quote(sb, e.getKey());
            sb.append(':');
            quote(sb, e.getValue());
        }
        return sb.append('}').toString();
    }

    private static void quote(StringBuilder sb, String s)
    {
        sb.append('"');
        for (int i = 0; i < s.length(); i++)
        {
            char c = s.charAt(i);
            switch (c)
            {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        sb.append('"');
    }

    /** Parses what {@link #write} produced. Returns an empty map for malformed input. */
    public static @NotNull Map<String, String> read(@NotNull String json)
    {
        Map<String, String> out = new LinkedHashMap<>();
        int[] pos = {0};
        String s = json.trim();
        if (s.length() < 2 || s.charAt(0) != '{') return out;
        pos[0] = 1;
        try
        {
            while (pos[0] < s.length())
            {
                skipWs(s, pos);
                if (s.charAt(pos[0]) == '}') break;
                String key = string(s, pos);
                skipWs(s, pos);
                if (s.charAt(pos[0]++) != ':') return new LinkedHashMap<>();
                skipWs(s, pos);
                String value = string(s, pos);
                out.put(key, value);
                skipWs(s, pos);
                if (s.charAt(pos[0]) == ',') pos[0]++;
            }
        }
        catch (RuntimeException e)
        {
            return new LinkedHashMap<>();
        }
        return out;
    }

    private static void skipWs(String s, int[] pos)
    {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) pos[0]++;
    }

    private static String string(String s, int[] pos)
    {
        if (s.charAt(pos[0]++) != '"') throw new IllegalArgumentException("expected quote");
        StringBuilder sb = new StringBuilder();
        while (true)
        {
            char c = s.charAt(pos[0]++);
            if (c == '"') return sb.toString();
            if (c == '\\')
            {
                char n = s.charAt(pos[0]++);
                switch (n)
                {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    default -> sb.append(n);
                }
            }
            else sb.append(c);
        }
    }
}
