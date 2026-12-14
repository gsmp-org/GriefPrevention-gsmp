package dev.gsmp.countries.storage;

import java.util.function.BooleanSupplier;

/** Debug guard that rejects JDBC calls made on the primary server thread. */
public final class ThreadGuard
{
    private final boolean enabled;
    private final BooleanSupplier isPrimaryThread;

    public ThreadGuard(boolean enabled, BooleanSupplier isPrimaryThread)
    {
        this.enabled = enabled;
        this.isPrimaryThread = isPrimaryThread;
    }

    public void check()
    {
        if (enabled && isPrimaryThread.getAsBoolean())
        {
            throw new IllegalStateException("JDBC call on the primary thread");
        }
    }
}
