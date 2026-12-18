package com.familywealth.notification;

import com.familywealth.auth.entity.Role;
import com.familywealth.auth.entity.User;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.config.AppProperties;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.holdings.entity.Holding;
import com.familywealth.holdings.repository.HoldingRepository;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.*;
import com.familywealth.notification.NotificationService.Outcome;
import com.familywealth.notification.NotificationService.PreferenceView;
import com.familywealth.sip.SipPlan;
import com.familywealth.sip.SipPlanRepository;
import com.familywealth.sip.SipSchedule;
import com.familywealth.snapshot.SnapshotService;
import com.familywealth.watchlist.PriceHistory;
import com.familywealth.watchlist.WatchlistMath;
import com.familywealth.watchlist.WatchlistMath.Change;
import com.familywealth.watchlist.WatchlistMath.PricePoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Produces notifications from portfolio data: big moves, NAV updates, the daily summary, missing prices,
 * SIP reminders and refresh failures. Each user only hears about family members they are allowed to see,
 * and each check is idempotent (dedupe keys), so running it again never notifies twice.
 */
@Service
public class NotificationChecks {
    private static final Logger log = LoggerFactory.getLogger(NotificationChecks.class);
    private static final Set<DataQuality> NOT_FRESH = EnumSet.of(DataQuality.STALE, DataQuality.MISSING, DataQuality.INVALID);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    /** A "day" move is only reported while it is news. */
    private static final int MOVE_MAX_AGE_DAYS = 4;

    private final UserRepository users;
    private final AccessControlService access;
    private final HoldingRepository holdings;
    private final InstrumentRepository instruments;
    private final FamilyMemberRepository members;
    private final PriceLookupService quotes;
    private final PriceHistory history;
    private final SnapshotService snapshots;
    private final SipPlanRepository sips;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final Clock clock;

    public NotificationChecks(UserRepository users, AccessControlService access, HoldingRepository holdings, InstrumentRepository instruments,
                              FamilyMemberRepository members, PriceLookupService quotes, PriceHistory history, SnapshotService snapshots,
                              SipPlanRepository sips, NotificationService notifications, PlatformTransactionManager txManager, AppProperties props) {
        this.users = users;
        this.access = access;
        this.holdings = holdings;
        this.instruments = instruments;
        this.members = members;
        this.quotes = quotes;
        this.history = history;
        this.snapshots = snapshots;
        this.sips = sips;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = Clock.system(ZoneId.of(props.marketData().zone()));
    }

    public record Counts(int users, int created) {}

    // ================================================================== after a price refresh

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPricesUpdated(PricesUpdatedEvent e) {
        try {
            Counts c = priceMovements(e.instrumentIds());
            if (c.created() > 0) log.info("Notifications after {} price update: {} created", e.source(), c.created());
        } catch (RuntimeException ex) {
            log.error("Price-movement notifications failed", ex);       // never fail the refresh because of notifications
        }
    }

    /** Big moves in held stocks/funds and, once a day, "NAVs updated" for held funds. */
    public Counts priceMovements(Set<Long> updated) {
        if (updated == null || updated.isEmpty()) return new Counts(0, 0);
        LocalDate today = LocalDate.now(clock);
        Map<Long, List<PricePoint>> hist = new HashMap<>();
        Map<Long, PriceQuote> latest = new HashMap<>();
        Map<Long, Instrument> ins = new HashMap<>();
        int created = 0, people = 0;
        for (User u : users.findAll()) {
            if (!u.isEnabled()) continue;
            Set<Long> visible = visibleFor(u);
            if (visible.isEmpty()) continue;
            Map<Long, List<Holding>> held = holdings.findByMembers(visible).stream()
                    .filter(h -> h.getQuantity().signum() != 0 && updated.contains(h.getInstrumentId()))
                    .collect(Collectors.groupingBy(Holding::getInstrumentId));
            if (held.isEmpty()) continue;
            people++;
            Set<Long> missing = held.keySet().stream().filter(id -> !latest.containsKey(id)).collect(Collectors.toSet());
            if (!missing.isEmpty()) {
                hist.putAll(history.since(missing, today.minusDays(20)));
                latest.putAll(quotes.latest(missing));
                instruments.findAllById(missing).forEach(i -> ins.put(i.getId(), i));
            }
            created += inTx(() -> movementsFor(u, held, hist, latest, ins, today));
        }
        return new Counts(people, created);
    }

