package com.familywealth.watchlist;

import com.familywealth.audit.AuditService;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.marketdata.PriceLookupService;
import com.familywealth.marketdata.PriceQuote;
import com.familywealth.marketdata.refresh.MarketDataRefreshService;
import com.familywealth.marketdata.refresh.MarketDataRun;
import com.familywealth.watchlist.PriceAlert.Kind;
import com.familywealth.watchlist.WatchlistMath.Change;
import com.familywealth.watchlist.WatchlistMath.PricePoint;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Watchlists belong to the signed-in user: nobody else can see or change them. They monitor prices and
 * NAVs and raise alerts; they never buy or sell anything.
 */
@Service
@Transactional(readOnly = true)
public class WatchlistService {
    private static final int MAX_LISTS = 20;
    private static final int MAX_ITEMS = 100;
    private static final int MAX_ALERTS_PER_ITEM = 10;
    private static final Set<DataQuality> NOT_FRESH = EnumSet.of(DataQuality.STALE, DataQuality.MISSING, DataQuality.INVALID);

    private final WatchlistRepository lists;
    private final WatchlistItemRepository items;
    private final PriceAlertRepository alerts;
    private final InstrumentRepository instruments;
    private final PriceLookupService quotes;
    private final PriceHistory history;
    private final MarketDataRefreshService refresh;
    private final AlertEvaluationService evaluation;
    private final AuditService audit;

    public WatchlistService(WatchlistRepository lists, WatchlistItemRepository items, PriceAlertRepository alerts, InstrumentRepository instruments,
                            PriceLookupService quotes, PriceHistory history, MarketDataRefreshService refresh, AlertEvaluationService evaluation,
                            AuditService audit) {
        this.lists = lists;
        this.items = items;
        this.alerts = alerts;
        this.instruments = instruments;
        this.quotes = quotes;
        this.history = history;
        this.refresh = refresh;
        this.evaluation = evaluation;
        this.audit = audit;
    }

    // ================================================================== DTOs

    public record ListRequest(@NotBlank @Size(max = 100) String name, @Size(max = 500) String notes) {}

    public record ItemRequest(@NotNull Long instrumentId, @Size(max = 500) String notes) {}

    public record NotesRequest(@Size(max = 500) String notes) {}

