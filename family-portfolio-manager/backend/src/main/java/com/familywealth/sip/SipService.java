package com.familywealth.sip;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.holdings.dto.PortfolioDtos.HoldingView;
import com.familywealth.holdings.service.PortfolioValuationService;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.sip.SipPlan.Frequency;
import com.familywealth.sip.SipPlan.Status;
import com.familywealth.sip.SipSchedule.*;
import com.familywealth.transaction.domain.TransactionEffect;
import com.familywealth.transaction.domain.TransactionType;
import com.familywealth.transaction.dto.TransactionDtos.PostingResult;
import com.familywealth.transaction.dto.TransactionDtos.TransactionRequest;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import com.familywealth.transaction.service.PostingContext;
import com.familywealth.transaction.service.TransactionProcessingService;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * SIP plans: what the family has committed to invest regularly, checked against what the ledger shows was
 * actually bought. This only tracks plans; it never places orders. Recording an instalment posts an
 * ordinary purchase through {@link TransactionProcessingService}.
 */
@Service
@Transactional(readOnly = true)
public class SipService {
    private static final int HISTORY_MONTHS = 12;
    private static final int STILL_RUNNING_DAYS = 45;

    private final SipPlanRepository plans;
    private final SipPauseRepository pauses;
    private final LedgerTransactionRepository ledger;
    private final TransactionProcessingService processing;
    private final PortfolioValuationService valuation;
    private final AccessControlService access;
    private final FamilyMemberRepository members;
    private final InvestmentAccountRepository accounts;
    private final InstrumentRepository instruments;
    private final AuditService audit;

    public SipService(SipPlanRepository plans, SipPauseRepository pauses, LedgerTransactionRepository ledger, TransactionProcessingService processing,
                      PortfolioValuationService valuation, AccessControlService access, FamilyMemberRepository members,
                      InvestmentAccountRepository accounts, InstrumentRepository instruments, AuditService audit) {
        this.plans = plans;
        this.pauses = pauses;
        this.ledger = ledger;
        this.processing = processing;
        this.valuation = valuation;
        this.access = access;
        this.members = members;
        this.accounts = accounts;
        this.instruments = instruments;
        this.audit = audit;
    }

    // ================================================================== views

