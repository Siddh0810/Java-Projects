package com.familywealth.marketdata.refresh;

import com.familywealth.common.exception.NotFoundException;
import com.familywealth.holdings.repository.HoldingRepository;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.marketdata.PriceLookupService;
import com.familywealth.marketdata.PriceQuote;
import com.familywealth.marketdata.provider.MarketDataProvider;
import com.familywealth.marketdata.provider.ProviderRegistry;
import com.familywealth.marketdata.provider.ProviderStatus;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/v1/market-data")
@Tag(name = "Market data", description = "Provider status, refresh runs, back-fill and price coverage")
public class MarketDataController {
    private final ProviderRegistry registry;
    private final MarketDataRefreshService refresh;
    private final MarketDataRunRepository runs;
    private final InstrumentRepository instruments;
    private final HoldingRepository holdings;
    private final PriceLookupService lookup;
    private final ObjectMapper json;

    public MarketDataController(ProviderRegistry registry, MarketDataRefreshService refresh, MarketDataRunRepository runs,
                                InstrumentRepository instruments, HoldingRepository holdings, PriceLookupService lookup, ObjectMapper json) {
        this.registry = registry;
        this.refresh = refresh;
        this.runs = runs;
        this.instruments = instruments;
        this.holdings = holdings;
        this.lookup = lookup;
        this.json = json;
    }

    public record RunView(Long id, MarketDataRun.Type type, MarketDataRun.Trigger trigger, MarketDataRun.Status status,
                          Instant startedAt, Instant finishedAt, int requested, int updated, int unchanged, int failed, int unsupported,
                          List<MarketDataRefreshService.Message> messages) {}

    public record RefreshRequest(List<Long> instrumentIds, Boolean includeFx) {}

    public record BackfillRequest(@NotNull Long instrumentId, @NotNull LocalDate from, LocalDate to) {}

    /** How each held instrument is (or is not) priced: provider, latest price and its quality. */
    public record CoverageRow(Long instrumentId, String symbol, String name, String assetType, String exchange, String provider,
                              String unavailableReason, LocalDate priceDate, BigDecimal price, String currency,
                              DataQuality quality, String priceSource) {}

    @GetMapping("/providers")
    public List<ProviderStatus> providers() {
        return registry.statuses();
    }

    @Operation(summary = "Fetch latest prices now (all held instruments, or the given ids) and optionally FX")
    @PostMapping("/refresh")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public List<RunView> refreshNow(@RequestBody(required = false) RefreshRequest req) {
        List<RunView> out = new ArrayList<>();
        out.add(view(refresh.refreshPrices(MarketDataRun.Trigger.MANUAL, req == null ? null : req.instrumentIds())));
        if (req == null || !Boolean.FALSE.equals(req.includeFx())) out.add(view(refresh.refreshFx(MarketDataRun.Trigger.MANUAL)));
        return out;
    }

    @Operation(summary = "Load daily price history for one instrument")
    @PostMapping("/backfill")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public RunView backfill(@Valid @RequestBody BackfillRequest req) {
        return view(refresh.backfill(req.instrumentId(), req.from(), req.to(), MarketDataRun.Trigger.MANUAL));
    }

    public record BackfillAllRequest(LocalDate from) {}

    @Operation(summary = "Start loading daily price history for every instrument ever held (runs in the background; see runs)")
    @PostMapping("/backfill-all")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public RunView backfillAll(@RequestBody(required = false) BackfillAllRequest req) {
        return view(refresh.startBackfillAll(req == null ? null : req.from(), MarketDataRun.Trigger.MANUAL));
    }

    @GetMapping("/runs")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public List<RunView> runs(@RequestParam(defaultValue = "30") int limit) {
        return runs.findByOrderByIdDesc(PageRequest.of(0, Math.min(limit, 200))).stream().map(this::view).toList();
    }

    @GetMapping("/runs/{id}")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public RunView run(@PathVariable Long id) {
        return view(runs.findById(id).orElseThrow(() -> new NotFoundException("Market data run", id)));
    }

    @GetMapping("/coverage")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @Transactional(readOnly = true)
    public List<CoverageRow> coverage() {
        // A family's private instruments are its own business, and no provider prices them anyway.
        List<Instrument> held = instruments.findAllById(holdings.findHeldInstrumentIds()).stream().filter(i -> i.getHouseholdId() == null).toList();
        Map<Long, PriceQuote> quotes = lookup.latest(held.stream().map(Instrument::getId).toList());
        return held.stream().sorted(Comparator.comparing(Instrument::getName)).map(i -> {
            Optional<MarketDataProvider> p = registry.forLatest(i);
            PriceQuote q = quotes.get(i.getId());
            return new CoverageRow(i.getId(), i.getSymbol(), i.getName(), i.getAssetType().name(), i.getExchange(),
                    p.map(MarketDataProvider::code).orElse(null), p.isPresent() ? null : registry.unavailableReason(i, false),
                    q == null ? null : q.priceDate(), q == null ? null : q.price(), q == null ? i.getCurrency() : q.currency(),
                    q == null ? DataQuality.MISSING : q.effectiveQuality(), q == null ? null : q.provider());
        }).toList();
    }

    private RunView view(MarketDataRun r) {
        List<MarketDataRefreshService.Message> messages;
        try {
            messages = r.getMessages() == null ? List.of() : json.readValue(r.getMessages(), new TypeReference<>() {});
        } catch (Exception e) {
            messages = List.of();
        }
        return new RunView(r.getId(), r.getType(), r.getTrigger(), r.getStatus(), r.getStartedAt(), r.getFinishedAt(), r.getRequested(),
                r.getUpdated(), r.getUnchanged(), r.getFailed(), r.getUnsupported(), messages);
    }
}
