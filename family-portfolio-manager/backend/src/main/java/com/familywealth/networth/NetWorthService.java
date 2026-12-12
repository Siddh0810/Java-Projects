package com.familywealth.networth;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.holdings.dto.PortfolioDtos.Bucket;
import com.familywealth.holdings.dto.PortfolioDtos.PortfolioSummary;
import com.familywealth.holdings.service.PortfolioValuationService;
import com.familywealth.networth.NetWorthItem.Category;
import com.familywealth.networth.NetWorthItem.Compounding;
import com.familywealth.networth.NetWorthItem.Kind;
import com.familywealth.networth.NetWorthMath.Entry;
import com.familywealth.networth.NetWorthMath.State;
import com.familywealth.networth.NetWorthMath.Terms;
import com.familywealth.networth.NetWorthMath.Valuation;
import com.familywealth.snapshot.SnapshotService;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Family net worth: the investment portfolio (valued from the ledger and market prices) plus assets recorded
 * here (deposits, property, gold, retirement accounts, ...) minus liabilities. Values are dated entries kept
 * as history; deposits with terms are calculated. Items without any value are listed, never counted as zero.
 */
@Service
@Transactional(readOnly = true)
public class NetWorthService {
    private static final int HISTORY_MONTHS = 24;
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final NetWorthItemRepository items;
    private final NetWorthValueRepository values;
    private final PortfolioValuationService valuation;
    private final SnapshotService snapshots;
    private final AccessControlService access;
    private final FamilyMemberRepository members;
    private final AuditService audit;

    public NetWorthService(NetWorthItemRepository items, NetWorthValueRepository values, PortfolioValuationService valuation,
                           SnapshotService snapshots, AccessControlService access, FamilyMemberRepository members, AuditService audit) {
        this.items = items;
        this.values = values;
        this.valuation = valuation;
        this.snapshots = snapshots;
        this.access = access;
        this.members = members;
        this.audit = audit;
    }

    // ================================================================== DTOs

