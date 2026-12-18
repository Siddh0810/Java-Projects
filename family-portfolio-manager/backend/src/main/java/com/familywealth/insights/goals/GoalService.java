package com.familywealth.insights.goals;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.holdings.repository.HoldingRepository;
import com.familywealth.insights.InsightsSupport;
import com.familywealth.networth.NetWorthItem;
import com.familywealth.networth.NetWorthItemRepository;
import com.familywealth.networth.NetWorthService;
import com.familywealth.sip.SipPlanRepository;
import com.familywealth.sip.SipService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/** Family goals, the investments set aside for them, and whether they are on track. */
@Service
public class GoalService {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private final NamedParameterJdbcTemplate jdbc;
    private final InsightsSupport support;
    private final AccessControlService access;
    private final HoldingRepository holdings;
    private final NetWorthItemRepository netWorthItems;
    private final SipPlanRepository sipPlans;
    private final NetWorthService netWorth;
    private final SipService sips;
    private final AuditService audit;
    private final com.familywealth.instrument.InstrumentRepository instruments;

    public GoalService(NamedParameterJdbcTemplate jdbc, InsightsSupport support, AccessControlService access, HoldingRepository holdings,
                       NetWorthItemRepository netWorthItems, SipPlanRepository sipPlans, NetWorthService netWorth, SipService sips, AuditService audit,
                       com.familywealth.instrument.InstrumentRepository instruments) {
        this.instruments = instruments;
        this.jdbc = jdbc;
        this.support = support;
        this.access = access;
        this.holdings = holdings;
        this.netWorthItems = netWorthItems;
        this.sipPlans = sipPlans;
        this.netWorth = netWorth;
        this.sips = sips;
        this.audit = audit;
    }

    public enum LinkKind { HOLDING, NET_WORTH, SIP }

    public record GoalRequest(@NotBlank @Size(max = 150) String name, @NotNull @DecimalMin(value = "1") @Digits(integer = 16, fraction = 2) BigDecimal targetAmount,
                              @NotNull @Future LocalDate targetDate, @DecimalMin("0") @DecimalMax("20") BigDecimal inflationPct,
                              @DecimalMin("0") @DecimalMax("30") BigDecimal expectedReturnPct, @Size(max = 500) String notes) {}

    public record LinkRequest(@NotNull LinkKind kind, @NotNull Long refId, @DecimalMin(value = "0.01") @DecimalMax("100") BigDecimal sharePct) {}

    public record LinksRequest(@NotNull List<@Valid LinkRequest> links) {}

    public record LinkView(LinkKind kind, Long refId, String label, BigDecimal sharePct, BigDecimal value, BigDecimal monthly, String note) {}

    public record GoalView(Long id, String name, BigDecimal targetAmount, LocalDate targetDate, BigDecimal inflationPct, BigDecimal expectedReturnPct,
                           String notes, List<LinkView> links, GoalMath.Projection projection) {}

    public record GoalsOverview(List<GoalView> goals, List<String> notes) {}

    private record Goal(Long id, String name, BigDecimal amount, LocalDate date, BigDecimal infl, BigDecimal ret, String notes) {}

    private record Link(LinkKind kind, Long refId, BigDecimal share) {}

    // ================================================================== reads

    @Transactional(readOnly = true)
    public GoalsOverview goals() {
        LocalDate today = LocalDate.now();
        Set<Long> scope = access.visibleMemberIds();
        List<Goal> goals = jdbc.query("select id, name, target_amount, target_date, inflation_pct, expected_return_pct, notes from goals where household_id = :h order by target_date, id",
                new MapSqlParameterSource("h", support.household()),
                (rs, n) -> new Goal(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getObject(4, LocalDate.class), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getString(7)));
        Map<Long, List<Link>> links = new HashMap<>();
        if (!goals.isEmpty()) {
            jdbc.query("select goal_id, kind, ref_id, share_pct from goal_links where goal_id in (:ids)",
                    new MapSqlParameterSource("ids", goals.stream().map(Goal::id).toList()),
                    rs -> { links.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new Link(LinkKind.valueOf(rs.getString(2)), rs.getLong(3), rs.getBigDecimal(4))); });
        }
        // Current values of everything that can be linked, for the members this user can see.
        Map<Long, String[]> holdingInfo = new HashMap<>();          // label, value or null
        InsightsSupport.Positions ps = support.positions(scope);
        for (var p : ps.priced()) holdingInfo.put(p.holding().holdingId(), new String[]{label(p.holding()), p.value().toPlainString()});
        for (var p : ps.unpriced()) holdingInfo.put(p.holding().holdingId(), new String[]{label(p.holding()), null});
        Map<Long, NetWorthService.ItemView> items = new HashMap<>();
        netWorth.overview(scope, today).items().forEach(i -> items.put(i.id(), i));
        Map<Long, SipService.PlanView> plans = new HashMap<>();
        sips.overview(scope, today).plans().forEach(p -> plans.put(p.id(), p));

