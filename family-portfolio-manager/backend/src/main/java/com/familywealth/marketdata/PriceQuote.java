package com.familywealth.marketdata;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Price as seen by the valuation layer: value plus provenance. {@code effectiveQuality} reflects
 * age at the time of reading (e.g. a LIVE price from last week is reported as STALE).
 */
public record PriceQuote(Long instrumentId, BigDecimal price, String currency, LocalDate priceDate,
                         DataQuality storedQuality, DataQuality effectiveQuality, String provider, Instant fetchedAt) {}
