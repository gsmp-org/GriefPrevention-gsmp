package dev.gsmp.countries.territory;

import dev.gsmp.countries.config.CountriesConfig;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/** Who is asking: identity, the limits that apply to them and which bypass permissions they hold. */
public record Actor(@NotNull UUID id, @NotNull CountriesConfig.Limits limits, boolean bypassZones, boolean bypassDistance,
                    boolean bypassLimits)
{
}
