package dev.gsmp.countries.territory;

import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.geometry.ProtectedZone;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.model.ClaimKind;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryClaim;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.function.Predicate;

/**
 * All territory rules in one place. Pure logic: it reads the world only through {@link TerritoryView} and the zone
 * table in the config, so each rule can be unit tested. Rules return the first failure with the numbers involved.
 */
public final class TerritoryValidator
{
    private final CountriesConfig config;
    private final TerritoryView view;

    public TerritoryValidator(@NotNull CountriesConfig config, @NotNull TerritoryView view)
    {
        this.config = config;
        this.view = view;
    }

    // ------------------------------------------------------------------ founding

    /**
     * @param ownedCountries how many countries the player already owns
     * @param nameTaken      case-insensitive uniqueness check
     */
    public @NotNull Optional<Failure> validateFounding(@NotNull Actor actor, @NotNull String worldKey, @NotNull String environment,
                                                       @NotNull Rect rect, @NotNull String name, int ownedCountries,
                                                       @NotNull Predicate<String> nameTaken)
    {
        if (ownedCountries >= config.country().maxPerPlayer())
        {
            return fail("err.max-per-player", "limit", String.valueOf(config.country().maxPerPlayer()));
        }
        if (!config.country().nameRegex().matcher(name).matches())
        {
            return fail("err.name-invalid", "name", name);
        }
        if (nameTaken.test(name))
        {
            return fail("err.name-taken", "name", name);
        }
        if (!config.isWorldAllowed(worldKey))
        {
            return fail("err.world-disabled", "world", worldKey);
        }
        // size: founding squares obey the side limits
        Optional<Failure> size = sideLimits(actor, rect, config.limits().minSideLength(), actor.limits().maxSideLength());
        if (size.isPresent()) return size;
        if (rect.area() > actor.limits().maxTotalArea() && !actor.bypassLimits())
        {
            return fail("err.area-limit", "area", Fmt.num(rect.area()), "limit", Fmt.num(actor.limits().maxTotalArea()));
        }
        if (rect.width() > config.founding().maxInitialSize() && !actor.bypassLimits())
        {
            return fail("err.founding-size", "size", String.valueOf(rect.width()), "limit", String.valueOf(config.founding().maxInitialSize()));
        }
        Optional<Failure> overlap = overlap(rect, worldKey, null, null);
        if (overlap.isPresent()) return overlap;
        Optional<Failure> zone = zone(actor, worldKey, environment, rect, null);
        if (zone.isPresent()) return zone;
        return foundingDistance(actor, worldKey, rect);
    }

