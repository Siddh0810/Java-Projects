package com.familywealth.marketdata.provider;

import com.familywealth.marketdata.DataQuality;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * A price as returned by a provider, already normalized: positive, dated, in the instrument's
 * quoted currency. {@code priceType} is NAV, CLOSE or LAST.
 */
public record ProviderPrice(Long instrumentId, LocalDate priceDate, BigDecimal price, String currency, String priceType,
                            DataQuality quality, Instant marketTimestamp) {}