    private int movementsFor(User u, Map<Long, List<Holding>> held, Map<Long, List<PricePoint>> hist, Map<Long, PriceQuote> latest,
                             Map<Long, Instrument> ins, LocalDate today) {
        PreferenceView move = notifications.preference(u.getId(), NotificationType.STOCK_MOVEMENT);
        int created = 0;
        List<String> navLines = new ArrayList<>();
        LocalDate navDate = null;
        for (Long id : held.keySet()) {
            PriceQuote q = latest.get(id);
            List<PricePoint> points = hist.getOrDefault(id, List.of());
            if (q == null || NOT_FRESH.contains(q.effectiveQuality()) || points.isEmpty() || !points.getLast().date().equals(q.priceDate())) continue;
            if (ChronoUnit.DAYS.between(q.priceDate(), today) > MOVE_MAX_AGE_DAYS) continue;
            Instrument i = ins.get(id);
            String name = i == null ? "Instrument " + id : i.getName();
            Optional<Change> day = WatchlistMath.dayChange(points);
            if (day.isPresent() && day.get().pct() != null && move.threshold() != null && day.get().pct().abs().compareTo(move.threshold()) >= 0) {
                BigDecimal pct = day.get().pct();
                String title = name + (pct.signum() >= 0 ? " rose " : " fell ") + pct.abs().toPlainString() + "% to " + money(q.price(), 4);
                String body = "Change from " + day.get().fromDate().format(DAY) + " to " + q.priceDate().format(DAY) + ". Held by " + holders(held.get(id))
                        + ". Your alert level is " + move.threshold().stripTrailingZeros().toPlainString() + "%.";
                if (notifications.notify(u.getId(), NotificationType.STOCK_MOVEMENT, title, body, "/holdings/all", "move:" + id + ":" + q.priceDate()) == Outcome.CREATED) created++;
            }
            if (i != null && i.getAssetType().isMutualFund()) {
                navLines.add(name + ": " + money(q.price(), 4) + day.map(c -> c.pct() == null ? "" : " (" + (c.pct().signum() >= 0 ? "+" : "−") + c.pct().abs().toPlainString() + "%)").orElse(""));
                if (navDate == null || q.priceDate().isAfter(navDate)) navDate = q.priceDate();
            }
        }
        if (!navLines.isEmpty()) {
            Collections.sort(navLines);
            String body = String.join("\n", navLines.subList(0, Math.min(8, navLines.size()))) + (navLines.size() > 8 ? "\n… and " + (navLines.size() - 8) + " more" : "");
            if (notifications.notify(u.getId(), NotificationType.NAV_UPDATE, "NAVs updated for " + navLines.size() + " fund(s) you hold",
                    body, "/holdings/mutual-funds", "nav:" + navDate) == Outcome.CREATED) created++;
        }
        return created;
    }

