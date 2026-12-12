package com.familywealth.marketdata;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Manual valuations for instruments without an automated feed (and until provider adapters are
 * configured in Phase 4). Stored with provider MANUAL / quality MANUAL and shown as such.
 */
@RestController
@RequestMapping("/api/v1/market-data")
public class ManualMarketDataController {
    private final MarketPriceRepository prices;
    private final FxRateRepository fxRates;
    private final InstrumentService instruments;
    private final PriceLookupService lookup;
    private final AuditService audit;
    private final com.familywealth.snapshot.SnapshotInvalidator snapshots;
    private final org.springframework.context.ApplicationEventPublisher events;

    public ManualMarketDataController(MarketPriceRepository prices, FxRateRepository fxRates, InstrumentService instruments,
                                      PriceLookupService lookup, AuditService audit,
                                      com.familywealth.snapshot.SnapshotInvalidator snapshots,
                                      org.springframework.context.ApplicationEventPublisher events) {
        this.snapshots = snapshots;
        this.events = events;
        this.prices = prices;
        this.fxRates = fxRates;
        this.instruments = instruments;
        this.lookup = lookup;
        this.audit = audit;
    }

    public record ManualPriceRequest(@NotNull Long instrumentId, @NotNull @PastOrPresent LocalDate priceDate,
                                     @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 8) BigDecimal price) {}

    public record ManualFxRequest(@NotNull @Pattern(regexp = "^[A-Z]{3}$") String fromCurrency,
                                  @NotNull @PastOrPresent LocalDate rateDate,
                                  @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 10) BigDecimal rate) {}

    public record PriceView(Long instrumentId, LocalDate priceDate, BigDecimal price, String currency, String priceType,
                            DataQuality quality, DataQuality effectiveQuality, String provider, Instant fetchedAt) {}

    @PostMapping("/manual-prices")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public PriceView manualPrice(@Valid @RequestBody ManualPriceRequest req) {
        Instrument i = instruments.load(req.instrumentId());
        MarketPrice p = prices.findByInstrumentIdAndPriceDateAndProvider(i.getId(), req.priceDate(), "MANUAL").orElse(null);
        BigDecimal before = p == null ? null : p.getPrice();
        if (p == null) {
            p = new MarketPrice(i.getId(), req.priceDate(), req.price(), i.getCurrency(), "MANUAL_VALUATION", DataQuality.MANUAL,
                    "MANUAL", null, CurrentUser.idOrNull());
        } else {
            p.setPrice(req.price());
            p.touch(CurrentUser.idOrNull());
        }
        prices.save(p);
        snapshots.everyone(req.priceDate());
        events.publishEvent(new PricesUpdatedEvent("MANUAL", java.util.Set.of(req.instrumentId())));
        audit.record("MARKET_PRICE", i.getId() + "@" + req.priceDate(), "MANUAL_PRICE", before, req, null);
        return view(p);
    }

    @GetMapping("/prices/{instrumentId}")
    @Transactional(readOnly = true)
    public List<PriceView> history(@PathVariable Long instrumentId) {
        instruments.load(instrumentId);
        return prices.findTop400ByInstrumentIdOrderByPriceDateDesc(instrumentId).stream().map(this::view).toList();
    }

    @PostMapping("/manual-fx-rates")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public FxRate manualFx(@Valid @RequestBody ManualFxRequest req) {
        if ("INR".equals(req.fromCurrency())) throw new BusinessRuleException("INVALID_FX", "INR is the base currency");
        FxRate r = fxRates.findByFromCurrencyAndToCurrencyAndRateDateAndProvider(req.fromCurrency(), "INR", req.rateDate(), "MANUAL")
                .orElse(null);
        if (r == null) r = new FxRate(req.fromCurrency(), "INR", req.rateDate(), req.rate(), "MANUAL");
        else r.setRate(req.rate());
        fxRates.save(r);
        snapshots.everyone(req.rateDate());
        audit.record("FX_RATE", req.fromCurrency() + "@" + req.rateDate(), "MANUAL_FX", null, req, null);
        return r;
    }

    private PriceView view(MarketPrice p) {
        PriceQuote q = lookup.quote(p);
        return new PriceView(p.getInstrumentId(), p.getPriceDate(), p.getPrice(), p.getCurrency(), p.getPriceType(),
                p.getQuality(), q.effectiveQuality(), p.getProvider(), p.getFetchedAt());
    }
}
