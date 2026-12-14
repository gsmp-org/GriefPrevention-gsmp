package dev.gsmp.countries.gp;

import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.Role;
import dev.gsmp.countries.territory.ClaimRef;
import dev.gsmp.countries.territory.TerritoryView;
import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.ClaimPermission;
import me.ryanhamshire.GriefPrevention.CreateClaimResult;
import me.ryanhamshire.GriefPrevention.DataStore;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongFunction;

/**
 * Everything that touches GriefPrevention claims. Main thread only. Worlds are identified by
 * {@link World#getKey()} (never by name).
 */
public final class GpBridge
{
    public enum Fail { OVERLAP, WORLD_BORDER, CANCELLED, MISSING_WORLD, NOT_FULL_HEIGHT }

    public record Created(@Nullable Claim claim, @Nullable Fail fail) {}

    private final GriefPrevention gp;
    private int bypass; // >0 while the bridge itself creates claims, so the plain-claim denial lets it through

    public GpBridge(@NotNull GriefPrevention gp)
    {
        this.gp = gp;
    }

    public DataStore store()
    {
        return gp.dataStore;
    }

    /** True while Countries is changing GP claims itself. */
    public boolean isBridgeActive()
    {
        return bypass > 0;
    }

    public static @NotNull String worldKey(@NotNull World world)
    {
        // World implements Keyed on Paper; Spigot-only servers get the vanilla default namespace
        if (world instanceof org.bukkit.Keyed keyed) return keyed.getKey().toString();
        return "minecraft:" + world.getName().toLowerCase(java.util.Locale.ROOT);
    }

    public @Nullable World world(@NotNull String key)
    {
        for (World w : Bukkit.getWorlds()) if (worldKey(w).equals(key)) return w;
        return null;
    }

    /** NORMAL, NETHER or THE_END (custom environments count as NORMAL). */
    public static @NotNull String environment(@NotNull World world)
    {
        return switch (world.getEnvironment())
        {
            case NETHER -> "NETHER";
            case THE_END -> "THE_END";
            default -> "NORMAL";
        };
    }

    public static @NotNull Rect rectOf(@NotNull Claim claim)
    {
        Location a = claim.getLesserBoundaryCorner();
        Location b = claim.getGreaterBoundaryCorner();
        return Rect.ofCorners(a.getBlockX(), a.getBlockZ(), b.getBlockX(), b.getBlockZ());
    }

    public static @NotNull String worldKeyOf(@NotNull Claim claim)
    {
        return worldKey(claim.getLesserBoundaryCorner().getWorld());
    }

    // ------------------------------------------------------------------ claims

    public @NotNull Created createFullHeight(@NotNull World world, @NotNull Rect rect, @NotNull UUID owner, @Nullable Player creator)
    {
        bypass++;
        try
        {
            CreateClaimResult r = gp.dataStore.createClaim(world, rect.minX(), rect.maxX(), world.getMinHeight(), world.getMaxHeight() - 1,
                    rect.minZ(), rect.maxZ(), owner, null, null, creator);
            if (!r.succeeded || r.claim == null)
            {
                if (r.claim != null) return new Created(null, Fail.OVERLAP);
                return new Created(null, isInsideBorder(world, rect) ? Fail.CANCELLED : Fail.WORLD_BORDER);
            }
            if (r.claim.getLesserBoundaryCorner().getBlockY() != world.getMinHeight())
            {
                // a configured minimum claim Y above the world floor would break "full height": undo
                gp.dataStore.deleteClaim(r.claim);
                return new Created(null, Fail.NOT_FULL_HEIGHT);
            }
            return new Created(r.claim, null);
        }
        finally
        {
            bypass--;
        }
    }

    private static boolean isInsideBorder(World world, Rect rect)
    {
        return world.getWorldBorder().isInside(new Location(world, rect.minX(), 64, rect.minZ()))
                && world.getWorldBorder().isInside(new Location(world, rect.maxX(), 64, rect.maxZ()));
    }