    public record PlanRequest(
            @NotNull Long familyMemberId, @NotNull Long accountId, @NotNull Long instrumentId,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 4) BigDecimal amount,
            @NotNull Frequency frequency,
            @Min(1) @Max(28) Integer dayOfMonth,
            @Min(1) @Max(7) Integer dayOfWeek,
            @NotNull LocalDate startDate, LocalDate endDate,
            @DecimalMin("0") @DecimalMax("100") BigDecimal stepUpPct,
            @Size(max = 500) String notes) {}

    public record RecordRequest(
            @NotNull LocalDate dueDate, @NotNull @PastOrPresent LocalDate tradeDate,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal amount,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal units,
            @DecimalMin("0") BigDecimal charges) {}

    public record InstalmentView(LocalDate dueDate, BigDecimal expectedAmount, InstalmentStatus status, Long transactionId,
                                 LocalDate paidOn, BigDecimal paidAmount) {}

    public record PlanView(Long id, Long familyMemberId, String memberName, Long accountId, String accountName, Long instrumentId,
                           String instrumentName, boolean mutualFund, BigDecimal amount, BigDecimal currentAmount, Frequency frequency,
                           Integer dayOfMonth, Integer dayOfWeek, LocalDate startDate, LocalDate endDate, BigDecimal stepUpPct,
                           Status status, String notes, LocalDate pausedSince, BigDecimal monthlyEquivalent,
                           InstalmentView nextDue, int paid, int missed, int skipped, int dueNow,
                           BigDecimal investedThroughPlan, BigDecimal holdingCost, BigDecimal holdingValue, BigDecimal holdingGain,
                           List<InstalmentView> recent, List<InstalmentView> upcoming) {}

    public record DueItem(Long planId, String instrumentName, String memberName, LocalDate dueDate, BigDecimal amount, InstalmentStatus status) {}

    public record Suggestion(Long familyMemberId, String memberName, Long accountId, String accountName, Long instrumentId,
                             String instrumentName, BigDecimal amount, int dayOfMonth, LocalDate firstPurchase, LocalDate lastPurchase,
                             int purchases, boolean stillRunning) {}

    public record Overview(BigDecimal monthlyCommitment, int activePlans, int pausedPlans, int missedLast12Months,
                           List<DueItem> dueSoon, List<DueItem> attention, List<PlanView> plans, List<Suggestion> suggestions, List<String> notes) {}

    // ================================================================== reads

    /** Scope must already be access-checked. */
    public Overview overview(Set<Long> scope, LocalDate today) {
        List<SipPlan> list = plans.findActiveForMembers(scope);
        Map<Long, List<SipPause>> pauseMap = pausesOf(list);
        Lookups lk = lookups(list.stream().map(SipPlan::getFamilyMemberId).toList(), list.stream().map(SipPlan::getAccountId).toList(),
                list.stream().map(SipPlan::getInstrumentId).toList());
        Map<String, HoldingView> holdings = valuation.holdings(new PortfolioValuationService.Scope(scope, null, null, false)).stream()
                .collect(Collectors.toMap(h -> key(h.familyMemberId(), h.accountId(), h.instrumentId()), h -> h, (a, b) -> a));

        List<PlanView> views = list.stream().map(p -> view(p, pauseMap.getOrDefault(p.getId(), List.of()), lk,
                holdings.get(key(p.getFamilyMemberId(), p.getAccountId(), p.getInstrumentId())), today)).toList();

        BigDecimal monthly = views.stream().filter(v -> v.status() == Status.ACTIVE).map(PlanView::monthlyEquivalent)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<DueItem> dueSoon = new ArrayList<>(), attention = new ArrayList<>();
        for (PlanView v : views) {
            if (v.nextDue() != null && !v.nextDue().dueDate().isAfter(today.plusDays(30))) {
                dueSoon.add(new DueItem(v.id(), v.instrumentName(), v.memberName(), v.nextDue().dueDate(), v.nextDue().expectedAmount(), v.nextDue().status()));
            }
            for (InstalmentView i : v.recent()) {
                if (i.status() == InstalmentStatus.DUE || (i.status() == InstalmentStatus.MISSED && i.dueDate().isAfter(today.minusDays(60)))) {
                    attention.add(new DueItem(v.id(), v.instrumentName(), v.memberName(), i.dueDate(), i.expectedAmount(), i.status()));
                }
            }
        }
        dueSoon.sort(Comparator.comparing(DueItem::dueDate));
        attention.sort(Comparator.comparing(DueItem::dueDate).reversed());

        List<String> notes = List.of(
                "This app tracks SIPs; it does not place orders. Instalments are matched to purchases in your ledger "
                        + "from " + SipSchedule.MATCH_DAYS_BEFORE + " days before to " + SipSchedule.MATCH_DAYS_AFTER + " days after the due date, within 2% of the amount.",
                "An instalment is marked missed when no matching purchase is found " + SipSchedule.MATCH_DAYS_AFTER + " days after it was due; "
                        + "instalments due while a plan was paused are shown as skipped.",
                "Holding value covers every unit of the scheme in that account, including purchases outside the plan.");
        return new Overview(monthly, (int) views.stream().filter(v -> v.status() == Status.ACTIVE).count(),
                (int) views.stream().filter(v -> v.status() == Status.PAUSED).count(),
                views.stream().mapToInt(PlanView::missed).sum(), dueSoon, attention, views, suggestions(scope, list, today), notes);
    }

    public PlanView get(Long id, LocalDate today) {
        SipPlan p = load(id);
        access.assertCanView(p.getFamilyMemberId());
        Lookups lk = lookups(List.of(p.getFamilyMemberId()), List.of(p.getAccountId()), List.of(p.getInstrumentId()));
        HoldingView h = valuation.holdings(new PortfolioValuationService.Scope(List.of(p.getFamilyMemberId()), p.getAccountId(), null, false)).stream()
                .filter(x -> x.instrumentId().equals(p.getInstrumentId())).findFirst().orElse(null);
        return view(p, pauses.findBySipPlanIdInOrderByFromDate(List.of(p.getId())), lk, h, today);
    }

    /** Full schedule since the start (for the detail view). */
    public List<InstalmentView> history(Long id, LocalDate today) {
        SipPlan p = load(id);
        access.assertCanView(p.getFamilyMemberId());
        return instalments(p, pauses.findBySipPlanIdInOrderByFromDate(List.of(p.getId())), today).stream().map(SipService::iv).toList();
    }

    private PlanView view(SipPlan p, List<SipPause> pz, Lookups lk, HoldingView h, LocalDate today) {
        Plan plan = plan(p);
        List<Instalment> all = instalments(p, pz, today);
        LocalDate since = today.minusMonths(HISTORY_MONTHS);
        List<Instalment> window = all.stream().filter(i -> i.dueDate().isAfter(since)).toList();
        List<InstalmentView> recent = window.stream().sorted(Comparator.comparing(Instalment::dueDate).reversed()).map(SipService::iv).toList();

        InstalmentView next = null;
        List<InstalmentView> upcoming = List.of();
        if (p.getStatus() == Status.ACTIVE) {
            Optional<Instalment> open = all.stream().filter(i -> i.status() == InstalmentStatus.DUE).findFirst();
            upcoming = SipSchedule.upcoming(plan, today, 3).stream()
                    .map(d -> new InstalmentView(d.date(), d.amount(), InstalmentStatus.UPCOMING, null, null, null)).toList();
            next = open.map(SipService::iv).orElse(upcoming.isEmpty() ? null : upcoming.getFirst());
        }
        LocalDate pausedSince = pz.stream().filter(x -> x.getUntilDate() == null).map(SipPause::getFromDate).findFirst().orElse(null);
        BigDecimal invested = all.stream().filter(i -> i.status() == InstalmentStatus.PAID).map(Instalment::paidAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal value = h == null ? null : h.marketValueBase();      // null when unpriced: never shown as zero
        BigDecimal cost = h == null ? null : h.costBasisBase();
        Instrument ins = lk.instruments.get(p.getInstrumentId());
        return new PlanView(p.getId(), p.getFamilyMemberId(), name(lk.members.get(p.getFamilyMemberId())), p.getAccountId(),
                lk.accounts.containsKey(p.getAccountId()) ? lk.accounts.get(p.getAccountId()).getName() : null, p.getInstrumentId(),
                ins == null ? null : ins.getName(), ins != null && ins.getAssetType().isMutualFund(), p.getAmount(),
                SipSchedule.amountOn(plan, today.isBefore(p.getStartDate()) ? p.getStartDate() : today), p.getFrequency(), p.getDayOfMonth(),
                p.getDayOfWeek(), p.getStartDate(), p.getEndDate(), p.getStepUpPct(), p.getStatus(), p.getNotes(), pausedSince,
                monthlyEquivalent(p.getFrequency(), SipSchedule.amountOn(plan, today.isBefore(p.getStartDate()) ? p.getStartDate() : today)),
                next, count(window, InstalmentStatus.PAID), count(window, InstalmentStatus.MISSED), count(window, InstalmentStatus.SKIPPED),
                count(window, InstalmentStatus.DUE), invested, cost, value, value == null || cost == null ? null : value.subtract(cost),
                recent, upcoming);
    }

    private List<Instalment> instalments(SipPlan p, List<SipPause> pz, LocalDate today) {
        Plan plan = plan(p);
        LocalDate upTo = p.getStatus() == Status.STOPPED && p.getEndDate() != null && p.getEndDate().isBefore(today) ? p.getEndDate() : today;
        List<Due> dues = SipSchedule.dues(plan, upTo);
        List<Purchase> purchases = purchases(p.getFamilyMemberId(), p.getAccountId(), p.getInstrumentId());
        List<Pause> pauseList = pz.stream().map(x -> new Pause(x.getFromDate(), x.getUntilDate())).toList();
        return SipSchedule.match(dues, purchases, pauseList, today);
    }

    private List<Purchase> purchases(Long member, Long account, Long instrument) {
        return ledger.findActiveForPosition(member, account, instrument).stream()
                .filter(t -> t.getType().effect() == TransactionEffect.ACQUIRE && t.getType() != TransactionType.SWITCH_IN)
                // SIP_PURCHASE first so a tagged SIP wins a tie against another purchase on the same day
                .sorted(Comparator.comparing((LedgerTransaction t) -> t.getType() != TransactionType.SIP_PURCHASE).thenComparing(LedgerTransaction::getTradeDate))
                .map(t -> new Purchase(t.getId(), t.getTradeDate(), paid(t)))
                .toList();
    }

    /** What left the bank for this purchase: amount plus stamp duty and charges. */
    private static BigDecimal paid(LedgerTransaction t) {
        if (t.getNetAmount() != null) return t.getNetAmount().abs();
        BigDecimal g = t.getGrossAmount() == null ? BigDecimal.ZERO : t.getGrossAmount();
        return g.add(t.getCharges() == null ? BigDecimal.ZERO : t.getCharges()).add(t.getTaxes() == null ? BigDecimal.ZERO : t.getTaxes());
    }

    /** Monthly SIP-like purchase patterns that are not already tracked as a plan. */
    private List<Suggestion> suggestions(Set<Long> scope, List<SipPlan> existing, LocalDate today) {
        Set<String> tracked = existing.stream().map(p -> key(p.getFamilyMemberId(), p.getAccountId(), p.getInstrumentId())).collect(Collectors.toSet());
        Map<String, List<LedgerTransaction>> groups = ledger.findActiveByMembers(scope).stream()
                .filter(t -> t.getInstrumentId() != null && t.getType().effect() == TransactionEffect.ACQUIRE && t.getType() != TransactionType.SWITCH_IN)
                .collect(Collectors.groupingBy(t -> key(t.getFamilyMemberId(), t.getAccountId(), t.getInstrumentId()), LinkedHashMap::new, Collectors.toList()));
        List<Object[]> found = new ArrayList<>();
        groups.forEach((k, txs) -> {
            if (tracked.contains(k) || txs.size() < 3) return;
            SipSchedule.detectMonthly(txs.stream().map(t -> new Purchase(t.getId(), t.getTradeDate(), paid(t))).toList())
                    .ifPresent(d -> found.add(new Object[]{txs.getFirst(), d}));
        });
        if (found.isEmpty()) return List.of();
        Lookups lk = lookups(found.stream().map(o -> ((LedgerTransaction) o[0]).getFamilyMemberId()).toList(),
                found.stream().map(o -> ((LedgerTransaction) o[0]).getAccountId()).toList(),
                found.stream().map(o -> ((LedgerTransaction) o[0]).getInstrumentId()).toList());
        return found.stream().map(o -> {
            LedgerTransaction t = (LedgerTransaction) o[0];
            Detected d = (Detected) o[1];
            Instrument ins = lk.instruments.get(t.getInstrumentId());
            return new Suggestion(t.getFamilyMemberId(), name(lk.members.get(t.getFamilyMemberId())), t.getAccountId(),
                    lk.accounts.containsKey(t.getAccountId()) ? lk.accounts.get(t.getAccountId()).getName() : null, t.getInstrumentId(),
                    ins == null ? null : ins.getName(), d.amount(), d.dayOfMonth(), d.start(), d.lastPurchase(), d.purchases(),
                    !d.lastPurchase().isBefore(today.minusDays(STILL_RUNNING_DAYS)));
        }).sorted(Comparator.comparing(Suggestion::stillRunning).reversed().thenComparing(Suggestion::lastPurchase, Comparator.reverseOrder())).toList();
    }

    // ================================================================== writes

    @Transactional
    public PlanView create(PlanRequest r, LocalDate today) {
        validate(r);
        SipPlan p = new SipPlan();
        apply(p, r);
        p.setCreatedBy(CurrentUser.idOrNull());
        plans.saveAndFlush(p);
        audit.record("SIP_PLAN", p.getId(), "CREATE", null, snapshot(p), null);
        return get(p.getId(), today);
    }

    @Transactional
    public PlanView update(Long id, PlanRequest r, LocalDate today) {
        SipPlan p = load(id);
        access.assertCanEdit(p.getFamilyMemberId());
        if (p.getStatus() == Status.STOPPED) throw new BusinessRuleException("SIP_STOPPED", "A stopped SIP cannot be edited");
        validate(r);
        Map<String, Object> before = snapshot(p);
        apply(p, r);
        plans.saveAndFlush(p);
        audit.record("SIP_PLAN", p.getId(), "UPDATE", before, snapshot(p), null);
        return get(p.getId(), today);
    }

    @Transactional
    public PlanView pause(Long id, LocalDate today) {
        SipPlan p = editable(id);
        if (p.getStatus() != Status.ACTIVE) throw new BusinessRuleException("SIP_NOT_ACTIVE", "Only an active SIP can be paused");
        p.setStatus(Status.PAUSED);
        pauses.save(new SipPause(p.getId(), today));
        audit.record("SIP_PLAN", p.getId(), "PAUSE", null, Map.of("from", today), null);
        return get(p.getId(), today);
    }

    @Transactional
    public PlanView resume(Long id, LocalDate today) {
        SipPlan p = editable(id);
        if (p.getStatus() != Status.PAUSED) throw new BusinessRuleException("SIP_NOT_PAUSED", "Only a paused SIP can be resumed");
        p.setStatus(Status.ACTIVE);
        pauses.findBySipPlanIdInOrderByFromDate(List.of(p.getId())).stream().filter(x -> x.getUntilDate() == null).forEach(x -> x.end(today));
        audit.record("SIP_PLAN", p.getId(), "RESUME", null, Map.of("on", today), null);
        return get(p.getId(), today);
    }

    @Transactional
    public PlanView stop(Long id, LocalDate today) {
        SipPlan p = editable(id);
        if (p.getStatus() == Status.STOPPED) throw new BusinessRuleException("SIP_STOPPED", "This SIP is already stopped");
        Map<String, Object> before = snapshot(p);
        pauses.findBySipPlanIdInOrderByFromDate(List.of(p.getId())).stream().filter(x -> x.getUntilDate() == null).forEach(x -> x.end(today));
        p.setStatus(Status.STOPPED);
        if (p.getEndDate() == null || p.getEndDate().isAfter(today)) p.setEndDate(today.isBefore(p.getStartDate()) ? p.getStartDate() : today);
        audit.record("SIP_PLAN", p.getId(), "STOP", before, snapshot(p), null);
        return get(p.getId(), today);
    }

    /** Removes the plan only; the purchases in the ledger are untouched. */
    @Transactional
    public void delete(Long id) {
        SipPlan p = editable(id);
        p.setDeletedAt(Instant.now());
        audit.record("SIP_PLAN", p.getId(), "DELETE", snapshot(p), null, null);
    }

    /**
     * Records an instalment the user has already paid at their AMC/broker, as a purchase in the ledger.
     * The idempotency key makes a double-click record it once.
     */
    @Transactional
    public PostingResult record(Long id, RecordRequest r) {
        SipPlan p = editable(id);
        Instrument ins = instruments.findById(p.getInstrumentId()).orElseThrow(() -> new NotFoundException("Instrument", p.getInstrumentId()));
        if (r.tradeDate().isBefore(p.getStartDate())) throw new BusinessRuleException("SIP_BEFORE_START", "The purchase date is before the SIP started");
        TransactionType type = ins.getAssetType().isMutualFund() ? TransactionType.SIP_PURCHASE : TransactionType.BUY;
        BigDecimal charges = r.charges() == null ? BigDecimal.ZERO : r.charges();
        TransactionRequest tx = new TransactionRequest(p.getFamilyMemberId(), p.getAccountId(), p.getInstrumentId(), type, r.tradeDate(), null,
                r.units(), null, r.amount(), charges.signum() == 0 ? null : charges, null, null, null, null, null, null,
                "SIP instalment due " + r.dueDate());
        return processing.post(tx, PostingContext.manual("sip:" + p.getId() + ":" + r.dueDate()));
    }

    // ================================================================== helpers

    private void validate(PlanRequest r) {
        access.assertCanEdit(r.familyMemberId());
        InvestmentAccount a = accounts.findById(r.accountId()).orElseThrow(() -> new NotFoundException("Account", r.accountId()));
        if (!a.isOwnedBy(r.familyMemberId())) throw new BusinessRuleException("ACCOUNT_NOT_OWNED", "That account does not belong to this family member");
        instruments.findVisible(r.instrumentId(), com.familywealth.auth.security.CurrentUser.get().householdId()).orElseThrow(() -> new NotFoundException("Instrument", r.instrumentId()));
        if (r.frequency() == Frequency.WEEKLY && r.dayOfWeek() == null) throw new BusinessRuleException("SIP_DAY", "Choose the day of the week");
        if (r.frequency() != Frequency.WEEKLY && r.dayOfMonth() == null) throw new BusinessRuleException("SIP_DAY", "Choose the day of the month (1 to 28)");
        if (r.endDate() != null && r.endDate().isBefore(r.startDate())) throw new BusinessRuleException("SIP_DATES", "The end date is before the start date");
    }

    private static void apply(SipPlan p, PlanRequest r) {
        p.setFamilyMemberId(r.familyMemberId());
        p.setAccountId(r.accountId());
        p.setInstrumentId(r.instrumentId());
        p.setAmount(r.amount());
        p.setFrequency(r.frequency());
        p.setDayOfMonth(r.frequency() == Frequency.WEEKLY ? null : r.dayOfMonth());
        p.setDayOfWeek(r.frequency() == Frequency.WEEKLY ? r.dayOfWeek() : null);
        p.setStartDate(r.startDate());
        p.setEndDate(r.endDate());
        p.setStepUpPct(r.stepUpPct() == null || r.stepUpPct().signum() == 0 ? null : r.stepUpPct());
        p.setNotes(r.notes() == null || r.notes().isBlank() ? null : r.notes().strip());
    }

    private SipPlan load(Long id) {
        SipPlan p = plans.findById(id).orElseThrow(() -> new NotFoundException("SIP plan", id));
        if (p.getDeletedAt() != null) throw new NotFoundException("SIP plan", id);
        return p;
    }

    private SipPlan editable(Long id) {
        SipPlan p = load(id);
        access.assertCanEdit(p.getFamilyMemberId());
        return p;
    }

    private static Plan plan(SipPlan p) {
        return new Plan(p.getFrequency(), p.getDayOfMonth(), p.getDayOfWeek(), p.getStartDate(), p.getEndDate(), p.getAmount(), p.getStepUpPct());
    }

    static BigDecimal monthlyEquivalent(Frequency f, BigDecimal amount) {
        return switch (f) {
            case MONTHLY -> amount;
            case QUARTERLY -> amount.divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP);
            case WEEKLY -> amount.multiply(BigDecimal.valueOf(52)).divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
        };
    }

    private static Map<String, Object> snapshot(SipPlan p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("familyMemberId", p.getFamilyMemberId());
        m.put("accountId", p.getAccountId());
        m.put("instrumentId", p.getInstrumentId());
        m.put("amount", p.getAmount());
        m.put("frequency", p.getFrequency());
        m.put("dayOfMonth", p.getDayOfMonth());
        m.put("dayOfWeek", p.getDayOfWeek());
        m.put("startDate", p.getStartDate());
        m.put("endDate", p.getEndDate());
        m.put("stepUpPct", p.getStepUpPct());
        m.put("status", p.getStatus());
        return m;
    }

    private Map<Long, List<SipPause>> pausesOf(List<SipPlan> list) {
        if (list.isEmpty()) return Map.of();
        return pauses.findBySipPlanIdInOrderByFromDate(list.stream().map(SipPlan::getId).toList()).stream()
                .collect(Collectors.groupingBy(SipPause::getSipPlanId));
    }

    private record Lookups(Map<Long, FamilyMember> members, Map<Long, InvestmentAccount> accounts, Map<Long, Instrument> instruments) {}

    private Lookups lookups(Collection<Long> memberIds, Collection<Long> accountIds, Collection<Long> instrumentIds) {
        return new Lookups(
                members.findAllById(new HashSet<>(memberIds)).stream().collect(Collectors.toMap(FamilyMember::getId, Function.identity())),
                accounts.findAllById(new HashSet<>(accountIds)).stream().collect(Collectors.toMap(InvestmentAccount::getId, Function.identity())),
                instruments.findAllById(new HashSet<>(instrumentIds)).stream().collect(Collectors.toMap(Instrument::getId, Function.identity())));
    }

    private static String name(FamilyMember m) { return m == null ? null : m.getFullName(); }

    private static String key(Long m, Long a, Long i) { return m + ":" + a + ":" + i; }

    private static int count(List<Instalment> l, InstalmentStatus s) { return (int) l.stream().filter(i -> i.status() == s).count(); }

    private static InstalmentView iv(Instalment i) {
        return new InstalmentView(i.dueDate(), i.expectedAmount(), i.status(), i.transactionId(), i.paidOn(), i.paidAmount());
    }
}
