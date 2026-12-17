package com.familywealth.topup;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.IntradayQuotes;
import com.familywealth.notification.NotificationService;
import com.familywealth.notification.NotificationType;
import com.familywealth.transaction.domain.AssetType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Lumpsum Check: for index funds a user follows, today's move of the index they track (or of an ETF tracking the
 * same index), compared with the user's chosen drop. Signals only; nothing is ever bought.
 */
@Service
public class TopupService {
    private static final Logger log = LoggerFactory.getLogger(TopupService.class);
    private static final Set<AssetType> FUND_TYPES = EnumSet.of(AssetType.MUTUAL_FUND, AssetType.ETF);

    private final TopupRuleRepository rules;
    private final InstrumentRepository instruments;
    private final IntradayQuotes quotes;
    private final NotificationService notifications;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final ZoneId zone;

    public TopupService(TopupRuleRepository rules, InstrumentRepository instruments, IntradayQuotes quotes, NotificationService notifications,
                        AuditService audit, PlatformTransactionManager txm, @Value("${app.market-data.zone:Asia/Kolkata}") String zone) {
        this.rules = rules;
        this.instruments = instruments;
        this.quotes = quotes;
        this.notifications = notifications;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.zone = ZoneId.of(zone);
    }

    // ================================================================== views

    public record RuleRequest(@NotNull Long instrumentId, @NotNull TopupRule.ReferenceKind referenceKind, TrackedIndex indexCode, Long etfId,
                              @NotNull @DecimalMin("0.10") @DecimalMax("20") @Digits(integer = 2, fraction = 2) BigDecimal dropPct, Boolean active) {}

    public record IndexOption(TrackedIndex code, String label) {}

    public record SignalView(Long ruleId, Long fundId, String fundName, TopupRule.ReferenceKind referenceKind, TrackedIndex indexCode, Long etfId,
                             String referenceLabel, BigDecimal dropPct, boolean active, BigDecimal changePct, BigDecimal lastPrice,
                             Instant quotedAt, TopupSignals.Status status, boolean meetsRule, String note) {}

    public record Overview(boolean pricesConfigured, String problem, LocalDate today, List<SignalView> signals, List<IndexOption> indices,
                           List<String> notes) {}

    /** The signed-in user's rules with today's figures, most negative first. */
    @Transactional(readOnly = true)
    public Overview overview() {
        List<TopupRule> mine = rules.findByUserIdOrderByIdAsc(CurrentUser.get().userId());
        Map<Long, Instrument> ins = instrumentsFor(mine);
        Map<TopupRule, String> symbols = symbols(mine, ins);
        Map<String, IntradayQuotes.Quote> q = quotes.quotes(symbols.values().stream().filter(Objects::nonNull).toList());
        Instant now = Instant.now();
        List<SignalView> views = mine.stream().map(r -> view(r, ins, symbols.get(r), q, now)).sorted(MOST_NEGATIVE_FIRST).toList();
        return new Overview(quotes.configured(), quotes.problem(), now.atZone(zone).toLocalDate(), views,
                Arrays.stream(TrackedIndex.values()).map(i -> new IndexOption(i, i.label)).toList(),
                List.of("An index fund moves almost exactly like the index it tracks, so the index's move today is a close estimate of the fund's.",
                        "Prices are delayed (about 15 minutes) and the fund's own NAV is only published in the evening.",
                        "Mutual fund orders placed before 3 PM usually get today's NAV.",
                        "This is information to help you decide, not investment advice; the app never buys anything for you."));
    }

