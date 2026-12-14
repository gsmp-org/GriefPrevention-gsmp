package dev.gsmp.countries.model;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Immutable copy of a country, safe to hand to another thread for writing. */
public record CountrySnapshot(long id, @NotNull String name, @NotNull UUID owner, @NotNull String worldKey,
                              long createdAtMillis, Long mainClaimId, @NotNull Map<UUID, Role> members,
                              @NotNull Map<String, String> flags, @NotNull List<CountryClaim> claims, boolean deleted)
{
}
