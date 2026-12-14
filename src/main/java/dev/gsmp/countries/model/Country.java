package dev.gsmp.countries.model;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Mutable in-memory country. Only touched on the main thread; storage gets {@link #snapshot()} copies. */
public final class Country
{
    private final long id;
    private String name;
    private UUID owner;
    private final String worldKey;
    private final long createdAtMillis;
    private final Map<UUID, Role> members = new LinkedHashMap<>();
    private final Map<String, String> flags = new LinkedHashMap<>();
    private final List<CountryClaim> claims = new ArrayList<>();

    public Country(long id, @NotNull String name, @NotNull UUID owner, @NotNull String worldKey, long createdAtMillis)
    {
        this.id = id;
        this.name = name;
        this.owner = owner;
        this.worldKey = worldKey;
        this.createdAtMillis = createdAtMillis;
        this.members.put(owner, Role.OWNER);
    }

    public long id() { return id; }
    public @NotNull String name() { return name; }
    public void rename(@NotNull String name) { this.name = name; }
    public @NotNull UUID owner() { return owner; }
    public @NotNull String worldKey() { return worldKey; }
    public long createdAtMillis() { return createdAtMillis; }
    public @NotNull Map<UUID, Role> members() { return members; }
    public @NotNull Map<String, String> flags() { return flags; }
    public @NotNull List<CountryClaim> claims() { return claims; }

    public @Nullable Role roleOf(@NotNull UUID player)
    {
        return members.get(player);
    }

    public void transferTo(@NotNull UUID newOwner)
    {
        members.put(owner, Role.OFFICER);
        owner = newOwner;
        members.put(newOwner, Role.OWNER);
    }

    public Optional<CountryClaim> main()
    {
        return claims.stream().filter(c -> c.kind() == ClaimKind.MAIN).findFirst();
    }

    public List<CountryClaim> exclaves()
    {
        return claims.stream().filter(c -> c.kind() == ClaimKind.EXCLAVE).toList();
    }

    public Optional<CountryClaim> claimById(long claimId)
    {
        return claims.stream().filter(c -> c.claimId() == claimId).findFirst();
    }

    public void replaceClaim(@NotNull CountryClaim updated)
    {
        for (int i = 0; i < claims.size(); i++)
        {
            if (claims.get(i).claimId() == updated.claimId())
            {
                claims.set(i, updated);
                return;
            }
        }
        claims.add(updated);
    }

    public void removeClaim(long claimId)
    {
        claims.removeIf(c -> c.claimId() == claimId);
    }

    /** Total area of all claims in blocks squared. */
    public long totalArea()
    {
        long sum = 0;
        for (CountryClaim c : claims) sum += c.rect().area();
        return sum;
    }

    public @NotNull CountrySnapshot snapshot(boolean deleted)
    {
        Long mainId = main().map(CountryClaim::claimId).orElse(null);
        return new CountrySnapshot(id, name, owner, worldKey, createdAtMillis, mainId,
                Map.copyOf(members), Map.copyOf(flags), List.copyOf(claims), deleted);
    }
}
