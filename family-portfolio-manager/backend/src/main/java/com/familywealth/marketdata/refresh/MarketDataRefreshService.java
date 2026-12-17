package com.familywealth.marketdata.refresh;

import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.config.AppProperties;
import com.familywealth.holdings.repository.HoldingRepository;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.FxRate;
import com.familywealth.marketdata.FxRateRepository;
import com.familywealth.marketdata.MarketPrice;
import com.familywealth.marketdata.MarketPriceRepository;
import com.familywealth.marketdata.provider.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;

/**
 * Fetches prices/NAVs and exchange rates from the configured providers and stores them as
 * normalized {@code market_prices} / {@code fx_rates} rows.
 * <p>
 * Provider calls run outside database transactions; each provider's results are written in a short
 * transaction. Only one run executes at a time (enforced by a unique index, so it also holds across
 * several app instances). Nothing is ever fabricated: an instrument no provider can price, or a
 * provider that fails, is recorded in the run log with the reason and keeps its last known price.
 */
@Service
public class MarketDataRefreshService {
    private static final Logger log = LoggerFactory.getLogger(MarketDataRefreshService.class);
    private static final BigDecimal JUMP_WARNING_PCT = new BigDecimal("40");
    private static final int MAX_MESSAGES = 500;

    private final ProviderRegistry registry;
    private final InstrumentRepository instruments;
    private final HoldingRepository holdings;
    private final com.familywealth.transaction.repository.LedgerTransactionRepository ledger;
    private final com.familywealth.analytics.service.BenchmarkService benchmarks;
    private final MarketPriceRepository prices;
    private final FxRateRepository fxRates;
    private final MarketDataRunRepository runs;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final com.familywealth.snapshot.SnapshotInvalidator snapshots;
    private final com.familywealth.watchlist.WatchlistItemRepository watched;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final String baseCurrency;
    private final Clock clock;

    public MarketDataRefreshService(ProviderRegistry registry, InstrumentRepository instruments, HoldingRepository holdings,
                                    MarketPriceRepository prices, FxRateRepository fxRates, MarketDataRunRepository runs,
                                    PlatformTransactionManager txManager, ObjectMapper json, AppProperties props,
                                    com.familywealth.snapshot.SnapshotInvalidator snapshots,
                                    com.familywealth.transaction.repository.LedgerTransactionRepository ledger,
                                    com.familywealth.analytics.service.BenchmarkService benchmarks,
                                    com.familywealth.watchlist.WatchlistItemRepository watched,
                                    org.springframework.context.ApplicationEventPublisher events) {
        this.watched = watched;
        this.events = events;
        this.ledger = ledger;
        this.benchmarks = benchmarks;
        this.snapshots = snapshots;
        this.registry = registry;
        this.instruments = instruments;
        this.holdings = holdings;
        this.prices = prices;
        this.fxRates = fxRates;
        this.runs = runs;
        this.tx = new TransactionTemplate(txManager);
        this.json = json;
        this.baseCurrency = props.baseCurrency();
        this.clock = Clock.system(ZoneId.of(props.marketData().zone()));
    }

    public record Message(String level, Long instrumentId, String text) {}

    /** Mutable counters for one run. */
    private static final class Tally {
        int requested, updated, unchanged, failed, unsupported;
        /** Instruments whose stored price changed in this run. */
        final Set<Long> updatedInstruments = new HashSet<>();
        /** Earliest date whose stored price/rate changed: daily portfolio values from there are out of date. */
        LocalDate earliestChange;
        final List<Message> messages = new ArrayList<>();

        void changed(LocalDate d) {
            if (earliestChange == null || d.isBefore(earliestChange)) earliestChange = d;
        }

        void msg(String level, Long instrumentId, String text) {
            if (messages.size() < MAX_MESSAGES) messages.add(new Message(level, instrumentId, text));
        }

        MarketDataRun.Status status() {
            if (failed == 0) return MarketDataRun.Status.SUCCEEDED;
            return updated + unchanged > 0 ? MarketDataRun.Status.PARTIAL : MarketDataRun.Status.FAILED;
        }
    }

    // ================================================================== prices