        List<GoalView> views = new ArrayList<>();
        boolean hidden = false;
        Set<Long> visibleMembers = scope;
        for (Goal g : goals) {
            List<LinkView> lv = new ArrayList<>();
            BigDecimal corpus = BigDecimal.ZERO;
            List<GoalMath.Sip> sipList = new ArrayList<>();
            for (Link l : links.getOrDefault(g.id(), List.of())) {
                BigDecimal f = l.share().divide(HUNDRED, 6, RoundingMode.HALF_EVEN);
                switch (l.kind()) {
                    case HOLDING -> {
                        String[] h = holdingInfo.get(l.refId());
                        if (h == null) {
                            var gone = gone(l, visibleMembers);
                            if (gone == null) { hidden = true; continue; }
                            lv.add(gone);
                            continue;
                        }
                        BigDecimal v = h[1] == null ? null : new BigDecimal(h[1]).multiply(f).setScale(2, RoundingMode.HALF_EVEN);
                        if (v != null) corpus = corpus.add(v);
                        lv.add(new LinkView(l.kind(), l.refId(), h[0], l.share(), v, null, v == null ? "No current price: not counted" : null));
                    }
                    case NET_WORTH -> {
                        var i = items.get(l.refId());
                        if (i == null) {
                            var gone = gone(l, visibleMembers);
                            if (gone == null) { hidden = true; continue; }
                            lv.add(gone);
                            continue;
                        }
                        BigDecimal v = i.familyShare() == null ? null : i.familyShare().multiply(f).setScale(2, RoundingMode.HALF_EVEN);
                        if (v != null) corpus = corpus.add(v);
                        lv.add(new LinkView(l.kind(), l.refId(), i.name(), l.share(), v, null, v == null ? "No current value: not counted" : null));
                    }
                    case SIP -> {
                        var p = plans.get(l.refId());
                        if (p == null) {
                            var gone = gone(l, visibleMembers);
                            if (gone == null) { hidden = true; continue; }
                            lv.add(gone);
                            continue;
                        }
                        boolean running = p.status() == com.familywealth.sip.SipPlan.Status.ACTIVE && p.monthlyEquivalent() != null;
                        BigDecimal m = running ? p.monthlyEquivalent().multiply(f).setScale(2, RoundingMode.HALF_EVEN) : null;
                        if (m != null) sipList.add(new GoalMath.Sip(m, p.endDate()));
                        lv.add(new LinkView(l.kind(), l.refId(), p.instrumentName() + " SIP (" + p.memberName() + ")", l.share(), null, m,
                                running ? null : "Not active: not counted"));
                    }
                }
            }
            views.add(new GoalView(g.id(), g.name(), g.amount(), g.date(), g.infl(), g.ret(), g.notes(), lv,
                    GoalMath.project(g.amount(), g.date(), g.infl(), g.ret(), corpus, sipList, today)));
        }
        List<String> notes = new ArrayList<>(List.of(
                "Targets are in today's money and grow with your inflation figure; investments grow at your expected return. Real returns vary year to year.",
                "The extra monthly SIP is what would close the gap if started now and paid every month until the goal date."));
        if (hidden) notes.add("Some linked investments belong to family members you cannot see, so they are not shown or counted here.");
        return new GoalsOverview(views, notes);
    }

    /**
     * A link whose item is not in the current lists: null when it belongs to a member this user cannot see (left out),
     * otherwise a row saying it was sold or removed, counted as nothing.
     */
    private LinkView gone(Link l, Set<Long> visible) {
        // Read the owner straight from the table: the repositories only return what this user may see, and "may not see"
        // must stay hidden while "sold" or "deleted" should be said plainly.
        String sql = switch (l.kind()) {
            case HOLDING -> "select family_member_id, instrument_id, null as name, quantity > 0 as live from holdings where id = :id";
            case NET_WORTH -> "select family_member_id, null as instrument_id, name, deleted_at is null as live from net_worth_items where id = :id";
            case SIP -> "select family_member_id, instrument_id, null as name, deleted_at is null as live from sip_plans where id = :id";
        };
        List<Object[]> rows = jdbc.query(sql, new MapSqlParameterSource("id", l.refId()),
                (rs, n) -> new Object[]{rs.getLong(1), rs.getObject(2) == null ? null : rs.getLong(2), rs.getString(3), rs.getBoolean(4)});
        if (rows.isEmpty()) {
            return new LinkView(l.kind(), l.refId(), "Removed " + l.kind().name().toLowerCase(Locale.ROOT).replace('_', ' '), l.share(), null, null,
                    "No longer exists: not counted");
        }
        Object[] r = rows.getFirst();
        if (!visible.contains((Long) r[0])) return null;
        String label = switch (l.kind()) {
            case HOLDING -> instrumentName((Long) r[1]);
            case NET_WORTH -> (String) r[2];
            case SIP -> instrumentName((Long) r[1]) + " SIP";
        };
        String note = l.kind() == LinkKind.HOLDING && !(Boolean) r[3] ? "Sold: not counted" : "Removed: not counted";
        return new LinkView(l.kind(), l.refId(), label, l.share(), null, null, note);
    }

    private String instrumentName(Long id) {
        return instruments.findById(id).map(com.familywealth.instrument.Instrument::getName).orElse("Investment");
    }

    private static String label(com.familywealth.holdings.dto.PortfolioDtos.HoldingView h) {
        return h.instrumentName() + " (" + h.memberName() + ", " + h.accountName() + ")";
    }

    // ================================================================== changes

    @Transactional
    public Long create(GoalRequest r) {
        support.assertCanWrite();
        Long id = jdbc.queryForObject("""
                insert into goals (household_id, name, target_amount, target_date, inflation_pct, expected_return_pct, notes, created_by)
                values (:h, :n, :a, :d, :i, :r, :notes, :u) returning id""", params(r).addValue("u", CurrentUser.idOrNull()), Long.class);
        audit.record("GOAL", id, "CREATE", null, Map.of("name", r.name()), null);
        return id;
    }

    @Transactional
    public void update(Long id, GoalRequest r) {
        support.assertCanWrite();
        int n = jdbc.update("""
                update goals set name = :n, target_amount = :a, target_date = :d, inflation_pct = :i, expected_return_pct = :r, notes = :notes,
                       updated_at = now(), version = version + 1 where id = :id and household_id = :h""", params(r).addValue("id", id));
        if (n == 0) throw new NotFoundException("Goal", id);
        audit.record("GOAL", id, "UPDATE", null, Map.of("name", r.name()), null);
    }

    @Transactional
    public void delete(Long id) {
        support.assertCanWrite();
        if (jdbc.update("delete from goals where id = :id and household_id = :h", new MapSqlParameterSource("id", id).addValue("h", support.household())) == 0) {
            throw new NotFoundException("Goal", id);
        }
        audit.record("GOAL", id, "DELETE", null, null, null);
    }

    /** Replaces what is set aside for a goal. Each linked item must belong to a member this user can see. */
    @Transactional
    public void setLinks(Long id, LinksRequest req) {
        support.assertCanWrite();
        var p = new MapSqlParameterSource("id", id).addValue("h", support.household());
        // Locks the goal, so two saves of its links at the same moment take turns instead of clashing.
        if (jdbc.queryForList("select id from goals where id = :id and household_id = :h for update", p, Long.class).isEmpty()) {
            throw new NotFoundException("Goal", id);
        }
        Set<Long> visible = access.visibleMemberIds();
        Set<String> seen = new HashSet<>();
        for (LinkRequest l : req.links()) {
            if (!seen.add(l.kind() + ":" + l.refId())) throw new BusinessRuleException("DUPLICATE_LINK", "The same item is linked twice");
            Long member = switch (l.kind()) {
                case HOLDING -> holdings.findById(l.refId()).map(h -> h.getFamilyMemberId()).orElse(null);
                case NET_WORTH -> netWorthItems.findById(l.refId()).filter(i -> i.getDeletedAt() == null).map(i -> i.getFamilyMemberId()).orElse(null);
                case SIP -> sipPlans.findById(l.refId()).filter(sp -> sp.getDeletedAt() == null).map(sp -> sp.getFamilyMemberId()).orElse(null);
            };
            if (member == null || !visible.contains(member)) throw new NotFoundException(l.kind().name().toLowerCase(Locale.ROOT), l.refId());
            if (l.kind() == LinkKind.NET_WORTH && netWorthItems.findById(l.refId()).orElseThrow().getKind() != NetWorthItem.Kind.ASSET) {
                throw new BusinessRuleException("NOT_AN_ASSET", "A loan or other liability cannot be set aside for a goal");
            }
            if (l.kind() == LinkKind.HOLDING && holdings.findById(l.refId()).orElseThrow().getQuantity().signum() <= 0) {
                throw new BusinessRuleException("HOLDING_CLOSED", "This holding has been sold; link something you still hold");
            }
        }
        jdbc.update("delete from goal_links where goal_id = :id", p);
        for (LinkRequest l : req.links()) {
            jdbc.update("insert into goal_links (goal_id, kind, ref_id, share_pct) values (:id, :k, :r, :s)",
                    new MapSqlParameterSource("id", id).addValue("k", l.kind().name()).addValue("r", l.refId())
                            .addValue("s", l.sharePct() == null ? HUNDRED : l.sharePct()));
        }
        audit.record("GOAL", id, "LINKS", null, Map.of("links", req.links().size()), null);
    }

    private MapSqlParameterSource params(GoalRequest r) {
        return new MapSqlParameterSource("h", support.household()).addValue("n", r.name().strip()).addValue("a", r.targetAmount())
                .addValue("d", r.targetDate()).addValue("i", r.inflationPct() == null ? new BigDecimal("6") : r.inflationPct())
                .addValue("r", r.expectedReturnPct() == null ? new BigDecimal("10") : r.expectedReturnPct())
                .addValue("notes", r.notes() == null || r.notes().isBlank() ? null : r.notes().strip());
    }
}
