package dev.gsmp.countries;

import dev.gsmp.countries.config.CountriesConfig;
import dev.gsmp.countries.geometry.Rect;
import dev.gsmp.countries.migration.GpImporter;
import dev.gsmp.countries.model.ClaimKind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ImportPlanTest
{
    private final CountriesConfig cfg = CountriesConfig.load(new HashMap<>());

    @Test
    void largestClaimBecomesMainOthersExclavesWhileLimitsAllow()
    {
        UUID a = UUID.randomUUID();
        List<GpImporter.Input> in = new ArrayList<>();
        in.add(new GpImporter.Input(1, a, "Alice", "minecraft:overworld", new Rect(0, 0, 9, 9)));        // 100
        in.add(new GpImporter.Input(2, a, "Alice", "minecraft:overworld", new Rect(1000, 0, 1099, 99))); // 10 000 -> main
        for (int i = 0; i < 6; i++) in.add(new GpImporter.Input(10 + i, a, "Alice", "minecraft:overworld", new Rect(i * 100, 500, i * 100 + 9, 509)));
        in.add(new GpImporter.Input(30, a, "Alice", "minecraft:the_nether", new Rect(0, 0, 4, 4)));     // other world
        List<GpImporter.Plan> plans = GpImporter.plan(in, cfg, n -> true);
        assertThat(plans).hasSize(1);
        var claims = plans.get(0).claims();
        assertThat(claims.get(0).claimId()).isEqualTo(2);
        assertThat(claims.get(0).kind()).isEqualTo(ClaimKind.MAIN);
        assertThat(claims.get(0).overLimit()).isFalse();
        long okExclaves = claims.stream().filter(c -> c.kind() == ClaimKind.EXCLAVE && !c.overLimit()).count();
        assertThat(okExclaves).isEqualTo(cfg.limits().maxExclaves());
        assertThat(claims.stream().filter(c -> c.claimId() == 30).findFirst().orElseThrow().overLimit()).isTrue();
        assertThat(claims).hasSize(in.size());
    }

    @Test
    void oversizedMainIsFlaggedAndNamesAreSanitisedAndUnique()
    {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        List<GpImporter.Input> in = List.of(
                new GpImporter.Input(1, a, "x", "minecraft:overworld", new Rect(0, 0, 299, 9)),
                new GpImporter.Input(2, b, "X!", "minecraft:overworld", new Rect(1000, 0, 1010, 10)));
        List<GpImporter.Plan> plans = GpImporter.plan(in, cfg, n -> !Set.of("x__").contains(n.toLowerCase()));
        assertThat(plans.get(0).claims().get(0).overLimit()).isTrue();
        assertThat(plans.get(0).name()).isEqualTo("x__2");
        assertThat(plans.get(1).name()).isEqualTo("X__3");
        for (var p : plans) assertThat(cfg.country().nameRegex().matcher(p.name()).matches()).isTrue();
    }

    @Test
    void longNamesAreCutBeforeTheSuffix()
    {
        String name = GpImporter.countryName("abcdefghijklmnopqrstuvwxyz", cfg, n -> !n.equals("abcdefghijklmnopqrstuvwx"));
        assertThat(name).isEqualTo("abcdefghijklmnopqrstuvw2").hasSize(24);
    }
}