    public record AlertRequest(@NotNull Kind kind, @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 14, fraction = 6) BigDecimal threshold,
                               @Size(max = 200) String note, Boolean active) {}

    public record AlertView(Long id, Kind kind, BigDecimal threshold, boolean active, String note, String description, Instant lastTriggeredAt,
                            BigDecimal lastTriggeredPrice, LocalDate lastTriggeredPriceDate, int triggerCount) {}

    public record ItemView(Long id, Long instrumentId, String name, String symbol, String exchange, String schemeCode, String assetType,
                           String currency, String notes, LocalDate addedOn, BigDecimal addedPrice, LocalDate addedPriceDate,
                           BigDecimal price, LocalDate priceDate, DataQuality quality, String provider,
                           BigDecimal dayChange, BigDecimal dayChangePct, Map<String, BigDecimal> returns, BigDecimal sinceAddedPct,
                           LocalDate historyFrom, List<AlertView> alerts) {}

    public record WatchlistView(Long id, String name, String notes, int activeAlerts, List<ItemView> items) {}

    public record Overview(List<WatchlistView> watchlists, List<String> notes) {}

    public record Point(LocalDate date, BigDecimal price) {}

    public record RefreshResult(String status, int requested, int updated, int unchanged, int failed, int unsupported) {}

    // ================================================================== reads

    public Overview overview(Long userId, LocalDate today) {
        List<Watchlist> ws = lists.findForUser(userId);
        Map<Long, List<WatchlistItem>> byList = ws.isEmpty() ? Map.of()
                : items.findByWatchlistIdInOrderByIdAsc(ws.stream().map(Watchlist::getId).toList()).stream()
                .collect(Collectors.groupingBy(WatchlistItem::getWatchlistId));
        List<WatchlistItem> all = byList.values().stream().flatMap(List::stream).toList();
        Set<Long> ids = all.stream().map(WatchlistItem::getInstrumentId).collect(Collectors.toSet());
        Map<Long, Instrument> ins = instruments.findAllById(ids).stream().collect(Collectors.toMap(Instrument::getId, Function.identity()));
        Map<Long, PriceQuote> latest = quotes.latest(ids);
        Map<Long, List<PricePoint>> hist = history.since(ids, today.minusYears(1).minusDays(WatchlistMath.PERIOD_TOLERANCE_DAYS + 1));
        Map<Long, List<PriceAlert>> alertsByItem = all.isEmpty() ? Map.of()
                : alerts.findByItemIdInOrderByIdAsc(all.stream().map(WatchlistItem::getId).toList()).stream()
                .collect(Collectors.groupingBy(PriceAlert::getItemId));

        List<WatchlistView> views = ws.stream().map(w -> {
            List<ItemView> iv = byList.getOrDefault(w.getId(), List.of()).stream()
                    .map(i -> item(i, ins.get(i.getInstrumentId()), latest.get(i.getInstrumentId()), hist.getOrDefault(i.getInstrumentId(), List.of()),
                            alertsByItem.getOrDefault(i.getId(), List.of())))
                    .toList();
            int active = (int) iv.stream().flatMap(x -> x.alerts().stream()).filter(AlertView::active).count();
            return new WatchlistView(w.getId(), w.getName(), w.getNotes(), active, iv);
        }).toList();
        return new Overview(views, List.of(
                "Prices are end-of-day closing prices and NAVs from the configured providers, never live quotes; the date and source are shown with each.",
                "Watched investments are included in the scheduled price refresh. Period changes need price history that goes back far enough; "
                        + "missing periods are left blank, not shown as 0%.",
                "Alerts are checked whenever new prices arrive and only on current prices. They notify you here; nothing is ever bought or sold."));
    }

    private ItemView item(WatchlistItem i, Instrument ins, PriceQuote q, List<PricePoint> points, List<PriceAlert> as) {
        Optional<Change> day = q != null && !points.isEmpty() && points.getLast().date().equals(q.priceDate()) ? WatchlistMath.dayChange(points) : Optional.empty();
        Map<String, BigDecimal> returns = q != null && !points.isEmpty() && points.getLast().date().equals(q.priceDate()) ? WatchlistMath.returns(points) : Map.of();
        BigDecimal since = q != null && i.getAddedPrice() != null && i.getAddedPrice().signum() > 0
                ? WatchlistMath.change(new PricePoint(i.getAddedPriceDate(), i.getAddedPrice()), new PricePoint(q.priceDate(), q.price())).pct() : null;
        return new ItemView(i.getId(), i.getInstrumentId(), ins == null ? null : ins.getName(), ins == null ? null : ins.getSymbol(),
                ins == null ? null : ins.getExchange(), ins == null ? null : ins.getSchemeCode(), ins == null ? null : ins.getAssetType().name(),
                q != null ? q.currency() : ins == null ? null : ins.getCurrency(), i.getNotes(), i.getAddedOn(), i.getAddedPrice(), i.getAddedPriceDate(),
                q == null ? null : q.price(), q == null ? null : q.priceDate(), q == null ? DataQuality.MISSING : q.effectiveQuality(),
                q == null ? null : q.provider(), day.map(Change::amount).orElse(null), day.map(Change::pct).orElse(null), returns, since,
                points.isEmpty() ? null : points.getFirst().date(), as.stream().map(WatchlistService::alertView).toList());
    }

    public List<Point> itemHistory(Long userId, Long itemId, LocalDate from) {
        WatchlistItem i = ownedItem(userId, itemId);
        return history.since(List.of(i.getInstrumentId()), from).getOrDefault(i.getInstrumentId(), List.of()).stream()
                .map(p -> new Point(p.date(), p.price())).toList();
    }

    // ================================================================== watchlists

    @Transactional
    public WatchlistView createList(Long userId, ListRequest r) {
        if (lists.findForUser(userId).size() >= MAX_LISTS) throw new BusinessRuleException("WATCHLIST_LIMIT", "You can have up to " + MAX_LISTS + " watchlists");
        assertNameFree(userId, r.name(), null);
        Watchlist w = lists.saveAndFlush(new Watchlist(userId, r.name().strip(), blank(r.notes())));
        audit.record("WATCHLIST", w.getId(), "CREATE", null, Map.of("name", w.getName()), null);
        return new WatchlistView(w.getId(), w.getName(), w.getNotes(), 0, List.of());
    }

    @Transactional
    public void updateList(Long userId, Long id, ListRequest r) {
        Watchlist w = ownedList(userId, id);
        assertNameFree(userId, r.name(), id);
        Map<String, Object> before = Map.of("name", w.getName());
        w.setName(r.name().strip());
        w.setNotes(blank(r.notes()));
        audit.record("WATCHLIST", w.getId(), "UPDATE", before, Map.of("name", w.getName()), null);
    }

    @Transactional
    public void deleteList(Long userId, Long id) {
        Watchlist w = ownedList(userId, id);
        w.delete();
        audit.record("WATCHLIST", w.getId(), "DELETE", Map.of("name", w.getName()), null, null);
    }

    // ================================================================== items

    @Transactional
    public Long addItem(Long userId, Long listId, ItemRequest r, LocalDate today) {
        Watchlist w = ownedList(userId, listId);
        Instrument ins = instruments.findVisible(r.instrumentId(), com.familywealth.auth.security.CurrentUser.get().householdId()).orElseThrow(() -> new NotFoundException("Instrument", r.instrumentId()));
        if (items.findByWatchlistIdAndInstrumentId(w.getId(), ins.getId()).isPresent()) {
            throw new ConflictException("ALREADY_WATCHED", ins.getName() + " is already on " + w.getName());
        }
        if (items.findByWatchlistIdInOrderByIdAsc(List.of(w.getId())).size() >= MAX_ITEMS) {
            throw new BusinessRuleException("WATCHLIST_FULL", "A watchlist can hold up to " + MAX_ITEMS + " investments");
        }
        // The reference price for "since added" is a real, current price or none at all (filled in when one arrives).
        PriceQuote q = quotes.latest(List.of(ins.getId())).get(ins.getId());
        boolean usable = q != null && !NOT_FRESH.contains(q.effectiveQuality());
        WatchlistItem i = items.saveAndFlush(new WatchlistItem(w.getId(), ins.getId(), blank(r.notes()), today,
                usable ? q.price() : null, usable ? q.priceDate() : null));
        audit.record("WATCHLIST_ITEM", i.getId(), "CREATE", null, Map.of("watchlistId", w.getId(), "instrumentId", ins.getId()), null);
        return i.getId();
    }

    @Transactional
    public void updateItem(Long userId, Long itemId, NotesRequest r) {
        ownedItem(userId, itemId).setNotes(blank(r.notes()));
    }

    @Transactional
    public void removeItem(Long userId, Long itemId) {
        WatchlistItem i = ownedItem(userId, itemId);
        audit.record("WATCHLIST_ITEM", i.getId(), "DELETE", Map.of("watchlistId", i.getWatchlistId(), "instrumentId", i.getInstrumentId()), null, null);
        items.delete(i);   // its alerts go with it (ON DELETE CASCADE)
    }

    // ================================================================== alerts

    @Transactional
    public AlertView addAlert(Long userId, Long itemId, AlertRequest r) {
        WatchlistItem i = ownedItem(userId, itemId);
        validate(r);
        if (alerts.findByItemIdInOrderByIdAsc(List.of(i.getId())).size() >= MAX_ALERTS_PER_ITEM) {
            throw new BusinessRuleException("ALERT_LIMIT", "Up to " + MAX_ALERTS_PER_ITEM + " alerts per investment");
        }
        PriceAlert a = alerts.saveAndFlush(new PriceAlert(i.getId(), r.kind(), r.threshold(), blank(r.note())));
        audit.record("PRICE_ALERT", a.getId(), "CREATE", null, alertView(a), null);
        return alertView(a);
    }

    /** Edits an alert; {@code active=true} re-arms a price alert that has fired. */
    @Transactional
    public AlertView updateAlert(Long userId, Long alertId, AlertRequest r) {
        PriceAlert a = ownedAlert(userId, alertId);
        validate(r);
        AlertView before = alertView(a);
        a.setKind(r.kind());
        a.setThreshold(r.threshold());
        a.setNote(blank(r.note()));
        if (r.active() != null) a.setActive(r.active());
        audit.record("PRICE_ALERT", a.getId(), "UPDATE", before, alertView(a), null);
        return alertView(a);
    }

    @Transactional
    public void deleteAlert(Long userId, Long alertId) {
        PriceAlert a = ownedAlert(userId, alertId);
        audit.record("PRICE_ALERT", a.getId(), "DELETE", alertView(a), null, null);
        alerts.delete(a);
    }

    /**
     * Fetches the latest prices of one watchlist now, then checks alerts. Runs through the same refresh
     * service (and single-run lock) as scheduled refreshes.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)   // the refresh manages its own transactions
    public RefreshResult refresh(Long userId, Long listId) {
        Watchlist w = ownedList(userId, listId);
        List<Long> ids = items.findByWatchlistIdInOrderByIdAsc(List.of(w.getId())).stream().map(WatchlistItem::getInstrumentId).toList();
        if (ids.isEmpty()) throw new BusinessRuleException("WATCHLIST_EMPTY", "Add an investment to the watchlist first");
        MarketDataRun run = refresh.refreshPrices(MarketDataRun.Trigger.MANUAL, ids);
        if (run.getUpdated() == 0) evaluation.evaluateAll();     // no new prices: nothing was published, but alerts added since may already apply
        return new RefreshResult(run.getStatus().name(), run.getRequested(), run.getUpdated(), run.getUnchanged(), run.getFailed(), run.getUnsupported());
    }

    // ================================================================== helpers

    private static void validate(AlertRequest r) {
        boolean pct = r.kind() != Kind.PRICE_ABOVE && r.kind() != Kind.PRICE_BELOW;
        if (pct && r.threshold().compareTo(BigDecimal.valueOf(100)) > 0) throw new BusinessRuleException("ALERT_THRESHOLD", "A move alert must be at most 100%");
    }

    static String describe(Kind kind, BigDecimal threshold) {
        String t = threshold.stripTrailingZeros().toPlainString();
        return switch (kind) {
            case PRICE_ABOVE -> "Price at or above " + t;
            case PRICE_BELOW -> "Price at or below " + t;
            case DAY_MOVE_UP -> "Rises " + t + "% or more in a day";
            case DAY_MOVE_DOWN -> "Falls " + t + "% or more in a day";
            case DAY_MOVE -> "Moves " + t + "% or more in a day (either way)";
        };
    }

    private static AlertView alertView(PriceAlert a) {
        return new AlertView(a.getId(), a.getKind(), a.getThreshold(), a.isActive(), a.getNote(), describe(a.getKind(), a.getThreshold()),
                a.getLastTriggeredAt(), a.getLastTriggeredPrice(), a.getLastTriggeredPriceDate(), a.getTriggerCount());
    }

    private void assertNameFree(Long userId, String name, Long exceptId) {
        String n = name.strip();
        if (lists.findForUser(userId).stream().anyMatch(w -> !w.getId().equals(exceptId) && w.getName().equalsIgnoreCase(n))) {
            throw new ConflictException("WATCHLIST_NAME_TAKEN", "You already have a watchlist called " + n);
        }
    }

    /** Someone else's watchlist is reported as not found, so its existence is not revealed. */
    private Watchlist ownedList(Long userId, Long id) {
        return lists.findById(id).filter(w -> w.getUserId().equals(userId) && w.getDeletedAt() == null)
                .orElseThrow(() -> new NotFoundException("Watchlist", id));
    }

    private WatchlistItem ownedItem(Long userId, Long itemId) {
        WatchlistItem i = items.findById(itemId).orElseThrow(() -> new NotFoundException("Watchlist item", itemId));
        try {
            ownedList(userId, i.getWatchlistId());
        } catch (NotFoundException e) {
            throw new NotFoundException("Watchlist item", itemId);
        }
        return i;
    }

    private PriceAlert ownedAlert(Long userId, Long alertId) {
        PriceAlert a = alerts.findById(alertId).orElseThrow(() -> new NotFoundException("Alert", alertId));
        try {
            ownedItem(userId, a.getItemId());
        } catch (NotFoundException e) {
            throw new NotFoundException("Alert", alertId);
        }
        return a;
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
