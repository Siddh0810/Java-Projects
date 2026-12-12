package com.familywealth.marketdata;

import com.familywealth.config.AppProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads normalized prices for valuation. Consumers never know (or care) which provider supplied a
 * price; they only see the value, its date and its quality. Missing prices are reported as missing,
 * never as zero.
 */
@Service
public class PriceLookupService {
    private final MarketPriceRepository prices;
    private final FxRateRepository fx;
    private final int staleAfterDays;
    private final String baseCurrency;
    private final Clock clock;

    public PriceLookupService(MarketPriceRepository prices, FxRateRepository fx, AppProperties props) {
        this.prices = prices;
        this.fx = fx;
        this.staleAfterDays = props.marketData().staleAfterDays();
        this.baseCurrency = props.baseCurrency();
        this.clock = Clock.systemDefaultZone();
    }

    @Transactional(readOnly = true)
    public Map<Long, PriceQuote> latest(Collection<Long> instrumentIds) {
        if (instrumentIds.isEmpty()) return Map.of();
        return prices.findLatest(instrumentIds).stream().map(this::quote)
                .collect(Collectors.toMap(PriceQuote::instrumentId, Function.identity()));
    }

    /** Conversion rate currency -> base currency, or empty when no rate is recorded. */
    @Transactional(readOnly = true)
    public Optional<BigDecimal> fxToBase(String currency) {
        if (baseCurrency.equals(currency)) return Optional.of(BigDecimal.ONE);
        return fx.findLatest(currency, baseCurrency).map(FxRate::getRate);
    }

    PriceQuote quote(MarketPrice p) {
        long age = ChronoUnit.DAYS.between(p.getPriceDate(), LocalDate.now(clock));
        DataQuality q = p.getQuality();
        DataQuality effective;
        if (q == DataQuality.MANUAL) {
            effective = age > 31 ? DataQuality.STALE : DataQuality.MANUAL;
        } else if (age > staleAfterDays) {
            effective = DataQuality.STALE;
        } else if ((q == DataQuality.LIVE || q == DataQuality.DELAYED) && age > 0) {
            effective = DataQuality.LAST_KNOWN;
        } else {
            effective = q;
        }
        return new PriceQuote(p.getInstrumentId(), p.getPrice(), p.getCurrency(), p.getPriceDate(), q, effective,
                p.getProvider(), p.getFetchedAt());
    }
}
