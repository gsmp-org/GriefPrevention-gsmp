package dev.gsmp.countries.economy;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;

public record EcoResult(boolean success, @Nullable BigDecimal balance, @NotNull String error)
{
    public static EcoResult ok(BigDecimal balance)
    {
        return new EcoResult(true, balance, "");
    }

    public static EcoResult fail(String error)
    {
        return new EcoResult(false, null, error == null ? "unknown" : error);
    }
}
