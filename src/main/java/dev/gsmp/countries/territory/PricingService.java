package dev.gsmp.countries.territory;

import dev.gsmp.countries.config.CountriesConfig;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Pure pricing. All results are BigDecimal rounded HALF_EVEN to 2 places (the gateway re-rounds to the provider). */
public final class PricingService
{
    /** Result of resizing: a positive charge, or a refund, or nothing. */
    public record Quote(@NotNull BigDecimal charge, @NotNull BigDecimal refund, long addedArea, long removedArea)
    {
        public boolean isFree()
        {
            return charge.signum() == 0 && refund.signum() == 0;
        }
    }

    private final CountriesConfig config;

    public PricingService(@NotNull CountriesConfig config)
    {
        this.config = config;
    }

    public @NotNull BigDecimal foundingCost()
    {
        return round(config.founding().cost());
    }

    /**
     * Price to grow a country by {@code added} blocks. With progressive pricing the per-block multiplier is
     * {@code 1 + (max-1) * fill} where fill is the country's fill ratio at the midpoint of the growth.
     */
    public @NotNull BigDecimal expansionPrice(long currentTotalArea, long added, long maxTotalArea)
    {
        if (added <= 0) return BigDecimal.ZERO.setScale(2);
        BigDecimal base = config.expansion().pricePerBlock().multiply(BigDecimal.valueOf(added));
        if (!config.expansion().progressive() || maxTotalArea <= 0) return round(base);
        BigDecimal mid = BigDecimal.valueOf(currentTotalArea).add(BigDecimal.valueOf(added).divide(BigDecimal.valueOf(2), 6, RoundingMode.HALF_EVEN));
        BigDecimal fill = mid.divide(BigDecimal.valueOf(maxTotalArea), 6, RoundingMode.HALF_EVEN).min(BigDecimal.ONE).max(BigDecimal.ZERO);
        BigDecimal multiplier = BigDecimal.ONE.add(config.expansion().maxMultiplier().subtract(BigDecimal.ONE).multiply(fill));
        return round(base.multiply(multiplier));
    }

    /** Refund for removing {@code removed} blocks: ratio of the base (non-progressive) price. */
    public @NotNull BigDecimal shrinkRefund(long removed)
    {
        if (removed <= 0) return BigDecimal.ZERO.setScale(2);
        return round(config.shrinkRefundRatio().multiply(config.expansion().pricePerBlock()).multiply(BigDecimal.valueOf(removed)));
    }

    /** Exclave: base fee + price-per-block * area * multiplier. */
    public @NotNull BigDecimal exclavePrice(long area)
    {
        CountriesConfig.Exclaves e = config.exclaves();
        return round(e.baseFee().add(e.pricePerBlock().multiply(BigDecimal.valueOf(area)).multiply(e.priceMultiplier())));
    }

    /**
     * Moving or resizing one claim is priced as the net change in area: growth is an expansion, shrinkage a refund.
     */
    public @NotNull Quote quoteResize(long currentTotalArea, long oldClaimArea, long newClaimArea, long maxTotalArea)
    {
        long net = newClaimArea - oldClaimArea;
        if (net > 0) return new Quote(expansionPrice(currentTotalArea, net, maxTotalArea), BigDecimal.ZERO.setScale(2), net, 0);
        if (net < 0) return new Quote(BigDecimal.ZERO.setScale(2), shrinkRefund(-net), 0, -net);
        return new Quote(BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2), 0, 0);
    }

    public @NotNull BigDecimal disbandRefund(@NotNull BigDecimal netSpent)
    {
        return round(netSpent.multiply(config.disbandRefundRatio()));
    }

    private static BigDecimal round(BigDecimal v)
    {
        return v.setScale(2, RoundingMode.HALF_EVEN);
    }
}
