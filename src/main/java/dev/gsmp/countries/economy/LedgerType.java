package dev.gsmp.countries.economy;

public enum LedgerType
{
    FOUNDING(true), EXPANSION(true), EXCLAVE(true), CAP_UPGRADE(true),
    SHRINK_REFUND(false), DISBAND_REFUND(false), OVERFLOW_PAYOUT(false);

    private final boolean purchase;

    LedgerType(boolean purchase)
    {
        this.purchase = purchase;
    }

    /** Purchases withdraw money; the other types pay money out. */
    public boolean isPurchase()
    {
        return purchase;
    }
}
