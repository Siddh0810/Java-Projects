package com.familywealth.transaction.domain;

public enum TransactionStatus {
    /** Participates in holdings and P&L. */
    ACTIVE,
    /** Replaced by a correction; kept for audit, ignored by the engine. */
    SUPERSEDED,
    /** Deleted/reversed by a user; kept for audit, ignored by the engine. */
    REVERSED
}