    private static final Comparator<SignalView> MOST_NEGATIVE_FIRST =
            Comparator.comparing(SignalView::changePct, Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(SignalView::fundName);

    private SignalView view(TopupRule r, Map<Long, Instrument> ins, String symbol, Map<String, IntradayQuotes.Quote> q, Instant now) {
        IntradayQuotes.Quote quote = symbol == null ? null : q.get(symbol);
        TopupSignals.Result res = TopupSignals.evaluate(quote, r.getDropPct(), quotes.configured(), now, zone);
        if (symbol == null && quotes.configured()) res = new TopupSignals.Result(TopupSignals.Status.MISSING, false, "The ETF chosen as the index has no exchange symbol.");
        boolean usable = res.status() == TopupSignals.Status.OK || res.status() == TopupSignals.Status.OLD;
        Instrument fund = ins.get(r.getInstrumentId());
        return new SignalView(r.getId(), r.getInstrumentId(), fund == null ? "Instrument " + r.getInstrumentId() : fund.getName(),
                r.getReferenceKind(), r.getIndexCode(), r.getReferenceInstrumentId(), referenceLabel(r, ins), r.getDropPct(), r.isActive(),
                usable ? quote.changePct() : null, usable ? quote.last() : null, quote == null ? null : quote.at(), res.status(),
                r.isActive() && res.meetsRule(), res.note());
    }

    private static String referenceLabel(TopupRule r, Map<Long, Instrument> ins) {
        if (r.getReferenceKind() == TopupRule.ReferenceKind.INDEX) return r.getIndexCode().label;
        Instrument etf = ins.get(r.getReferenceInstrumentId());
        return etf == null ? "ETF " + r.getReferenceInstrumentId() : etf.getName() + (etf.getSymbol() == null ? "" : " (" + etf.getSymbol() + ")");
    }

    // ================================================================== changes

    @Transactional
    public SignalView create(RuleRequest req) {
        Long me = CurrentUser.get().userId();
        if (rules.existsByUserIdAndInstrumentId(me, req.instrumentId())) {
            throw new ConflictException("TOPUP_RULE_EXISTS", "You already follow this fund; change its rule instead");
        }
        TopupRule r = new TopupRule(me);
        apply(r, req);
        rules.save(r);
        audit.record("TOPUP_RULE", r.getId(), "CREATE", null, Map.of("fund", r.getInstrumentId(), "dropPct", r.getDropPct()), null);
        return one(r);
    }

    @Transactional
    public SignalView update(Long id, RuleRequest req) {
        TopupRule r = mine(id);
        if (!r.getInstrumentId().equals(req.instrumentId()) && rules.existsByUserIdAndInstrumentId(r.getUserId(), req.instrumentId())) {
            throw new ConflictException("TOPUP_RULE_EXISTS", "You already follow this fund; change its rule instead");
        }
        apply(r, req);
        audit.record("TOPUP_RULE", id, "UPDATE", null, Map.of("fund", r.getInstrumentId(), "dropPct", r.getDropPct(), "active", r.isActive()), null);
        return one(r);
    }

    @Transactional
    public void delete(Long id) {
        TopupRule r = mine(id);
        rules.delete(r);
        audit.record("TOPUP_RULE", id, "DELETE", null, null, null);
    }

    private TopupRule mine(Long id) {
        return rules.findByIdAndUserId(id, CurrentUser.get().userId()).orElseThrow(() -> new NotFoundException("Lumpsum rule", id));
    }

    private void apply(TopupRule r, RuleRequest req) {
        Long household = CurrentUser.get().householdId();
        Instrument fund = instruments.findVisible(req.instrumentId(), household).orElseThrow(() -> new NotFoundException("Instrument", req.instrumentId()));
        if (!FUND_TYPES.contains(fund.getAssetType())) {
            throw new BusinessRuleException("TOPUP_NOT_A_FUND", "Choose a mutual fund or ETF; Lumpsum Check is for index funds");
        }
        if (req.referenceKind() == TopupRule.ReferenceKind.INDEX) {
            if (req.indexCode() == null) throw new BusinessRuleException("TOPUP_INDEX_REQUIRED", "Choose the index the fund tracks");
            r.followIndex(req.indexCode());
        } else {
            if (req.etfId() == null) throw new BusinessRuleException("TOPUP_ETF_REQUIRED", "Choose an ETF that tracks the same index");
            Instrument etf = instruments.findVisible(req.etfId(), household).orElseThrow(() -> new NotFoundException("Instrument", req.etfId()));
            if (etf.getAssetType() != AssetType.ETF || quotes.symbolOf(etf).isEmpty()) {
                throw new BusinessRuleException("TOPUP_ETF_INVALID", "The index stand-in must be an exchange-listed ETF with a symbol (for example JUNIORBEES on NSE)");
            }
            r.followEtf(etf.getId());
        }
        r.setInstrumentId(fund.getId());
        r.setDropPct(req.dropPct());
        r.setActive(req.active() == null || req.active());
    }

    private SignalView one(TopupRule r) {
        Map<Long, Instrument> ins = instrumentsFor(List.of(r));
        Map<TopupRule, String> sym = symbols(List.of(r), ins);
        String s = sym.get(r);
        return view(r, ins, s, s == null ? Map.of() : quotes.quotes(List.of(s)), Instant.now());
    }

    // ================================================================== the midday check

    public record CheckResult(int rules, int quoted, int alerts) {}

    /**
     * Checks every active rule once (normally at 12:00 on weekdays) and notifies each user whose fund meets their rule.
     * At most one alert per rule per day; nothing happens on a day without trading.
     */
    public CheckResult checkAll() {
        List<TopupRule> active = rules.findByActiveTrue();
        if (active.isEmpty() || !quotes.configured()) return new CheckResult(active.size(), 0, 0);
        Map<Long, Instrument> ins = instrumentsFor(active);
        Map<TopupRule, String> symbols = symbols(active, ins);
        Map<String, IntradayQuotes.Quote> q = quotes.quotes(symbols.values().stream().filter(Objects::nonNull).toList());
        Instant now = Instant.now();
        LocalDate today = now.atZone(zone).toLocalDate();
        int alerts = 0;
        for (TopupRule r : active) {
            IntradayQuotes.Quote quote = q.get(symbols.get(r));
            TopupSignals.Result res = TopupSignals.evaluate(quote, r.getDropPct(), true, now, zone);
            if (!res.meetsRule() || today.equals(r.getLastAlertedOn())) continue;
            try {
                Integer made = tx.execute(s -> {
                    TopupRule fresh = rules.findById(r.getId()).orElse(null);
                    if (fresh == null || !fresh.isActive() || today.equals(fresh.getLastAlertedOn())) return 0;
                    Instrument fund = ins.get(r.getInstrumentId());
                    String fundName = fund == null ? "Your index fund" : fund.getName();
                    String change = quote.changePct().stripTrailingZeros().toPlainString();
                    String title = fundName + ": its index is down " + change.replace("-", "") + "% today";
                    String body = referenceLabel(r, ins) + " is " + change + "% at " + quote.at().atZone(zone).toLocalTime().withSecond(0).withNano(0)
                            + " (delayed price), beyond your " + r.getDropPct().stripTrailingZeros().toPlainString() + "% rule. "
                            + "Orders placed before 3 PM usually get today's NAV. This is a signal, not advice.";
                    notifications.notify(r.getUserId(), NotificationType.TOPUP_SIGNAL, title, body, "/lumpsum", "topup:" + r.getId() + ":" + today);
                    fresh.setLastAlertedOn(today);
                    return 1;
                });
                alerts += made == null ? 0 : made;
            } catch (RuntimeException e) {
                log.error("Lumpsum check failed for rule {}", r.getId(), e);
            }
        }
        return new CheckResult(active.size(), q.size(), alerts);
    }

    // ================================================================== helpers

    private Map<Long, Instrument> instrumentsFor(List<TopupRule> list) {
        Set<Long> ids = new HashSet<>();
        list.forEach(r -> { ids.add(r.getInstrumentId()); if (r.getReferenceInstrumentId() != null) ids.add(r.getReferenceInstrumentId()); });
        return instruments.findAllById(ids).stream().collect(Collectors.toMap(Instrument::getId, Function.identity()));
    }

    private Map<TopupRule, String> symbols(List<TopupRule> list, Map<Long, Instrument> ins) {
        Map<TopupRule, String> out = new IdentityHashMap<>();
        for (TopupRule r : list) {
            if (r.getReferenceKind() == TopupRule.ReferenceKind.INDEX) out.put(r, r.getIndexCode().symbol);
            else {
                Instrument etf = ins.get(r.getReferenceInstrumentId());
                out.put(r, etf == null ? null : quotes.symbolOf(etf).orElse(null));
            }
        }
        return out;
    }
}