    // ================================================================== refresh failures (administrators)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRunFinished(MarketDataRunFinishedEvent e) {
        if (!"FAILED".equals(e.status()) && e.failed() == 0) return;
        try {
            String title = "Market data " + e.type().toLowerCase(Locale.ROOT) + " refresh " + ("FAILED".equals(e.status()) ? "failed" : "partly failed")
                    + ": " + e.failed() + " of " + e.requested() + " not updated";
            String body = (e.firstProblem() == null ? "" : e.firstProblem() + "\n") + "Affected holdings keep their last known price and are marked as such.";
            for (User u : users.findAll()) {
                if (u.isEnabled() && u.getRoles().contains(Role.PLATFORM_ADMIN)) {
                    inTx(() -> notifications.notify(u.getId(), NotificationType.PROVIDER_FAILURE, title, body, "/admin/market-data", "run:" + e.runId()) == Outcome.CREATED ? 1 : 0);
                }
            }
        } catch (RuntimeException ex) {
            log.error("Refresh-failure notifications failed", ex);
        }
    }

    // ================================================================== end of day

    /** Daily summary, big portfolio move and missing prices, for every user. */
    public Counts endOfDay() {
        int created = 0, people = 0;
        for (User u : users.findAll()) {
            if (!u.isEnabled()) continue;
            Set<Long> visible = visibleFor(u);
            if (visible.isEmpty()) continue;
            people++;
            try {
                created += inTx(() -> endOfDayFor(u, visible));
            } catch (RuntimeException ex) {
                log.error("End-of-day notifications failed for user {}", u.getId(), ex);
            }
        }
        return new Counts(people, created);
    }

    private int endOfDayFor(User u, Set<Long> visible) {
        List<Holding> open = holdings.findByMembers(visible).stream().filter(h -> h.getQuantity().signum() != 0).toList();
        if (open.isEmpty()) return 0;
        int created = 0;
        SnapshotService.DayChange dc = snapshots.dayChange(visible);
        String change = dc.changePct() == null ? "no earlier value to compare"
                : (dc.changeBase().signum() >= 0 ? "+" : "−") + money(dc.changeBase().abs(), 0) + " (" + (dc.changePct().signum() >= 0 ? "+" : "−") + dc.changePct().abs().toPlainString() + "%)";
        String caveat = dc.complete() ? "" : " " + dc.note();
        if (notifications.notify(u.getId(), NotificationType.DAILY_SUMMARY, "Portfolio " + money(dc.marketValueBase(), 0) + " · " + change,
                "Change since " + dc.previousDate().format(DAY) + ", from total profit and loss (purchases and sales do not count as gains)." + caveat,
                "/", "daily:" + dc.date()) == Outcome.CREATED) created++;

        PreferenceView pm = notifications.preference(u.getId(), NotificationType.PORTFOLIO_MOVEMENT);
        if (dc.changePct() != null && pm.threshold() != null && dc.changePct().abs().compareTo(pm.threshold()) >= 0) {
            if (notifications.notify(u.getId(), NotificationType.PORTFOLIO_MOVEMENT,
                    "Portfolio " + (dc.changePct().signum() >= 0 ? "rose " : "fell ") + dc.changePct().abs().toPlainString() + "% today",
                    change + " since " + dc.previousDate().format(DAY) + ". Your alert level is " + pm.threshold().stripTrailingZeros().toPlainString() + "%." + caveat,
                    "/analytics", "pmove:" + dc.date()) == Outcome.CREATED) created++;
        }

        Set<Long> ids = open.stream().map(Holding::getInstrumentId).collect(Collectors.toCollection(TreeSet::new));
        Map<Long, PriceQuote> q = quotes.latest(ids);
        List<Long> unpriced = ids.stream().filter(id -> q.get(id) == null || NOT_FRESH.contains(q.get(id).effectiveQuality())).toList();
        if (!unpriced.isEmpty()) {
            Map<Long, Instrument> ins = instruments.findAllById(unpriced).stream().collect(Collectors.toMap(Instrument::getId, Function.identity()));
            List<String> names = unpriced.stream().map(id -> {
                Instrument i = ins.get(id);
                PriceQuote p = q.get(id);
                return (i == null ? "Instrument " + id : i.getName()) + (p == null ? " (no price)" : " (last " + p.priceDate().format(DAY) + ")");
            }).sorted().toList();
            String body = String.join("\n", names.subList(0, Math.min(8, names.size()))) + (names.size() > 8 ? "\n… and " + (names.size() - 8) + " more" : "")
                    + "\nThey are left out of totals until a current price arrives.";
            boolean admin = u.getRoles().contains(Role.PLATFORM_ADMIN);
            // Only when the set of unpriced holdings changes, not every day.
            if (notifications.notify(u.getId(), NotificationType.MISSING_MARKET_DATA, unpriced.size() + " holding(s) have no current price", body,
                    admin ? "/admin/market-data" : "/holdings/all", "missing:" + Integer.toHexString(unpriced.hashCode())) == Outcome.CREATED) created++;
        }
        return created;
    }

    // ================================================================== SIP reminders

    public Counts sipReminders() {
        LocalDate today = LocalDate.now(clock);
        int created = 0, people = 0;
        for (User u : users.findAll()) {
            if (!u.isEnabled()) continue;
            Set<Long> visible = visibleFor(u);
            if (visible.isEmpty()) continue;
            List<SipPlan> plans = sips.findActiveForMembers(visible).stream().filter(p -> p.getStatus() == SipPlan.Status.ACTIVE).toList();
            if (plans.isEmpty()) continue;
            people++;
            created += inTx(() -> sipRemindersFor(u, plans, today));
        }
        return new Counts(people, created);
    }

    private int sipRemindersFor(User u, List<SipPlan> plans, LocalDate today) {
        PreferenceView pref = notifications.preference(u.getId(), NotificationType.UPCOMING_SIP);
        int days = pref.threshold() == null ? 3 : pref.threshold().intValue();
        Map<Long, Instrument> ins = instruments.findAllById(plans.stream().map(SipPlan::getInstrumentId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Instrument::getId, Function.identity()));
        Map<Long, String> names = members.findAllById(plans.stream().map(SipPlan::getFamilyMemberId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(FamilyMember::getId, FamilyMember::getFullName));
        int created = 0;
        for (SipPlan p : plans) {
            var plan = new SipSchedule.Plan(p.getFrequency(), p.getDayOfMonth(), p.getDayOfWeek(), p.getStartDate(), p.getEndDate(), p.getAmount(), p.getStepUpPct());
            for (var due : SipSchedule.upcoming(plan, today.minusDays(1), 3)) {
                if (due.date().isAfter(today.plusDays(days))) break;
                Instrument i = ins.get(p.getInstrumentId());
                String when = due.date().equals(today) ? "today" : due.date().equals(today.plusDays(1)) ? "tomorrow" : "on " + due.date().format(DAY);
                if (notifications.notify(u.getId(), NotificationType.UPCOMING_SIP,
                        "SIP of " + money(due.amount(), 0) + " in " + (i == null ? "a fund" : i.getName()) + " due " + when,
                        "For " + names.getOrDefault(p.getFamilyMemberId(), "a family member") + ". Keep enough balance in the bank account linked to the mandate. "
                                + "This app does not place the order; it tracks the instalment once it appears in your statement.",
                        "/sips", "sip:" + p.getId() + ":" + due.date()) == Outcome.CREATED) created++;
            }
        }
        return created;
    }

    // ================================================================== helpers

    private Set<Long> visibleFor(User u) {
        return access.visibleMemberIdsFor(u.getId(), u.getRoles().contains(Role.ADMIN), u.getLinkedMemberId(), u.getHouseholdId());
    }

    private String holders(List<Holding> hs) {
        Set<Long> ids = hs.stream().map(Holding::getFamilyMemberId).collect(Collectors.toSet());
        return members.findAllById(ids).stream().map(FamilyMember::getFullName).sorted().collect(Collectors.joining(", "));
    }

    private int inTx(java.util.function.IntSupplier work) {
        Integer r = tx.execute(s -> work.getAsInt());
        return r == null ? 0 : r;
    }

    /** Rupees with Indian digit grouping (12,34,568), which java.text cannot produce. */
    public static String money(BigDecimal v, int maxDecimals) {
        int scale = maxDecimals == 0 ? 0 : Math.min(Math.max(v.stripTrailingZeros().scale(), 2), maxDecimals);
        String plain = v.abs().setScale(scale, RoundingMode.HALF_UP).toPlainString();
        int dot = plain.indexOf('.');
        String whole = dot < 0 ? plain : plain.substring(0, dot), frac = dot < 0 ? "" : plain.substring(dot);
        StringBuilder sb = new StringBuilder();
        int n = whole.length();
        for (int i = 0; i < n; i++) {
            int fromEnd = n - i;
            sb.append(whole.charAt(i));
            if (fromEnd > 1 && (fromEnd == 4 || (fromEnd > 4 && (fromEnd - 4) % 2 == 0))) sb.append(',');
        }
        return (v.signum() < 0 ? "−₹" : "₹") + sb + frac;
    }
}
