package com.familywealth.holdings.engine;

/** Raised when the ledger for a position is financially inconsistent (e.g. selling more than held). */
public class LedgerReplayException extends RuntimeException {
    private final long transactionId;
    private final String code;

    public LedgerReplayException(long transactionId, String code, String message) {
        super(message);
        this.transactionId = transactionId;
        this.code = code;
    }

    public long transactionId() { return transactionId; }
    public String code() { return code; }
}