    private Optional<Failure> foundingDistance(Actor actor, String worldKey, Rect rect)
    {
        if (actor.bypassDistance()) return Optional.empty();
        int min = config.founding().minDistance();
        for (ClaimRef other : view.claimsIn(worldKey))
        {
            if (other.admin() && config.founding().ignoreAdminClaims()) continue;
            double d = rect.edgeDistance(other.rect(), config.founding().metric());
            if (d < min)
            {
                return fail("err.too-close", "country", other.label(), "distance", Fmt.dist(d), "required", String.valueOf(min));
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ resize / expand / shrink / move

    /** Validates changing {@code claim} to {@code newRect}. Shrinking is mostly always allowed. */
    public @NotNull Optional<Failure> validateResize(@NotNull Actor actor, @NotNull String environment, @NotNull Country country,
                                                     @NotNull CountryClaim claim, @NotNull Rect newRect)
    {
        long oldArea = claim.rect().area();
        long newArea = newRect.area();
        boolean grows = newArea > oldArea;
        boolean wider = newRect.width() > claim.rect().width() || newRect.depth() > claim.rect().depth();
        if (!config.isWorldAllowed(claim.worldKey()))
        {
            return fail("err.world-disabled", "world", claim.worldKey());
        }
        if (claim.overLimit() && (grows || wider))
        {
            return fail("err.over-limit");
        }
        int minSide = claim.kind() == ClaimKind.MAIN ? actor.limits().minSideLength() : config.exclaves().minSideLength();
        Optional<Failure> sides = sideLimits(actor, newRect, minSide, (grows || wider) ? actor.limits().maxSideLength() : Integer.MAX_VALUE);
        if (sides.isPresent()) return sides;
        if (grows && !actor.bypassLimits())
        {
            long total = country.totalArea() - oldArea + newArea;
            if (total > actor.limits().maxTotalArea())
            {
                return fail("err.area-limit", "area", Fmt.num(total), "limit", Fmt.num(actor.limits().maxTotalArea()));
            }
            if (claim.kind() == ClaimKind.EXCLAVE && newArea > actor.limits().maxExclaveArea())
            {
                return fail("err.exclave-area", "area", Fmt.num(newArea), "limit", Fmt.num(actor.limits().maxExclaveArea()));
            }
        }
        Optional<Failure> overlap = overlap(newRect, claim.worldKey(), claim.claimId(), country.id());
        if (overlap.isPresent()) return overlap;
        for (CountryClaim own : country.claims())
        {
            if (own.claimId() != claim.claimId() && own.worldKey().equals(claim.worldKey()) && own.rect().intersects(newRect))
            {
                return fail("err.overlap", "owner", country.name());
            }
        }
        // zones: may not grow into one; an imported claim already inside may only shrink
        if (!actor.bypassZones())
        {
            ProtectedZone z = config.zones().zoneFor(claim.worldKey(), environment);
            if (z != null && newRect.intersectsProtectedZone(z))
            {
                boolean alreadyInside = claim.rect().intersectsProtectedZone(z);
                if (!alreadyInside || !claim.rect().contains(newRect))
                {
                    return fail("err.zone", "radius", String.valueOf(z.radius()));
                }
            }
        }
        if (grows) return buffer(actor, claim.worldKey(), newRect, country.id());
        return Optional.empty();
    }

    // ------------------------------------------------------------------ exclaves

    public @NotNull Result<ExclavePlan> validateExclave(@NotNull Actor actor, @NotNull String environment, @NotNull Country country,
                                                        @NotNull String worldKey, @NotNull Rect rect)
    {
        if (!config.isWorldAllowed(worldKey)) return Result.fail(Failure.of("err.world-disabled", "world", worldKey));
        CountryClaim main = country.main().orElse(null);
        if (main == null) return Result.fail(Failure.of("err.no-country"));
        if (!worldKey.equals(main.worldKey()) && !config.exclaves().allowOtherWorlds())
        {
            return Result.fail(Failure.of("err.exclave-world"));
        }
        // merge when the chosen area touches or overlaps an own claim and the union stays a rectangle
        CountryClaim mergeTarget = null;
        Rect merged = null;
        for (CountryClaim own : country.claims())
        {
            if (!own.worldKey().equals(worldKey)) continue;
            if (!(own.rect().intersects(rect) || own.rect().isAdjacent(rect))) continue;
            Rect union = own.rect().unionIfRectangle(rect);
            if (union != null)
            {
                mergeTarget = own;
                merged = union;
                break;
            }
            if (own.rect().intersects(rect)) return Result.fail(Failure.of("err.overlap", "owner", country.name()));
        }
        Rect result = merged != null ? merged : rect;
        long added = merged != null ? merged.area() - mergeTarget.rect().area() : rect.area();
        if (merged != null && added <= 0) return Result.fail(Failure.of("err.exclave-nothing-new"));

        if (mergeTarget == null)
        {
            if (!actor.bypassLimits() && country.exclaves().size() >= actor.limits().maxExclaves())
            {
                return Result.fail(Failure.of("err.max-exclaves", "count", String.valueOf(country.exclaves().size()), "limit", String.valueOf(actor.limits().maxExclaves())));
            }
            Optional<Failure> sides = sideLimits(actor, result, config.exclaves().minSideLength(), actor.limits().maxSideLength());
            if (sides.isPresent()) return Result.fail(sides.get());
            if (!actor.bypassLimits() && result.area() > actor.limits().maxExclaveArea())
            {
                return Result.fail(Failure.of("err.exclave-area", "area", Fmt.num(result.area()), "limit", Fmt.num(actor.limits().maxExclaveArea())));
            }
        }
        else
        {
            int minSide = mergeTarget.kind() == ClaimKind.MAIN ? actor.limits().minSideLength() : config.exclaves().minSideLength();
            Optional<Failure> sides = sideLimits(actor, result, minSide, actor.limits().maxSideLength());
            if (sides.isPresent()) return Result.fail(sides.get());
            if (mergeTarget.overLimit()) return Result.fail(Failure.of("err.over-limit"));
            if (!actor.bypassLimits() && mergeTarget.kind() == ClaimKind.EXCLAVE && result.area() > actor.limits().maxExclaveArea())
            {
                return Result.fail(Failure.of("err.exclave-area", "area", Fmt.num(result.area()), "limit", Fmt.num(actor.limits().maxExclaveArea())));
            }
        }
        long total = country.totalArea() + added;
        if (!actor.bypassLimits() && total > actor.limits().maxTotalArea())
        {
            return Result.fail(Failure.of("err.area-limit", "area", Fmt.num(total), "limit", Fmt.num(actor.limits().maxTotalArea())));
        }
        int maxDist = config.exclaves().maxDistanceFromCapital();
        if (maxDist > 0 && worldKey.equals(main.worldKey()) && !actor.bypassLimits())
        {
            double d = rect.edgeDistance(main.rect(), dev.gsmp.countries.geometry.DistanceMetric.EUCLIDEAN);
            if (d > maxDist)
            {
                return Result.fail(Failure.of("err.exclave-distance", "distance", Fmt.dist(d), "limit", String.valueOf(maxDist)));
            }
        }
        // the whole result must be free of foreign claims; own claims are only allowed to be the merge target
        Optional<Failure> overlap = overlap(result, worldKey, mergeTarget != null ? mergeTarget.claimId() : null, country.id());
        if (overlap.isPresent()) return Result.fail(overlap.get());
        for (CountryClaim own : country.claims())
        {
            if (mergeTarget != null && own.claimId() == mergeTarget.claimId()) continue;
            if (own.worldKey().equals(worldKey) && own.rect().intersects(result))
            {
                return Result.fail(Failure.of("err.overlap", "owner", country.name()));
            }
        }
        Optional<Failure> zone = zone(actor, worldKey, environment, rect, null);
        if (zone.isPresent()) return Result.fail(zone.get());
        Optional<Failure> buf = buffer(actor, worldKey, result, country.id());
        if (buf.isPresent()) return Result.fail(buf.get());
        return Result.ok(new ExclavePlan(rect, result, mergeTarget, added));
    }

    // ------------------------------------------------------------------ shared rules

    private Optional<Failure> sideLimits(Actor actor, Rect rect, int minSide, int maxSide)
    {
        if (actor.bypassLimits()) return Optional.empty();
        int shortSide = Math.min(rect.width(), rect.depth());
        int longSide = Math.max(rect.width(), rect.depth());
        if (shortSide < minSide) return fail("err.side-min", "side", String.valueOf(shortSide), "limit", String.valueOf(minSide));
        if (longSide > maxSide) return fail("err.side-max", "side", String.valueOf(longSide), "limit", String.valueOf(maxSide));
        return Optional.empty();
    }

    private Optional<Failure> zone(Actor actor, String worldKey, String environment, Rect rect, @Nullable Void unused)
    {
        if (actor.bypassZones()) return Optional.empty();
        ProtectedZone z = config.zones().zoneFor(worldKey, environment);
        if (z != null && rect.intersectsProtectedZone(z)) return fail("err.zone", "radius", String.valueOf(z.radius()));
        return Optional.empty();
    }

    /** No overlap with any other claim or reservation. {@code ignoreId} (the claim being changed) is skipped. */
    private Optional<Failure> overlap(Rect rect, String worldKey, @Nullable Long ignoreId, @Nullable Long ownCountryId)
    {
        for (ClaimRef other : view.claimsIn(worldKey))
        {
            if (ignoreId != null && other.id() == ignoreId) continue;
            if (other.rect().intersects(rect))
            {
                // an own country's claims are handled by the caller (merge rules)
                if (ownCountryId != null && ownCountryId.equals(other.countryId())) continue;
                return fail("err.overlap", "owner", other.label());
            }
        }
        return Optional.empty();
    }

    /** Keeps {@code expansion.border-buffer} blocks to other countries' claims (admin claims only need no overlap). */
    private Optional<Failure> buffer(Actor actor, String worldKey, Rect rect, long ownCountryId)
    {
        if (actor.bypassDistance()) return Optional.empty();
        int min = config.expansion().borderBuffer();
        for (ClaimRef other : view.claimsIn(worldKey))
        {
            if (other.admin()) continue;
            if (other.countryId() != null && other.countryId() == ownCountryId) continue;
            double d = rect.edgeDistance(other.rect(), config.founding().metric());
            if (d < min)
            {
                return fail("err.too-close", "country", other.label(), "distance", Fmt.dist(d), "required", String.valueOf(min));
            }
        }
        return Optional.empty();
    }

    private static Optional<Failure> fail(String key, String... kv)
    {
        return Optional.of(Failure.of(key, kv));
    }
}