    public record ItemRequest(
            @NotNull Long familyMemberId, @NotNull Category category,
            @NotBlank @Size(max = 200) String name, @Size(max = 150) String institution,
            @DecimalMin(value = "0", inclusive = false) @DecimalMax("100") BigDecimal ownershipPct,
            @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 4) BigDecimal principal,
            @DecimalMin("0") @DecimalMax("50") BigDecimal interestRatePct,
            LocalDate startDate, LocalDate maturityDate, Compounding compounding,
            @DecimalMin(value = "0", inclusive = false) BigDecimal emi,
            @Size(max = 500) String notes,
            /* optional first value, recorded as a dated entry */
            @DecimalMin("0") @Digits(integer = 16, fraction = 4) BigDecimal currentValue, @PastOrPresent LocalDate valueAsOf) {}

    public record ValueRequest(@NotNull @PastOrPresent LocalDate asOf, @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 4) BigDecimal amount,
                               NetWorthValue.Source source, @Size(max = 300) String note) {}

    public record CloseRequest(@NotNull @PastOrPresent LocalDate closedOn) {}

    public record ValueView(Long id, LocalDate asOf, BigDecimal amount, NetWorthValue.Source source, String note, Instant recordedAt) {}

    public record ItemView(Long id, Long familyMemberId, String memberName, Kind kind, Category category, String categoryLabel, String name,
                           String institution, BigDecimal ownershipPct, BigDecimal principal, BigDecimal interestRatePct, LocalDate startDate,
                           LocalDate maturityDate, Compounding compounding, BigDecimal emi, LocalDate closedOn, String notes,
                           State state, BigDecimal value, BigDecimal familyShare, LocalDate valueAsOf, String source, boolean stale) {}

    public record Line(String key, String label, Kind kind, BigDecimal amount, int items, int notValued) {}

    public record MemberLine(Long memberId, String memberName, BigDecimal investments, BigDecimal otherAssets, BigDecimal liabilities, BigDecimal netWorth) {}

    public record Point(LocalDate date, BigDecimal investments, BigDecimal otherAssets, BigDecimal liabilities, BigDecimal netWorth, boolean complete) {}

    public record Overview(LocalDate asOf, BigDecimal investments, boolean investmentsComplete, int unpricedHoldings, BigDecimal otherAssets,
                           BigDecimal totalAssets, BigDecimal liabilities, BigDecimal netWorth, int notValued, int stale,
                           List<Line> assets, List<Line> liabilityLines, List<MemberLine> byMember, List<ItemView> items,
                           List<Point> history, boolean historyUpdating, List<String> notes) {}

    // ================================================================== reads

    /** Scope must already be access-checked. */
    public Overview overview(Set<Long> scope, LocalDate today) {
        List<NetWorthItem> list = items.findForMembers(scope);
        Map<Long, List<Entry>> entries = entries(list);
        Map<Long, String> names = members.findAllById(scope).stream().collect(Collectors.toMap(FamilyMember::getId, FamilyMember::getFullName));
        List<ItemView> views = list.stream().map(i -> view(i, entries.getOrDefault(i.getId(), List.of()), names, today)).toList();

        PortfolioSummary s = valuation.summary(scope);
        BigDecimal investments = nz(s.marketValueBase());
        BigDecimal otherAssets = total(views, Kind.ASSET);
        BigDecimal liabilities = total(views, Kind.LIABILITY);

        List<Line> assetLines = new ArrayList<>();
        for (Bucket b : s.byAssetType()) {
            if (b.holdings() == 0 && (b.marketValueBase() == null || b.marketValueBase().signum() == 0)) continue;
            assetLines.add(new Line("INVESTMENTS_" + b.key(), investmentLabel(b.key()), Kind.ASSET, nz(b.marketValueBase()), b.holdings(), b.unpricedHoldings()));
        }
        assetLines.addAll(lines(views, Kind.ASSET));
        List<Line> liabilityLines = lines(views, Kind.LIABILITY);

        Map<Long, BigDecimal> invByMember = new HashMap<>();
        for (Bucket b : s.byMember()) invByMember.put(Long.valueOf(b.key()), nz(b.marketValueBase()));
        List<MemberLine> byMember = scope.stream().sorted().map(id -> {
            BigDecimal inv = invByMember.getOrDefault(id, ZERO);
            BigDecimal oa = memberTotal(views, id, Kind.ASSET);
            BigDecimal li = memberTotal(views, id, Kind.LIABILITY);
            return new MemberLine(id, names.get(id), inv, oa, li, inv.add(oa).subtract(li));
        }).filter(m -> m.investments().signum() != 0 || m.otherAssets().signum() != 0 || m.liabilities().signum() != 0).toList();

        SnapshotService.History h = snapshots.history(scope, today.minusMonths(HISTORY_MONTHS).withDayOfMonth(1), today);
        List<Point> history = history(list, entries, h, today, investments, s.valuationComplete());

        int notValued = (int) views.stream().filter(v -> v.state() == State.NOT_VALUED).count();
        int stale = (int) views.stream().filter(ItemView::stale).count();
        List<String> notes = new ArrayList<>();
        notes.add("Net worth = total assets − total liabilities. Total assets = investments at market value + the other assets recorded here.");
        if (s.unpricedHoldings() > 0) notes.add(s.unpricedHoldings() + " investment holding(s) have no usable price and are left out of investments.");
        if (notValued > 0) notes.add(notValued + " item(s) have no value recorded yet and are left out of the totals.");
        if (stale > 0) notes.add(stale + " value(s) were last updated more than " + NetWorthMath.STALE_DAYS + " days ago.");
        notes.add("Fixed deposits with terms are valued with interest accrued to date (compounded per period, simple interest for the part-period), before tax.");
        notes.add("Jointly held items count only the family's ownership share. Deposits or bonds already recorded as investments should not be added again here.");
        return new Overview(today, investments, s.valuationComplete(), s.unpricedHoldings(), otherAssets, investments.add(otherAssets), liabilities,
                investments.add(otherAssets).subtract(liabilities), notValued, stale, assetLines, liabilityLines, byMember, views, history, h.updating(), notes);
    }

    public List<ValueView> values(Long itemId) {
        NetWorthItem i = load(itemId);
        access.assertCanView(i.getFamilyMemberId());
        return values.findByItemIdOrderByAsOfDesc(itemId).stream().map(NetWorthService::vv).toList();
    }

    private List<Point> history(List<NetWorthItem> list, Map<Long, List<Entry>> entries, SnapshotService.History h, LocalDate today,
                                BigDecimal investmentsToday, boolean completeToday) {
        LocalDate first = h.firstDate();
        for (NetWorthItem i : list) {
            LocalDate f = i.getPrincipal() != null ? i.getStartDate()
                    : entries.getOrDefault(i.getId(), List.of()).stream().map(Entry::asOf).findFirst().orElse(null);
            if (f != null && (first == null || f.isBefore(first))) first = f;
        }
        if (first == null) return List.of();
        LocalDate from = first.isAfter(today.minusMonths(HISTORY_MONTHS)) ? first : today.minusMonths(HISTORY_MONTHS);
        List<LocalDate> dates = new ArrayList<>();
        for (LocalDate d = from.with(TemporalAdjusters.lastDayOfMonth()); d.isBefore(today); d = d.plusMonths(1).with(TemporalAdjusters.lastDayOfMonth())) {
            dates.add(d);
        }
        dates.add(today);

        List<Point> out = new ArrayList<>();
        for (LocalDate d : dates) {
            SnapshotService.Point snap = null;
            for (SnapshotService.Point p : h.points()) {
                if (p.date().isAfter(d)) break;
                snap = p;
            }
            // Today uses the live valuation (stored daily values may still be rebuilding);
            // before the first stored daily value there were no investments yet.
            boolean isToday = d.equals(today);
            BigDecimal inv = isToday ? investmentsToday : snap == null ? ZERO : nz(snap.marketValueBase());
            boolean complete = isToday ? completeToday : snap == null || snap.complete();
            BigDecimal oa = ZERO, li = ZERO;
            for (NetWorthItem i : list) {
                Valuation v = NetWorthMath.valueOn(terms(i), i.getClosedOn(), entries.getOrDefault(i.getId(), List.of()), d);
                if (v.amount() == null) continue;
                BigDecimal share = NetWorthMath.share(v.amount(), i.getOwnershipPct());
                if (i.getKind() == Kind.ASSET) oa = oa.add(share); else li = li.add(share);
            }
            out.add(new Point(d, inv, oa, li, inv.add(oa).subtract(li), complete));
        }
        return out;
    }

    private ItemView view(NetWorthItem i, List<Entry> es, Map<Long, String> names, LocalDate today) {
        Valuation v = NetWorthMath.valueOn(terms(i), i.getClosedOn(), es, today);
        return new ItemView(i.getId(), i.getFamilyMemberId(), names.get(i.getFamilyMemberId()), i.getKind(), i.getCategory(), i.getCategory().label,
                i.getName(), i.getInstitution(), i.getOwnershipPct(), i.getPrincipal(), i.getInterestRatePct(), i.getStartDate(), i.getMaturityDate(),
                i.getCompounding(), i.getEmi(), i.getClosedOn(), i.getNotes(), v.state(), v.amount(), NetWorthMath.share(v.amount(), i.getOwnershipPct()),
                v.asOf(), v.source(), v.stale());
    }

    private static List<Line> lines(List<ItemView> views, Kind kind) {
        Map<Category, List<ItemView>> by = views.stream().filter(v -> v.kind() == kind && v.state() != State.CLOSED)
                .collect(Collectors.groupingBy(ItemView::category, () -> new EnumMap<>(Category.class), Collectors.toList()));
        // A category whose items have no value at all has no amount (null), not zero.
        return by.entrySet().stream().map(e -> new Line(e.getKey().name(), e.getKey().label, kind,
                e.getValue().stream().map(ItemView::familyShare).filter(Objects::nonNull).reduce(BigDecimal::add).orElse(null), e.getValue().size(),
                (int) e.getValue().stream().filter(v -> v.state() == State.NOT_VALUED).count())).toList();
    }

    private static BigDecimal total(List<ItemView> views, Kind kind) {
        return views.stream().filter(v -> v.kind() == kind).map(ItemView::familyShare).filter(Objects::nonNull).reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal memberTotal(List<ItemView> views, Long memberId, Kind kind) {
        return views.stream().filter(v -> v.familyMemberId().equals(memberId) && v.kind() == kind)
                .map(ItemView::familyShare).filter(Objects::nonNull).reduce(ZERO, BigDecimal::add);
    }

    private static String investmentLabel(String assetType) {
        return switch (assetType) {
            case "STOCK" -> "Stocks";
            case "MUTUAL_FUND" -> "Mutual funds";
            case "ETF" -> "ETFs";
            default -> assetType.charAt(0) + assetType.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ') + " (investments)";
        };
    }

    // ================================================================== writes

    @Transactional
    public ItemView create(ItemRequest r, LocalDate today) {
        validate(r, today);
        NetWorthItem i = new NetWorthItem();
        apply(i, r);
        i.setCreatedBy(CurrentUser.idOrNull());
        items.saveAndFlush(i);
        if (r.currentValue() != null) {
            values.saveAndFlush(new NetWorthValue(i.getId(), r.valueAsOf() != null ? r.valueAsOf() : today, r.currentValue(),
                    NetWorthValue.Source.MANUAL, null, CurrentUser.idOrNull()));
        }
        audit.record("NET_WORTH_ITEM", i.getId(), "CREATE", null, snapshot(i), null);
        return reload(i, today);
    }

    @Transactional
    public ItemView update(Long id, ItemRequest r, LocalDate today) {
        NetWorthItem i = editable(id);
        validate(r, today);
        if (r.category().kind != i.getKind()) throw new BusinessRuleException("NW_KIND", "An asset cannot be changed into a liability, or the other way round");
        if (r.currentValue() != null) throw new BusinessRuleException("NW_VALUE", "Add a new dated value instead of changing the item");
        Map<String, Object> before = snapshot(i);
        apply(i, r);
        items.saveAndFlush(i);
        audit.record("NET_WORTH_ITEM", i.getId(), "UPDATE", before, snapshot(i), null);
        return reload(i, today);
    }

    @Transactional
    public ItemView close(Long id, CloseRequest r, LocalDate today) {
        NetWorthItem i = editable(id);
        if (i.getStartDate() != null && r.closedOn().isBefore(i.getStartDate())) throw new BusinessRuleException("NW_DATES", "Closing date is before the start date");
        Map<String, Object> before = snapshot(i);
        i.setClosedOn(r.closedOn());
        audit.record("NET_WORTH_ITEM", i.getId(), "CLOSE", before, snapshot(i), null);
        return reload(i, today);
    }

    @Transactional
    public ItemView reopen(Long id, LocalDate today) {
        NetWorthItem i = editable(id);
        Map<String, Object> before = snapshot(i);
        i.setClosedOn(null);
        audit.record("NET_WORTH_ITEM", i.getId(), "REOPEN", before, snapshot(i), null);
        return reload(i, today);
    }

    @Transactional
    public void delete(Long id) {
        NetWorthItem i = editable(id);
        i.setDeletedAt(Instant.now());
        audit.record("NET_WORTH_ITEM", i.getId(), "DELETE", snapshot(i), null, null);
    }

    /** Adds a dated value. An existing value for the same date is never overwritten silently. */
    @Transactional
    public ValueView addValue(Long id, ValueRequest r) {
        NetWorthItem i = editable(id);
        if (i.getPrincipal() != null) throw new BusinessRuleException("NW_CALCULATED", "This deposit is valued from its terms; edit the terms instead");
        if (values.findByItemIdAndAsOf(id, r.asOf()).isPresent()) {
            throw new ConflictException("NW_VALUE_EXISTS", "There is already a value for " + r.asOf() + ". Remove it first to replace it.");
        }
        NetWorthValue v = values.saveAndFlush(new NetWorthValue(id, r.asOf(), r.amount(), r.source() == null ? NetWorthValue.Source.MANUAL : r.source(),
                r.note() == null || r.note().isBlank() ? null : r.note().strip(), CurrentUser.idOrNull()));
        audit.record("NET_WORTH_VALUE", v.getId(), "CREATE", null, vv(v), null);
        return vv(v);
    }

    @Transactional
    public void deleteValue(Long id, Long valueId) {
        NetWorthItem i = editable(id);
        NetWorthValue v = values.findById(valueId).filter(x -> x.getItemId().equals(i.getId())).orElseThrow(() -> new NotFoundException("Value", valueId));
        audit.record("NET_WORTH_VALUE", v.getId(), "DELETE", vv(v), null, null);
        values.delete(v);
    }

    // ================================================================== helpers

    private void validate(ItemRequest r, LocalDate today) {
        access.assertCanEdit(r.familyMemberId());
        boolean anyTerms = r.principal() != null || r.interestRatePct() != null || r.compounding() != null;
        if (anyTerms) {
            if (r.category() != Category.FIXED_DEPOSIT) throw new BusinessRuleException("NW_TERMS", "Interest terms are only used for fixed deposits");
            if (r.principal() == null || r.interestRatePct() == null || r.compounding() == null || r.startDate() == null) {
                throw new BusinessRuleException("NW_TERMS", "For a calculated deposit enter the amount deposited, interest rate, compounding and start date");
            }
            if (r.currentValue() != null) throw new BusinessRuleException("NW_TERMS", "A deposit with terms is calculated; leave the current value empty");
        }
        if (r.startDate() != null && r.maturityDate() != null && !r.maturityDate().isAfter(r.startDate())) {
            throw new BusinessRuleException("NW_DATES", "Maturity must be after the start date");
        }
        if (r.emi() != null && r.category().kind != Kind.LIABILITY) throw new BusinessRuleException("NW_EMI", "An EMI applies to loans only");
        if (r.valueAsOf() != null && r.valueAsOf().isAfter(today)) throw new BusinessRuleException("NW_DATES", "The value date cannot be in the future");
    }

    private static void apply(NetWorthItem i, ItemRequest r) {
        i.setFamilyMemberId(r.familyMemberId());
        i.setCategory(r.category());
        i.setName(r.name().strip());
        i.setInstitution(blank(r.institution()));
        i.setOwnershipPct(r.ownershipPct() == null ? BigDecimal.valueOf(100) : r.ownershipPct());
        i.setPrincipal(r.principal());
        i.setInterestRatePct(r.interestRatePct());
        i.setStartDate(r.startDate());
        i.setMaturityDate(r.maturityDate());
        i.setCompounding(r.compounding());
        i.setEmi(r.emi());
        i.setNotes(blank(r.notes()));
    }

    private ItemView reload(NetWorthItem i, LocalDate today) {
        Map<Long, String> names = members.findById(i.getFamilyMemberId()).map(m -> Map.of(m.getId(), m.getFullName())).orElse(Map.of());
        return view(i, entries(List.of(i)).getOrDefault(i.getId(), List.of()), names, today);
    }

    private Map<Long, List<Entry>> entries(List<NetWorthItem> list) {
        if (list.isEmpty()) return Map.of();
        return values.findByItemIdInOrderByAsOf(list.stream().map(NetWorthItem::getId).toList()).stream()
                .collect(Collectors.groupingBy(NetWorthValue::getItemId,
                        Collectors.mapping(v -> new Entry(v.getAsOf(), v.getAmount(), v.getSource().name()), Collectors.toList())));
    }

    private static Terms terms(NetWorthItem i) {
        return i.getPrincipal() == null ? null : new Terms(i.getPrincipal(), i.getInterestRatePct(), i.getStartDate(), i.getMaturityDate(), i.getCompounding());
    }

    private NetWorthItem load(Long id) {
        NetWorthItem i = items.findById(id).orElseThrow(() -> new NotFoundException("Net worth item", id));
        if (i.getDeletedAt() != null) throw new NotFoundException("Net worth item", id);
        return i;
    }

    private NetWorthItem editable(Long id) {
        NetWorthItem i = load(id);
        access.assertCanEdit(i.getFamilyMemberId());
        return i;
    }

    private static Map<String, Object> snapshot(NetWorthItem i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("familyMemberId", i.getFamilyMemberId());
        m.put("category", i.getCategory());
        m.put("name", i.getName());
        m.put("institution", i.getInstitution());
        m.put("ownershipPct", i.getOwnershipPct());
        m.put("principal", i.getPrincipal());
        m.put("interestRatePct", i.getInterestRatePct());
        m.put("startDate", i.getStartDate());
        m.put("maturityDate", i.getMaturityDate());
        m.put("compounding", i.getCompounding());
        m.put("emi", i.getEmi());
        m.put("closedOn", i.getClosedOn());
        return m;
    }

    private static ValueView vv(NetWorthValue v) {
        return new ValueView(v.getId(), v.getAsOf(), v.getAmount(), v.getSource(), v.getNote(), v.getCreatedAt());
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static BigDecimal nz(BigDecimal b) { return b == null ? ZERO : b; }
}
