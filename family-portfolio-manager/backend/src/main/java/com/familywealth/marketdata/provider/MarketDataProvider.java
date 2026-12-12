package com.familywealth.marketdata.provider;

import com.familywealth.instrument.Instrument;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * A source of prices and/or exchange rates. Everything downstream (valuation, snapshots,
 * analytics) reads normalized {@code market_prices} rows and never depends on a specific provider,
 * so providers can be added, replaced or reordered without touching business logic.
 */
public interface MarketDataProvider {

    /** Stable code stored on every price row, e.g. AMFI, EODHD. */
    String code();

    ProviderStatus status();

    /** Whether this provider can price the instrument at all (asset type, exchange, identifiers). */
    boolean supports(Instrument instrument);

    /**
     * Latest available price for each supported instrument. Instruments the provider has no data
     * for are simply absent from the result (never a zero price).
     */
    List<ProviderPrice> latest(Collection<Instrument> instruments);

    /** Daily prices between the dates (inclusive). */
    List<ProviderPrice> history(Instrument instrument, LocalDate from, LocalDate to);

    /**
     * Daily prices for several instruments at once. Providers whose data comes as one file per day for
     * all securities override this to download each day once.
     */
    default List<ProviderPrice> historyBatch(Collection<Instrument> instruments, LocalDate from, LocalDate to) {
        List<ProviderPrice> out = new java.util.ArrayList<>();
        for (Instrument i : instruments) out.addAll(history(i, from, to));
        return out;
    }

    default boolean supportsFx() { return false; }

    /** Latest rate for 1 {@code from} in {@code to}. */
    default Optional<ProviderFxRate> fx(String from, String to) { return Optional.empty(); }

    /** False for providers that only serve history (or only latest values). */
    default boolean servesLatest() { return true; }

    default boolean servesHistory() { return true; }
}