    /** Refreshes the latest price of the given instruments, or of every instrument currently held when null/empty. */
    public MarketDataRun refreshPrices(MarketDataRun.Trigger trigger, Collection<Long> instrumentIds) {
        MarketDataRun run = start(MarketDataRun.Type.PRICES, trigger);
        Tally t = new Tally();
        try {
            List<Instrument> targets;
            if (instrumentIds == null || instrumentIds.isEmpty()) {
                // everything held, the benchmark indices used for return comparisons, and everything on a watchlist
                Set<Long> ids = new LinkedHashSet<>(holdings.findHeldInstrumentIds());
                ids.addAll(benchmarks.instrumentIds());
                ids.addAll(watched.findWatchedInstrumentIds());
                targets = instruments.findAllById(ids);
            } else {
                targets = instruments.findAllById(instrumentIds);
            }
            t.requested = targets.size();
            Map<MarketDataProvider, List<Instrument>> byProvider = new LinkedHashMap<>();
            for (Instrument i : targets) {
                Optional<MarketDataProvider> p = registry.forLatest(i);
                if (p.isPresent()) {
                    byProvider.computeIfAbsent(p.get(), k -> new ArrayList<>()).add(i);
                } else {
                    t.unsupported++;
                    t.msg("INFO", i.getId(), label(i) + ": " + registry.unavailableReason(i, false));
                }
            }
            for (var e : byProvider.entrySet()) {
                MarketDataProvider provider = e.getKey();
                List<Instrument> list = e.getValue();
                List<ProviderPrice> got;
                try {
                    got = provider.latest(list);
                } catch (ProviderException ex) {
                    t.failed += list.size();
                    t.msg("ERROR", null, provider.status().name() + ": " + ex.getMessage() + " (" + list.size() + " instrument(s) keep their last known price)");
                    continue;
                } catch (RuntimeException ex) {
                    t.failed += list.size();
                    t.msg("ERROR", null, provider.status().name() + " failed unexpectedly: " + ex.getClass().getSimpleName());
                    log.warn("Provider {} failed", provider.code(), ex);
                    continue;
                }
                Map<Long, Instrument> byId = new HashMap<>();
                list.forEach(i -> byId.put(i.getId(), i));
                Set<Long> priced = new HashSet<>();
                tx.executeWithoutResult(s -> {
                    for (ProviderPrice p : got) {
                        Instrument i = byId.get(p.instrumentId());
                        if (i == null || !priced.add(i.getId())) continue;
                        store(provider.code(), i, p, t, true);
                    }
                });
                tx.executeWithoutResult(s -> runs.findById(run.getId()).ifPresent(r -> r.progress(t.requested, t.updated, t.unchanged, t.failed, t.unsupported)));
                for (Instrument i : list) {
                    if (!priced.contains(i.getId())) {
                        t.failed++;
                        t.msg("WARN", i.getId(), label(i) + ": " + provider.status().name() + " returned no price; last known price is kept");
                    }
                }
            }
        } catch (RuntimeException ex) {
            t.failed = Math.max(t.failed, 1);
            t.msg("ERROR", null, "Refresh stopped: " + ex.getMessage());
            log.error("Price refresh failed", ex);
        }
        return finish(run, t);
    }

