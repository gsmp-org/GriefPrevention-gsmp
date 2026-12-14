package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.UUID;

public record LedgerEntry(@NotNull String id, @NotNull UUID player, @NotNull LedgerType type, @NotNull BigDecimal amount,
                          @NotNull LedgerStatus status, @NotNull String payload, @Nullable Long countryId,
                          long createdAt, long updatedAt, @NotNull String note)
{
    public LedgerEntry withStatus(LedgerStatus s, String newNote, long now)
    {
        return new LedgerEntry(id, player, type, amount, s, payload, countryId, createdAt, now, newNote);
    }
}
