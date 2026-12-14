package dev.gsmp.countries.economy;

/** Ledger row state machine. PENDING → COMMITTED | REFUNDED | REFUND_FAILED; REFUND_FAILED → REFUNDED | RESOLVED. */
public enum LedgerStatus
{
    PENDING, COMMITTED, REFUNDED, REFUND_FAILED, RESOLVED;

    public boolean canTransitionTo(LedgerStatus next)
    {
        return switch (this)
        {
            case PENDING -> next == COMMITTED || next == REFUNDED || next == REFUND_FAILED;
            case REFUND_FAILED -> next == REFUNDED || next == RESOLVED;
            case COMMITTED, REFUNDED, RESOLVED -> false;
        };
    }

    public boolean isTerminal()
    {
        return this == COMMITTED || this == REFUNDED || this == RESOLVED;
    }
}
