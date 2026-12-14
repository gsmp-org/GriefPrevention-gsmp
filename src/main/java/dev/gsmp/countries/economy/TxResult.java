package dev.gsmp.countries.economy;

import dev.gsmp.countries.territory.Failure;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;

public record TxResult(@NotNull Outcome outcome, @Nullable Failure failure, @NotNull BigDecimal amount, @Nullable String ledgerId,
                       @NotNull String detail)
{
    public enum Outcome
    {
        /** Done: money moved (or price was zero) and the change is applied. */
        COMMITTED,
        /** A rule said no before any money moved. */
        REJECTED,
        /** The player already has an operation in flight. */
        BUSY,
        /** Price > 0 but no economy provider. */
        NO_ECONOMY,
        INSUFFICIENT_FUNDS,
        /** Something failed after the withdrawal; the money was given back. */
        FAILED_REFUNDED,
        /** Something failed and the refund also failed: needs admin attention (ledger REFUND_FAILED). */
        FAILED_REFUND_FAILED,
        /** Nothing could be done and no money moved (ledger or provider error). */
        FAILED
    }

    public boolean ok()
    {
        return outcome == Outcome.COMMITTED;
    }

    static TxResult of(Outcome o, BigDecimal amount, String ledgerId, String detail)
    {
        return new TxResult(o, null, amount, ledgerId, detail);
    }
}
