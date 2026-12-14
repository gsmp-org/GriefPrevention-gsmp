package dev.gsmp.countries;

import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.geometry.Direction;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.model.ClaimKind;
import dev.gsmp.countries.model.Country;
import dev.gsmp.countries.model.CountryClaim;
import dev.gsmp.countries.territory.Actor;
import dev.gsmp.countries.territory.ClaimRef;
import dev.gsmp.countries.territory.ExclavePlan;
import dev.gsmp.countries.territory.Failure;
import dev.gsmp.countries.territory.PricingService;
import dev.gsmp.countries.territory.Result;
import dev.gsmp.countries.territory.TerritoryValidator;
import dev.gsmp.countries.territory.TerritoryView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TerritoryTest
{
    static final String W = "minecraft:overworld";
    CountriesConfig cfg;
    List<ClaimRef> claims;
    TerritoryValidator v;
    Actor actor;

    @BeforeEach
    void setUp()
    {
        cfg = CountriesConfig.load(new HashMap<>());
        claims = new ArrayList<>();
        TerritoryView view = world -> claims.stream().filter(c -> c.worldKey().equals(world)).toList();
        v = new TerritoryValidator(cfg, view);
        actor = new Actor(UUID.randomUUID(), cfg.limits(), false, false, false);
    }

    private ClaimRef other(long id, Long countryId, boolean admin, Rect r)
    {
        return new ClaimRef(id, countryId, admin, admin ? "admin claim" : "Rivalia", W, r, null);
    }

    private Optional<Failure> found(Rect r, String name, int owned)
    {
        return v.validateFounding(actor, W, "NORMAL", r, name, owned, n -> n.equalsIgnoreCase("Taken"));
    }

    private Country country(Rect main)
    {
        Country c = new Country(1, "Mine", actor.id(), W, 0);
        c.claims().add(new CountryClaim(100, 1, ClaimKind.MAIN, W, main, false));
        claims.add(new ClaimRef(100, 1L, false, "Mine", W, main, null));
        return c;
    }

    // ---------------------------------------------------------------- founding

    @Test
    void foundingHappyPath()
    {
        assertThat(found(Rect.centered(1000, 1000, 21), "Atlantis", 0)).isEmpty();
    }

    @Test
    void foundingNameAndCountRules()
    {
        Rect r = Rect.centered(1000, 1000, 21);
        assertThat(found(r, "Atlantis", 1)).hasValueSatisfying(f -> assertThat(f.key()).isEqualTo("err.max-per-player"));
        assertThat(found(r, "ab", 0)).hasValueSatisfying(f -> assertThat(f.key()).isEqualTo("err.name-invalid"));
        assertThat(found(r, "bad name!", 0)).hasValueSatisfying(f -> assertThat(f.key()).isEqualTo("err.name-invalid"));
        assertThat(found(r, "TAKEN", 0)).hasValueSatisfying(f -> assertThat(f.key()).isEqualTo("err.name-taken"));
    }

    @Test
    void foundingWorldDisabled()
    {
        Map<String, Object> m = new HashMap<>();
        m.put("worlds.disabled", List.of(W));
        v = new TerritoryValidator(CountriesConfig.load(m), w -> List.of());
        assertThat(found(Rect.centered(1000, 1000, 21), "Atlantis", 0)).hasValueSatisfying(f -> assertThat(f.key()).isEqualTo("err.world-disabled"));
    }

    @Test
    void foundingMinDistanceEuclideanVsChebyshev()
    {
        claims.add(other(5, 9L, false, new Rect(0, 1000, 10, 1010)));
        // new rect gap: dx=150, dz=0 -> 150 < 200
        Rect near = new Rect(160, 1000, 180, 1020);
        Optional<Failure> f = found(near, "Atlantis", 0);
        assertThat(f).hasValueSatisfying(x ->
        {
            assertThat(x.key()).isEqualTo("err.too-close");
            assertThat(x.args()).containsEntry("country", "Rivalia").containsEntry("distance", "150").containsEntry("required", "200");
        });
        // exactly 200 away passes
        assertThat(found(new Rect(210, 1000, 230, 1020), "Atlantis", 0)).isEmpty();
        // diagonal gap 150/150: euclid 212 passes, chebyshev 150 fails
        claims.clear();
        claims.add(other(5, 9L, false, new Rect(0, 0, 10, 10)));
        Rect diag = new Rect(160, 160, 180, 180);
        assertThat(found(diag, "Atlantis", 0)).isEmpty();
        Map<String, Object> m = new HashMap<>();
        m.put("founding.distance-metric", "CHEBYSHEV");
        v = new TerritoryValidator(CountriesConfig.load(m), w -> claims);
        assertThat(found(diag, "Atlantis", 0)).hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.too-close"));
    }

    @Test
    void foundingAdminClaimsCountUnlessIgnored()
    {
        claims.add(other(5, null, true, new Rect(1000, 1000, 1010, 1010)));
        assertThat(found(new Rect(1050, 1000, 1070, 1020), "Atlantis", 0)).hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.too-close"));
        Map<String, Object> m = new HashMap<>();
        m.put("founding.ignore-admin-claims", true);
        v = new TerritoryValidator(CountriesConfig.load(m), w -> claims);
        assertThat(found(new Rect(1050, 1000, 1070, 1020), "Atlantis", 0)).isEmpty();
        // but overlap is never allowed
        assertThat(found(new Rect(1005, 1005, 1025, 1025), "Atlantis", 0)).hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.overlap"));
    }

    @Test
    void foundingZoneRule()
    {
        assertThat(found(Rect.centered(150, 0, 21), "Atlantis", 0)).hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.zone"));
        assertThat(found(Rect.centered(400, 0, 21), "Atlantis", 0)).isEmpty();
        actor = new Actor(actor.id(), cfg.limits(), true, false, false);
        assertThat(found(Rect.centered(150, 0, 21), "Atlantis", 0)).isEmpty();
    }

    @Test
    void foundingSizeLimits()
    {
        assertThat(found(Rect.centered(1000, 1000, 4), "Atlantis", 0)).hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.side-min"));
        assertThat(found(Rect.centered(1000, 1000, 301), "Atlantis", 0)).hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.side-max"));
        assertThat(found(Rect.centered(1000, 1000, 101), "Atlantis", 0)).hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.founding-size"));
    }

    // ---------------------------------------------------------------- resize

    @Test
    void expansionRespectsBufferAndOverlap()
    {
        Country c = country(new Rect(1000, 1000, 1020, 1020));
        claims.add(other(7, 9L, false, new Rect(1100, 1000, 1120, 1020)));
        CountryClaim main = c.main().orElseThrow();
        // grow east to x=1085: gap to rival = 15 >= 10 ok
        assertThat(v.validateResize(actor, "NORMAL", c, main, main.rect().expand(Direction.EAST, 65))).isEmpty();
        // grow east to x=1095: gap 5 < buffer 10
        assertThat(v.validateResize(actor, "NORMAL", c, main, main.rect().expand(Direction.EAST, 75)))
                .hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.too-close"));
        // overlap
        assertThat(v.validateResize(actor, "NORMAL", c, main, main.rect().expand(Direction.EAST, 105)))
                .hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.overlap"));
        // other direction is fine
        assertThat(v.validateResize(actor, "NORMAL", c, main, main.rect().expand(Direction.WEST, 50))).isEmpty();
    }

    @Test
    void expansionLimitsAndZone()
    {
        Country c = country(new Rect(1000, 1000, 1020, 1020));
        CountryClaim main = c.main().orElseThrow();
        assertThat(v.validateResize(actor, "NORMAL", c, main, main.rect().expand(Direction.EAST, 300)))
                .hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.side-max"));
        // total area: 250 x 250 = 62 500 > 40 000
        assertThat(v.validateResize(actor, "NORMAL", c, main, new Rect(1000, 1000, 1249, 1249)))
                .hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.area-limit")
                        .describedAs("%s", x.args()));
        // zone: grow west into the spawn circle
        Country z = new Country(2, "Zed", UUID.randomUUID(), W, 0);
        CountryClaim zm = new CountryClaim(200, 2, ClaimKind.MAIN, W, new Rect(250, 0, 270, 20), false);
        z.claims().add(zm);
        assertThat(v.validateResize(actor, "NORMAL", z, zm, zm.rect().expand(Direction.WEST, 60)))
                .hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.zone"));
    }

    @Test
    void importedClaimInsideZoneMayOnlyShrinkAndOverLimitCannotGrow()
    {
        Country c = new Country(3, "Old", actor.id(), W, 0);
        CountryClaim inside = new CountryClaim(300, 3, ClaimKind.MAIN, W, new Rect(100, 0, 140, 40), false);
        c.claims().add(inside);
        assertThat(v.validateResize(actor, "NORMAL", c, inside, inside.rect().expand(Direction.ALL, 1)))
                .hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.zone"));
        assertThat(v.validateResize(actor, "NORMAL", c, inside, inside.rect().expand(Direction.ALL, -3))).isEmpty();
        CountryClaim big = new CountryClaim(301, 3, ClaimKind.EXCLAVE, W, new Rect(2000, 2000, 2400, 2400), true);
        c.claims().add(big);
        assertThat(v.validateResize(actor, "NORMAL", c, big, big.rect().expand(Direction.EAST, 1)))
                .hasValueSatisfying(x -> assertThat(x.key()).isEqualTo("err.over-limit"));
        assertThat(v.validateResize(actor, "NORMAL", c, big, big.rect().expand(Direction.EAST, -50))).isEmpty();
    }

    @Test
    void bypassLimitsAllowsBigGrowth()
    {
        Country c = country(new Rect(1000, 1000, 1020, 1020));
        CountryClaim main = c.main().orElseThrow();
        Actor admin = new Actor(actor.id(), cfg.limits(), true, true, true);
        assertThat(v.validateResize(admin, "NORMAL", c, main, new Rect(1000, 1000, 1500, 1500))).isEmpty();
    }

    // ---------------------------------------------------------------- exclaves

    private Result<ExclavePlan> exclave(Country c, Rect r)
    {
        return v.validateExclave(actor, "NORMAL", c, W, r);
    }

    @Test
    void exclaveDetachedAndMergedWhenRectangle()
    {
        Country c = country(new Rect(1000, 1000, 1020, 1020));
        Result<ExclavePlan> far = exclave(c, new Rect(2000, 2000, 2000, 2000));
        assertThat(far.isOk()).as("1x1 column allowed").isTrue();
        assertThat(far.value().mergeTarget()).isNull();
        assertThat(far.value().addedArea()).isEqualTo(1);

        // adjacent with the same Z range -> merged into the main claim
        Result<ExclavePlan> merge = exclave(c, new Rect(1021, 1000, 1030, 1020));
        assertThat(merge.isOk()).isTrue();
        assertThat(merge.value().mergeTarget()).isNotNull();
        assertThat(merge.value().resultRect()).isEqualTo(new Rect(1000, 1000, 1030, 1020));
        assertThat(merge.value().addedArea()).isEqualTo(10 * 21);

        // adjacent but union is an L-shape -> stays a separate exclave
        Result<ExclavePlan> l = exclave(c, new Rect(1021, 1000, 1030, 1005));
        assertThat(l.isOk()).isTrue();
        assertThat(l.value().mergeTarget()).isNull();

        // overlapping own claim with L union is rejected
        Result<ExclavePlan> bad = exclave(c, new Rect(1010, 1010, 1040, 1040));
        assertThat(bad.isOk()).isFalse();
        assertThat(bad.failure().key()).isEqualTo("err.overlap");
    }

    @Test
    void exclaveLimits()
    {
        Country c = country(new Rect(1000, 1000, 1020, 1020));
        assertThat(exclave(c, new Rect(2000, 2000, 2060, 2060)).failure().key()).isEqualTo("err.exclave-area"); // 61*61 = 3721 > 2500
        for (int i = 0; i < 5; i++)
        {
            CountryClaim e = new CountryClaim(500 + i, 1, ClaimKind.EXCLAVE, W, new Rect(3000 + i * 100, 3000, 3010 + i * 100, 3010), false);
            c.claims().add(e);
            claims.add(new ClaimRef(e.claimId(), 1L, false, "Mine", W, e.rect(), null));
        }
        assertThat(exclave(c, new Rect(2000, 2000, 2005, 2005)).failure().key()).isEqualTo("err.max-exclaves");
    }

    @Test
    void exclaveWorldZoneBufferAndDistance()
    {
        Country c = country(new Rect(1000, 1000, 1020, 1020));
        assertThat(v.validateExclave(actor, "NORMAL", c, "minecraft:the_nether", new Rect(2000, 2000, 2005, 2005)).failure().key()).isEqualTo("err.exclave-world");
        assertThat(exclave(c, new Rect(100, 0, 110, 10)).failure().key()).isEqualTo("err.zone");
        claims.add(other(8, 9L, false, new Rect(2010, 2000, 2020, 2010)));
        assertThat(exclave(c, new Rect(2000, 2000, 2005, 2005)).failure().key()).isEqualTo("err.too-close");
        Map<String, Object> m = new HashMap<>();
        m.put("exclaves.max-distance-from-capital", 500);
        v = new TerritoryValidator(CountriesConfig.load(m), w -> claims);
        assertThat(exclave(c, new Rect(1900, 1900, 1905, 1905)).failure().key()).isEqualTo("err.exclave-distance");
        assertThat(exclave(c, new Rect(1300, 1000, 1305, 1005)).isOk()).isTrue();
    }

    // ---------------------------------------------------------------- pricing

    @Test
    void pricing()
    {
        PricingService p = new PricingService(cfg);
        assertThat(p.foundingCost()).isEqualByComparingTo("500.00");
        // flat: no progression at 0 fill
        Map<String, Object> flat = new HashMap<>();
        flat.put("expansion.progressive.enabled", false);
        PricingService pf = new PricingService(CountriesConfig.load(flat));
        assertThat(pf.expansionPrice(5000, 100, 40_000)).isEqualByComparingTo("100.00");
        // progressive: country full -> multiplier 2.0 at the midpoint of the last blocks
        assertThat(p.expansionPrice(39_900, 200, 40_000)).isGreaterThan(new BigDecimal("399.00")).isLessThanOrEqualTo(new BigDecimal("400.00"));
        // empty country: ~1x
        assertThat(p.expansionPrice(0, 100, 40_000)).isEqualByComparingTo("100.12");
        // monotonic
        assertThat(p.expansionPrice(20_000, 100, 40_000)).isGreaterThan(p.expansionPrice(1_000, 100, 40_000));
        // exclave: 100 + 2.0 * 50 * 1.5
        assertThat(p.exclavePrice(50)).isEqualByComparingTo("250.00");
        // shrink refunds half of the base price
        assertThat(p.shrinkRefund(100)).isEqualByComparingTo("50.00");
        assertThat(p.disbandRefund(new BigDecimal("1000"))).isEqualByComparingTo("0.00");
        Map<String, Object> d = new HashMap<>();
        d.put("disband.refund-ratio", 0.25);
        assertThat(new PricingService(CountriesConfig.load(d)).disbandRefund(new BigDecimal("1000"))).isEqualByComparingTo("250.00");
    }

    @Test
    void moveIsPricedAsNetChange()
    {
        PricingService p = new PricingService(cfg);
        // old 21x21 -> new 21x31 moved: net +210
        PricingService.Quote grow = p.quoteResize(441, 441, 651, 40_000);
        assertThat(grow.addedArea()).isEqualTo(210);
        assertThat(grow.charge().signum()).isPositive();
        assertThat(grow.refund().signum()).isZero();
        PricingService.Quote shrink = p.quoteResize(651, 651, 441, 40_000);
        assertThat(shrink.refund()).isEqualByComparingTo("105.00");
        assertThat(shrink.charge().signum()).isZero();
        assertThat(p.quoteResize(441, 441, 441, 40_000).isFree()).isTrue();
    }
}
