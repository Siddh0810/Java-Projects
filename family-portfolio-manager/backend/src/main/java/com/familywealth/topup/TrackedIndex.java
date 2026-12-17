package com.familywealth.topup;

/**
 * Indices an index fund can be judged by directly. Any other index works through an ETF that tracks it (e.g. an
 * ETF on Nifty Next 50), so this list only needs the indices with a reliable direct quote.
 */
public enum TrackedIndex {
    NIFTY_50("Nifty 50", "NSEI.INDX"),
    SENSEX("BSE Sensex", "BSESN.INDX"),
    NIFTY_BANK("Nifty Bank", "NSEBANK.INDX");

    public final String label;
    /** The quote provider's symbol for the index. */
    public final String symbol;

    TrackedIndex(String label, String symbol) {
        this.label = label;
        this.symbol = symbol;
    }
}