    /** Resizes a country claim, keeping it full height. */
    public @NotNull Created resizeFullHeight(@NotNull Claim claim, @NotNull Rect rect, @Nullable Player resizer)
    {
        World world = claim.getLesserBoundaryCorner().getWorld();
        bypass++;
        try
        {
            CreateClaimResult r = gp.dataStore.resizeClaim(claim, rect.minX(), rect.maxX(), world.getMinHeight(), world.getMaxHeight() - 1,
                    rect.minZ(), rect.maxZ(), resizer);
            if (!r.succeeded || r.claim == null) return new Created(null, r.claim != null ? Fail.OVERLAP : Fail.WORLD_BORDER);
            return new Created(r.claim, null);
        }
        finally
        {
            bypass--;
        }
    }

    public void deleteClaim(@NotNull Claim claim)
    {
        bypass++;
        try
        {
            gp.dataStore.deleteClaim(claim);
        }
        finally
        {
            bypass--;
        }
    }

    public @Nullable Claim claim(long id)
    {
        return gp.dataStore.getClaim(id);
    }

    public @Nullable Claim claimAt(@NotNull Location location)
    {
        return gp.dataStore.getClaimAt(location, true, null);
    }

    public boolean transferOwner(@NotNull Claim claim, @NotNull UUID newOwner)
    {
        bypass++;
        try
        {
            return gp.dataStore.changeClaimOwner(claim, newOwner);
        }
        finally
        {
            bypass--;
        }
    }

    // ------------------------------------------------------------------ trust

    /** Maps country roles onto GP trust levels for one claim and saves it. */
    public void applyMembers(@NotNull Claim claim, @NotNull Country country, @NotNull ClaimPermission guestLevel)
    {
        // drop member entries that no longer exist, then (re)apply all
        ArrayList<String> builders = new ArrayList<>(), containers = new ArrayList<>(), accessors = new ArrayList<>(), managers = new ArrayList<>();
        claim.getPermissions(builders, containers, accessors, managers);
        for (List<String> group : List.of(builders, containers, accessors, managers))
        {
            for (String id : group)
            {
                try
                {
                    UUID u = UUID.fromString(id);
                    if (!country.members().containsKey(u)) claim.dropPermission(id);
                }
                catch (IllegalArgumentException ignored)
                {
                    // permission-node or "public" entries are not ours
                }
            }
        }
        for (Map.Entry<UUID, Role> e : country.members().entrySet())
        {
            if (e.getValue() == Role.OWNER) continue;
            ClaimPermission p = switch (e.getValue())
            {
                case OFFICER -> ClaimPermission.Manage;
                case CITIZEN -> ClaimPermission.Build;
                default -> guestLevel;
            };
            claim.setPermission(e.getKey().toString(), p);
        }
        gp.dataStore.saveClaim(claim);
    }

    public void setExplosions(@NotNull Claim claim, boolean allowed)
    {
        if (claim.areExplosivesAllowed != allowed)
        {
            claim.areExplosivesAllowed = allowed;
            gp.dataStore.saveClaim(claim);
        }
    }

    // ------------------------------------------------------------------ views

    /**
     * Territory as the validator sees it: every top-level claim of GP. {@code countryOfClaim} maps a claim id to its
     * country id and name (null for admin claims and unimported legacy claims).
     */
    public @NotNull TerritoryView view(@NotNull LongFunction<Country> countryOfClaim)
    {
        return worldKey ->
        {
            List<ClaimRef> out = new ArrayList<>();
            Collection<Claim> claims = gp.dataStore.getClaims();
            for (Claim c : claims)
            {
                if (c.parent != null || c.getLesserBoundaryCorner().getWorld() == null) continue;
                if (!worldKeyOf(c).equals(worldKey)) continue;
                Country country = countryOfClaim.apply(c.getID());
                boolean admin = c.isAdminClaim();
                String label = country != null ? country.name() : admin ? "an admin claim" : c.getOwnerName();
                out.add(new ClaimRef(c.getID(), country != null ? country.id() : null, admin, label, worldKey, rectOf(c), null));
            }
            return out;
        };
    }
}
