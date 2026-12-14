package dev.gsmp.countries.territory;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Either a value or a {@link Failure}. */
public record Result<T>(@Nullable T value, @Nullable Failure failure)
{
    public static <T> Result<T> ok(T value)
    {
        return new Result<>(value, null);
    }

    public static <T> Result<T> fail(@NotNull Failure failure)
    {
        return new Result<>(null, failure);
    }

    public boolean isOk()
    {
        return failure == null;
    }
}
