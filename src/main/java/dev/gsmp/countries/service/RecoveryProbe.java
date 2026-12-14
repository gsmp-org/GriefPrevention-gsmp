package dev.gsmp.countries.service;

import dev.gsmp.countries.economy.Json;
import dev.gsmp.countries.economy.LedgerEntry;
import dev.gsmp.countries.economy.TransactionService;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryClaim;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Answers "did this ledger row's change reach the data?" for startup recovery. Built from an immutable snapshot on the
 * main thread, so it is safe to call from the storage executor.
 */
public final class RecoveryProbe implements TransactionService.ChangeProbe
{
    private record Placed(String countryLower, String worldKey, Rect rect) {}

    private final Set<String> names = new HashSet<>();
    private final Map<Long, Rect> claimRects = new HashMap<>();
    private final List<Placed> placed;
    private final Function<UUID, BigDecimal> capOf;

    public RecoveryProbe(@NotNull List<Country> countries, @NotNull Function<UUID, @Nullable BigDecimal> capOf)
    {
        List<Placed> p = new java.util.ArrayList<>();
        for (Country c : countries)
        {
            String lower = c.name().toLowerCase(Locale.ROOT);
            names.add(lower);
            for (CountryClaim cc : c.claims())
            {
                claimRects.put(cc.claimId(), cc.rect());
                p.add(new Placed(lower, cc.worldKey(), cc.rect()));
            }
        }
        this.placed = List.copyOf(p);
        this.capOf = capOf;
    }

    static @Nullable Rect parseRect(@Nullable String s)
    {
        if (s == null) return null;
        String[] parts = s.split(",");
        if (parts.length != 4) return null;
        try
        {
            return new Rect(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim()), Integer.parseInt(parts[3].trim()));
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
    }

    private static long parseLong(@Nullable String s)
    {
        try
        {
            return s == null ? Long.MIN_VALUE : Long.parseLong(s);
        }
        catch (NumberFormatException e)
        {
            return Long.MIN_VALUE;
        }
    }

    @Override
    public boolean test(@NotNull LedgerEntry e)
    {
        Map<String, String> p = Json.read(e.payload());
        String country = p.getOrDefault("country", p.getOrDefault("name", "")).toLowerCase(Locale.ROOT);
        return switch (e.type())
        {
            case FOUNDING -> names.contains(country);
            case EXPANSION, SHRINK_REFUND ->
            {
                long id = parseLong(p.get("claim"));
                if (p.containsKey("abandon")) yield !claimRects.containsKey(id);
                Rect to = parseRect(p.get("to"));
                yield to != null && to.equals(claimRects.get(id));
            }
            case EXCLAVE ->
            {
                Rect r = parseRect(p.get("rect"));
                String world = p.get("world");
                yield r != null && placed.stream().anyMatch(pl -> pl.countryLower().equals(country) && pl.worldKey().equals(world) && pl.rect().contains(r));
            }
            case DISBAND_REFUND -> !names.contains(country);
            case CAP_UPGRADE ->
            {
                BigDecimal cap = capOf.apply(e.player());
                try
                {
                    yield cap != null && cap.compareTo(new BigDecimal(p.getOrDefault("cap", "x"))) >= 0;
                }
                catch (NumberFormatException ex)
                {
                    yield false;
                }
            }
            case OVERFLOW_PAYOUT -> false;
        };
    }
}
