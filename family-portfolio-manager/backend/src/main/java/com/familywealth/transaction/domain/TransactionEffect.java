package com.familywealth.transaction.domain;

/** How a transaction type affects a position when the ledger is replayed. */
public enum TransactionEffect {
    /** Creates a new acquisition lot at cost = gross + charges + taxes. */
    ACQUIRE,
    /** Consumes lots (FIFO) and realizes P&L; proceeds = gross - charges - taxes. */
    DISPOSE,
    /** Disposes the entire remaining position. */
    DISPOSE_ALL,
    /** Cash income on the instrument (dividend / IDCW payout). */
    INCOME,
    /** Income immediately reinvested into new units (IDCW reinvestment). */
    INCOME_REINVEST,
    /** Standalone charge/fee/tax on the instrument; expensed, not capitalized. */
    EXPENSE,
    /** Quantity multiplied by ratio_to/ratio_from; cost unchanged. */
    SPLIT,
    /** Zero-cost lot added (quantity given or derived from ratio). */
    BONUS,
    /** Linked movement of lots (with cost and acquisition dates) to another position. */
    LINKED_MOVE,
    /** Signed quantity adjustment. */
    ADJUSTMENT,
    /** Account-level cash movement with no instrument (deposit, withdrawal...). */
    CASH
}
