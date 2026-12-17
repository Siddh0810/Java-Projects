package com.familywealth.marketdata;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;

/**
 * Today's delayed quotes for indices and exchange-traded securities, for features that look at the market during the
 * day. Implementations never invent a value: a symbol with no quote is simply missing from the result.
 */
public interface IntradayQuotes {

    /** A quote as the provider reported it. {@code changePct} is against the previous close; {@code at} is the quote time. */
    record Quote(String symbol, BigDecimal last, BigDecimal previousClose, BigDecimal changePct, Instant at) {}

    /** True when a quote source is set up (otherwise every symbol is missing). */
    boolean configured();

    /** Why quotes are unavailable, for showing to the user; null when configured. */
    String problem();

    /** The provider symbol for an exchange-traded instrument (e.g. JUNIORBEES.NSE), if it has one. */
    java.util.Optional<String> symbolOf(com.familywealth.instrument.Instrument instrument);

    /** Quotes by provider symbol (e.g. NSEI.INDX, JUNIORBEES.NSE). Symbols without a quote are left out. */
    Map<String, Quote> quotes(Collection<String> symbols);
}