    /**
     * Loads daily history for every instrument the ledger has ever held, from its first transaction
     * (or {@code from}, whichever is later) to today, in one run. Needed for historical portfolio values.
     */
    private final java.util.concurrent.ExecutorService background = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread th = new Thread(r, "market-data-backfill");
        th.setDaemon(true);
        return th;
    });

    /** Starts {@link #backfillAll} in the background (it can take minutes) and returns the RUNNING run. */
    public MarketDataRun startBackfillAll(LocalDate from, MarketDataRun.Trigger trigger) {
        MarketDataRun run = start(MarketDataRun.Type.BACKFILL, trigger);
        background.submit(() -> {
            try {
                doBackfillAll(run, from);
            } catch (RuntimeException e) {
                log.error("Background back-fill failed", e);
            }
        });
        return run;
    }

    public MarketDataRun backfillAll(LocalDate from, MarketDataRun.Trigger trigger) {
        return doBackfillAll(start(MarketDataRun.Type.BACKFILL, trigger), from);
    }

    /**
     * Daily history for every instrument the ledger has ever held, from its first transaction (or
     * {@code from}, if later) to today. Instruments are grouped by source so that sources publishing
     * one file per day for all securities download each day once.
     */
    private MarketDataRun doBackfillAll(MarketDataRun run, LocalDate from) {
        LocalDate today = LocalDate.now(clock);
        Tally t = new Tally();
        try {
            Map<MarketDataProvider, List<Instrument>> groups = new LinkedHashMap<>();
            Map<MarketDataProvider, LocalDate> groupStart = new HashMap<>();
            List<Object[]> rows = new ArrayList<>(ledger.findFirstTradeDatePerInstrument());
            // benchmark indices: history from the earliest transaction, so returns can be compared over the whole period
            LocalDate earliest = rows.stream().map(r -> (LocalDate) r[1]).min(Comparator.naturalOrder()).orElse(today.minusYears(5));
            Set<Long> inLedger = rows.stream().map(r -> (Long) r[0]).collect(java.util.stream.Collectors.toSet());
            for (Long b : benchmarks.instrumentIds()) if (!inLedger.contains(b)) rows.add(new Object[]{b, earliest});
            // watched (not held) instruments: one year of history for their performance figures
            for (Long w : watched.findWatchedInstrumentIds()) {
                if (inLedger.contains(w) || benchmarks.instrumentIds().contains(w)) continue;
                rows.add(new Object[]{w, from != null && from.isAfter(today.minusYears(1)) ? from : today.minusYears(1)});
            }
            for (Object[] row : rows) {
                Instrument i = instruments.findById((Long) row[0]).orElse(null);
                if (i == null) continue;
                t.requested++;
                LocalDate start = (LocalDate) row[1];
                if (from != null && from.isAfter(start)) start = from;
                if (start.isBefore(today.minusYears(10))) start = today.minusYears(10);
                Optional<MarketDataProvider> provider = registry.forHistory(i);
                if (provider.isEmpty()) {
                    t.unsupported++;
                    t.msg("INFO", i.getId(), label(i) + ": " + registry.unavailableReason(i, true));
                    continue;
                }
                groups.computeIfAbsent(provider.get(), k -> new ArrayList<>()).add(i);
                groupStart.merge(provider.get(), start, (a, b) -> a.isBefore(b) ? a : b);
            }
            for (var g : groups.entrySet()) {
                MarketDataProvider provider = g.getKey();
                LocalDate start = groupStart.get(provider);
                Map<Long, Instrument> byId = new HashMap<>();
                g.getValue().forEach(i -> byId.put(i.getId(), i));
                Set<Long> withPrices = new HashSet<>();
                int fetched = 0;
                boolean failedGroup = false;
                // Monthly chunks: each is stored as soon as it is fetched, so progress shows and an
                // interruption keeps what was already loaded.
                for (LocalDate chunk = start; !chunk.isAfter(today) && !failedGroup; chunk = chunk.plusMonths(1)) {
                    LocalDate chunkEnd = chunk.plusMonths(1).minusDays(1).isAfter(today) ? today : chunk.plusMonths(1).minusDays(1);
                    List<ProviderPrice> got;
                    try {
                        got = provider.historyBatch(g.getValue(), chunk, chunkEnd);
                    } catch (ProviderException ex) {
                        t.failed += g.getValue().size() - withPrices.size();
                        t.msg("ERROR", null, provider.status().name() + " stopped at " + chunk + ": " + ex.getMessage());
                        failedGroup = true;
                        continue;
                    }
                    fetched += got.size();
                    tx.executeWithoutResult(s -> got.forEach(p -> {
                        Instrument i = byId.get(p.instrumentId());
                        if (i == null) return;
                        withPrices.add(i.getId());
                        store(provider.code(), i, p, t, false);
                    }));
                    tx.executeWithoutResult(s -> runs.findById(run.getId()).ifPresent(r -> r.progress(t.requested, t.updated, t.unchanged, t.failed, t.unsupported)));
                }
                if (!failedGroup) {
                    for (Instrument i : g.getValue()) {
                        if (!withPrices.contains(i.getId())) {
                            t.failed++;
                            t.msg("WARN", i.getId(), label(i) + ": " + provider.status().name() + " has no prices for it since " + start);
                        }
                    }
                }
                t.msg("INFO", null, provider.status().name() + ": " + fetched + " daily prices for " + withPrices.size() + " instrument(s) since " + start);
            }
        } catch (RuntimeException ex) {
            t.failed = Math.max(t.failed, 1);
            t.msg("ERROR", null, "Back-fill stopped: " + ex.getMessage());
            log.error("Back-fill of all instruments failed", ex);
        }
        // requested/unsupported/failed count instruments; updated/unchanged count prices
        return finish(run, t);
    }

    /** Loads daily history for one instrument (e.g. before computing past portfolio values). */
    public MarketDataRun backfill(Long instrumentId, LocalDate from, LocalDate to, MarketDataRun.Trigger trigger) {
        LocalDate today = LocalDate.now(clock);
        if (to == null || to.isAfter(today)) to = today;
        if (from == null || from.isAfter(to)) throw new BusinessRuleException("INVALID_DATE_RANGE", "'from' must be on or before 'to'");
        if (from.isBefore(to.minusYears(10))) throw new BusinessRuleException("RANGE_TOO_LONG", "Back-fill at most 10 years at a time");
        Instrument i = instruments.findById(instrumentId).orElseThrow(() -> new BusinessRuleException("NOT_FOUND", "Instrument " + instrumentId + " not found"));
        Optional<MarketDataProvider> provider = registry.forHistory(i);
        if (provider.isEmpty()) throw new BusinessRuleException("NO_PROVIDER", label(i) + ": " + registry.unavailableReason(i, true));

        MarketDataRun run = start(MarketDataRun.Type.BACKFILL, trigger);
        Tally t = new Tally();
        t.requested = 1;
        try {
            List<ProviderPrice> got = provider.get().history(i, from, to);
            tx.executeWithoutResult(s -> got.forEach(p -> store(provider.get().code(), i, p, t, false)));
            t.msg("INFO", i.getId(), label(i) + ": " + got.size() + " daily prices from " + from + " to " + to + " via " + provider.get().status().name());
            if (got.isEmpty()) {
                t.failed = 1;
                t.msg("WARN", i.getId(), "The provider returned no prices for this range");
            }
        } catch (ProviderException ex) {
            t.failed = 1;
            t.msg("ERROR", i.getId(), provider.get().status().name() + ": " + ex.getMessage());
        }
        return finish(run, t);
    }

    /**
     * Upserts one price. Same provider + date: update in place if it changed (providers revise
     * late prints). Large moves are kept but flagged, since they are usually splits or bonuses.
     */
    private void store(String provider, Instrument i, ProviderPrice p, Tally t, boolean checkJump) {
        String problem = PriceSanity.problem(p.price(), p.priceDate(), LocalDate.now(clock));
        if (problem != null) {
            t.failed++;
            t.msg("WARN", i.getId(), label(i) + ": rejected value from " + provider + " (" + problem + ")");
            return;
        }
        if (!i.getCurrency().equals(p.currency())) {
            t.failed++;
            t.msg("WARN", i.getId(), label(i) + ": " + provider + " quoted " + p.currency() + " but the instrument is in " + i.getCurrency() + "; not stored");
            return;
        }
        BigDecimal value = p.price().setScale(8, RoundingMode.HALF_EVEN);
        if (checkJump) {
            prices.findLatest(List.of(i.getId())).stream().findFirst()
                    .filter(prev -> prev.getPriceDate().isBefore(p.priceDate()) || !prev.getProvider().equals(provider))
                    .ifPresent(prev -> {
                        BigDecimal change = value.subtract(prev.getPrice()).abs().multiply(BigDecimal.valueOf(100))
                                .divide(prev.getPrice(), 2, RoundingMode.HALF_EVEN);
                        if (change.compareTo(JUMP_WARNING_PCT) > 0) {
                            t.msg("WARN", i.getId(), label(i) + ": price moved " + change + "% since " + prev.getPriceDate()
                                    + ". If this is a split or bonus, record it so quantities match.");
                        }
                    });
        }
        Optional<MarketPrice> existing = prices.findByInstrumentIdAndPriceDateAndProvider(i.getId(), p.priceDate(), provider);
        if (existing.isPresent()) {
            MarketPrice m = existing.get();
            if (m.getPrice().compareTo(value) == 0 && m.getQuality() == p.quality()) {
                t.unchanged++;
                return;
            }
            m.refresh(value, p.priceType(), p.quality(), p.marketTimestamp());
        } else {
            prices.save(new MarketPrice(i.getId(), p.priceDate(), value, p.currency(), p.priceType(), p.quality(), provider, p.marketTimestamp(), null));
        }
        t.updated++;
        t.updatedInstruments.add(i.getId());
        t.changed(p.priceDate());
    }

    // ================================================================== FX

    /** Refreshes rates to the base currency for every foreign currency among held instruments. */
    public MarketDataRun refreshFx(MarketDataRun.Trigger trigger) {
        MarketDataRun run = start(MarketDataRun.Type.FX, trigger);
        Tally t = new Tally();
        try {
            Set<String> currencies = new TreeSet<>();
            instruments.findAllById(holdings.findHeldInstrumentIds()).forEach(i -> {
                if (!baseCurrency.equals(i.getCurrency())) currencies.add(i.getCurrency());
            });
            t.requested = currencies.size();
            Optional<MarketDataProvider> provider = registry.forFx();
            if (provider.isEmpty() && !currencies.isEmpty()) {
                t.unsupported = currencies.size();
                String missing = registry.statuses().stream().filter(s -> !s.configured()).flatMap(s -> s.missingSettings().stream()).distinct()
                        .reduce((a, b) -> a + ", " + b).orElse("a provider");
                t.msg("INFO", null, "No exchange-rate provider is configured (set " + missing + "). Enter rates under Manual Prices; "
                        + String.join(", ", currencies) + " holdings stay unvalued without one.");
            }
            for (String ccy : provider.isPresent() ? currencies : Set.<String>of()) {
                try {
                    Optional<ProviderFxRate> r = provider.get().fx(ccy, baseCurrency);
                    if (r.isEmpty() || r.get().rate().signum() <= 0) {
                        t.failed++;
                        t.msg("WARN", null, ccy + "/" + baseCurrency + ": no rate returned; last known rate is kept");
                        continue;
                    }
                    ProviderFxRate rate = r.get();
                    String code = provider.get().code();
                    boolean changed = Boolean.TRUE.equals(tx.execute(s -> {
                        Optional<FxRate> existing = fxRates.findByFromCurrencyAndToCurrencyAndRateDateAndProvider(ccy, baseCurrency, rate.date(), code);
                        if (existing.isPresent()) {
                            if (existing.get().getRate().compareTo(rate.rate()) == 0) return false;
                            existing.get().setRate(rate.rate());
                        } else {
                            fxRates.save(new FxRate(ccy, baseCurrency, rate.date(), rate.rate().setScale(10, RoundingMode.HALF_EVEN), code));
                        }
                        return true;
                    }));
                    if (changed) {
                        t.updated++;
                        t.changed(rate.date());
                    } else {
                        t.unchanged++;
                    }
                } catch (ProviderException ex) {
                    t.failed++;
                    t.msg("ERROR", null, ccy + "/" + baseCurrency + ": " + ex.getMessage());
                }
            }
        } catch (RuntimeException ex) {
            t.failed = Math.max(t.failed, 1);
            t.msg("ERROR", null, "FX refresh stopped: " + ex.getMessage());
            log.error("FX refresh failed", ex);
        }
        return finish(run, t);
    }

    // ================================================================== run bookkeeping

    private MarketDataRun start(MarketDataRun.Type type, MarketDataRun.Trigger trigger) {
        Long user = CurrentUser.idOrNull();
        try {
            return tx.execute(s -> {
                // A RUNNING run whose heartbeat stopped died with its process (restart, crash): release the slot.
                runs.findByStatusAndHeartbeatAtBefore(MarketDataRun.Status.RUNNING, Instant.now().minus(Duration.ofMinutes(10)))
                        .forEach(MarketDataRun::abandon);
                runs.flush();
                // The usual case: say so without tripping the database's one-running-run rule (which logs an error).
                if (runs.existsByStatus(MarketDataRun.Status.RUNNING)) throw busy();
                return runs.saveAndFlush(new MarketDataRun(type, trigger, user));
            });
        } catch (DataIntegrityViolationException e) {
            throw busy();   // two refreshes started at the same instant: the database rule still decides
        }
    }

    private static ConflictException busy() {
        return new ConflictException("REFRESH_IN_PROGRESS", "Another market data refresh is running. Try again in a few minutes.");
    }

    private MarketDataRun finish(MarketDataRun run, Tally t) {
        if (t.earliestChange != null) snapshots.everyone(t.earliestChange);
        if (!t.updatedInstruments.isEmpty()) {
            events.publishEvent(new com.familywealth.marketdata.PricesUpdatedEvent(run.getType().name(), Set.copyOf(t.updatedInstruments)));
        }
        String messages;
        try {
            messages = json.writeValueAsString(t.messages);
        } catch (JsonProcessingException e) {
            messages = "[]";
        }
        String finalMessages = messages;
        MarketDataRun done = tx.execute(s -> {
            MarketDataRun r = runs.findById(run.getId()).orElseThrow();
            r.finish(t.status(), t.requested, t.updated, t.unchanged, t.failed, t.unsupported, finalMessages);
            return r;
        });
        events.publishEvent(new com.familywealth.marketdata.MarketDataRunFinishedEvent(done.getId(), done.getType().name(), done.getStatus().name(),
                t.requested, t.failed, t.messages.stream().filter(m -> !"INFO".equals(m.level())).map(Message::text).findFirst().orElse(null)));
        log.info("Market data {} run {}: {} requested, {} updated, {} unchanged, {} failed, {} unsupported",
                run.getType(), run.getId(), t.requested, t.updated, t.unchanged, t.failed, t.unsupported);
        return done;
    }

    private static String label(Instrument i) {
        return i.getSymbol() != null ? i.getSymbol() : i.getName();
    }
}
