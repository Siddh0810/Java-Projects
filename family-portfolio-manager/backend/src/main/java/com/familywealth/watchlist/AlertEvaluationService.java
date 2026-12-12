package com.familywealth.watchlist;

import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.marketdata.PriceLookupService;
import com.familywealth.marketdata.PriceQuote;
import com.familywealth.marketdata.PricesUpdatedEvent;
import com.familywealth.notification.NotificationService;
import com.familywealth.watchlist.WatchlistMath.PricePoint;
import com.familywealth.watchlist.WatchlistMath.Trigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Checks watchlist alerts whenever new prices are stored. Alerts only notify; nothing is ever bought or
 * sold. Stale or missing prices never fire an alert.
 */
@Service
public class AlertEvaluationService {
    private static final Logger log = LoggerFactory.getLogger(AlertEvaluationService.class);
    private static final java.time.format.DateTimeFormatter DAY = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH);
    private static final Set<DataQuality> NOT_FRESH = EnumSet.of(DataQuality.STALE, DataQuality.MISSING, DataQuality.INVALID);

    private final PriceAlertRepository alerts;
    private final WatchlistItemRepository items;
    private final PriceLookupService quotes;
    private final PriceHistory history;
    private final InstrumentRepository instruments;
    private final NotificationService notifications;
    private final TransactionTemplate tx;

    public AlertEvaluationService(PriceAlertRepository alerts, WatchlistItemRepository items, PriceLookupService quotes, PriceHistory history,
                                  InstrumentRepository instruments, NotificationService notifications, PlatformTransactionManager txManager) {
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.alerts = alerts;
        this.items = items;
        this.quotes = quotes;
        this.history = history;
        this.instruments = instruments;
        this.notifications = notifications;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPricesUpdated(PricesUpdatedEvent e) {
        try {
            Result r = tx.execute(s -> evaluate());
            if (r.fired() > 0) log.info("Watchlist alerts after {} price update: {} checked, {} fired", e.source(), r.checked(), r.fired());
        } catch (RuntimeException ex) {
            log.error("Checking watchlist alerts failed", ex);         // never fail the price refresh because of alerts
        }
    }

    public record Result(int checked, int fired) {}

    /** Checks every active alert now, in its own transaction. */
    public Result evaluateAll() {
        return tx.execute(s -> evaluate());
    }

    private Result evaluate() {
        fillReferencePrices();
        List<Object[]> rows = alerts.findActiveWithOwner();
        if (rows.isEmpty()) return new Result(0, 0);
        Set<Long> ids = rows.stream().map(r -> (Long) r[2]).collect(Collectors.toSet());
        Map<Long, PriceQuote> latest = quotes.latest(ids);
        Map<Long, List<PricePoint>> hist = history.since(ids, LocalDate.now().minusDays(30));
        Map<Long, Instrument> ins = instruments.findAllById(ids).stream().collect(Collectors.toMap(Instrument::getId, Function.identity()));
        int fired = 0;
        for (Object[] r : rows) {
            PriceAlert a = (PriceAlert) r[0];
            Long userId = (Long) r[1], instrumentId = (Long) r[2], watchlistId = (Long) r[3];
            PriceQuote q = latest.get(instrumentId);
            List<PricePoint> points = hist.getOrDefault(instrumentId, List.of());
            if (q == null || points.isEmpty() || !points.getLast().date().equals(q.priceDate())) continue;
            boolean fresh = !NOT_FRESH.contains(q.effectiveQuality());
            Optional<Trigger> t = WatchlistMath.evaluate(a.getKind(), a.getThreshold(), points.getLast(), fresh,
                    WatchlistMath.dayChange(points), a.getLastTriggeredPriceDate());
            if (t.isEmpty()) continue;
            a.triggered(t.get().price(), t.get().priceDate());
            Instrument i = ins.get(instrumentId);
            String name = i == null ? "Instrument " + instrumentId : i.getName();
            notifications.notify(userId, com.familywealth.notification.NotificationType.PRICE_ALERT, name + " " + t.get().message(),
                    (a.getNote() == null ? "" : a.getNote() + " · ") + "Price of " + t.get().priceDate().format(DAY) + ". This is an alert only; nothing was bought or sold.",
                    "/watchlist?list=" + watchlistId, "alert:" + a.getId() + ":" + t.get().priceDate() + ":" + a.getTriggerCount());
            fired++;
        }
        return new Result(rows.size(), fired);
    }

    /** Items added before their instrument had any price get their reference price from the first one. */
    private void fillReferencePrices() {
        List<WatchlistItem> missing = items.findWithoutReferencePrice();
        if (missing.isEmpty()) return;
        Map<Long, PriceQuote> q = quotes.latest(missing.stream().map(WatchlistItem::getInstrumentId).collect(Collectors.toSet()));
        for (WatchlistItem i : missing) {
            PriceQuote p = q.get(i.getInstrumentId());
            if (p != null && !NOT_FRESH.contains(p.effectiveQuality())) i.setAddedPrice(p.price(), p.priceDate());
        }
    }
}
