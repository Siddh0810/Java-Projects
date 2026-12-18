package com.familywealth.insights;

import com.familywealth.auth.entity.Role;
import com.familywealth.auth.entity.User;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.insights.allocation.AllocationMath;
import com.familywealth.insights.allocation.AllocationService;
import com.familywealth.insights.goals.GoalMath;
import com.familywealth.insights.goals.GoalService;
import com.familywealth.insights.tax.TaxHarvestService;
import com.familywealth.notification.NotificationService;
import com.familywealth.notification.NotificationService.Outcome;
import com.familywealth.notification.NotificationType;
import com.familywealth.reports.CapitalGainsRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.*;
import java.util.function.IntSupplier;

/**
 * Notifications that come from Insights: the asset mix drifting outside its band, the year's tax-free allowance still unused
 * near 31 March, and goals falling behind. Each check works out what that user may see (it runs as them), and dedupe keys
 * make it safe to run any number of times.
 */
@Component
public class InsightAlerts {
    private static final Logger log = LoggerFactory.getLogger(InsightAlerts.class);
    /** The tax reminder runs in the last weeks of the financial year. */
    static final MonthDay TAX_WINDOW_FROM = MonthDay.of(2, 1);

    private final UserRepository users;
    private final AccessControlService access;
    private final AllocationService allocation;
    private final TaxHarvestService tax;
    private final GoalService goals;
    private final NotificationService notifications;
    private final TransactionTemplate tx;

    public InsightAlerts(UserRepository users, AccessControlService access, AllocationService allocation, TaxHarvestService tax, GoalService goals,
                         NotificationService notifications, TransactionTemplate tx) {
        this.users = users;
        this.access = access;
        this.allocation = allocation;
        this.tax = tax;
        this.goals = goals;
        this.notifications = notifications;
        this.tx = tx;
    }

    public record Counts(int users, int created) {}

    public Counts run(LocalDate today) {
        int people = 0, created = 0;
        for (User u : users.findAll()) {
            if (!u.isEnabled()) continue;
            Set<Long> visible = access.visibleMemberIdsFor(u.getId(), u.getRoles().contains(Role.ADMIN), u.getLinkedMemberId(), u.getHouseholdId());
            if (visible.isEmpty()) continue;
            people++;
            try {
                created += as(u, () -> drift(u, visible, today) + taxReminder(u, visible, today) + goalsBehind(u, today));
            } catch (RuntimeException e) {
                log.warn("Insight alerts failed for user {}", u.getId(), e);
            }
        }
        return new Counts(people, created);
    }

    int drift(User u, Set<Long> visible, LocalDate today) {
        if (!u.getRoles().contains(Role.ADMIN)) return 0;               // the target mix is the family's: its administrators are told
        var view = allocation.allocation(visible, null);
        int n = 0;
        for (AllocationMath.Row r : view.plan().rows()) {
            if (r.status() != AllocationMath.Status.OVER && r.status() != AllocationMath.Status.UNDER) continue;
            String title = label(r.assetClass()) + " is " + pct(r.pct()) + " of your mix (target " + pct(r.targetPct()) + " ± " + pct(r.bandPct()) + ")";
            String body = r.status() == AllocationMath.Status.UNDER
                    ? "Putting new money into " + label(r.assetClass()).toLowerCase(Locale.ROOT) + " brings it back without selling anything."
                    : "Directing new money elsewhere brings it back without selling; selling to rebalance can create tax.";
            if (notifications.notify(u.getId(), NotificationType.ALLOCATION_DRIFT, title, body, "/insights/allocation",
                    "drift:" + u.getHouseholdId() + ":" + r.assetClass() + ":" + today.getYear() + "-" + today.getMonthValue()) == Outcome.CREATED) n++;
        }
        return n;
    }

    int taxReminder(User u, Set<Long> visible, LocalDate today) {
        MonthDay md = MonthDay.from(today);
        if (md.isBefore(TAX_WINDOW_FROM) || md.isAfter(MonthDay.of(3, 31))) return 0;
        BigDecimal threshold = Optional.ofNullable(notifications.preference(u.getId(), NotificationType.TAX_HARVEST).threshold()).orElse(new BigDecimal("25000"));
        var view = tax.harvest(visible, today);
        int n = 0;
        for (var m : view.members()) {
            var r = m.result();
            if (r.exemptionLeft().compareTo(threshold) < 0 || r.harvestedGain().compareTo(threshold) < 0) continue;
            String who = m.memberName() == null ? "A family member" : m.memberName();
            if (notifications.notify(u.getId(), NotificationType.TAX_HARVEST,
                    who + " has " + money(r.exemptionLeft()) + " of tax-free gains unused this year",
                    "Booking about " + money(r.harvestedGain()) + " of long-term gains before 31 March could save up to " + money(r.taxAvoidedUpTo())
                            + " of tax later. See Insights → Tax harvesting. This is not tax advice.",
                    "/insights/tax", "taxharvest:" + m.memberId() + ":" + CapitalGainsRules.financialYear(today)) == Outcome.CREATED) n++;
        }
        return n;
    }

    int goalsBehind(User u, LocalDate today) {
        int n = 0;
        for (var g : goals.goals().goals()) {
            if (g.projection().status() != GoalMath.Status.BEHIND) continue;
            var p = g.projection();
            if (notifications.notify(u.getId(), NotificationType.GOAL_BEHIND, "\"" + g.name() + "\" is " + p.fundedPct().setScale(0, RoundingMode.HALF_EVEN) + "% on course",
                    "An extra SIP of about " + money(p.extraMonthlySip()) + " a month, or " + money(p.lumpsumToday()) + " today, would close the gap of "
                            + money(p.shortfall()) + " by " + g.targetDate() + ".", "/insights/goals",
                    "goal:" + g.id() + ":" + today.getYear() + "-" + today.getMonthValue()) == Outcome.CREATED) n++;
        }
        return n;
    }

    /** Runs the work as this user, so every insight sees exactly what they may see. */
    private int as(User u, IntSupplier work) {
        Integer r = com.familywealth.auth.security.RunAsUser.run(u, tx, work::getAsInt);
        return r == null ? 0 : r;
    }

    private static String label(AllocationMath.AssetClass c) {
        String s = c.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String pct(BigDecimal v) { return v == null ? "-" : v.setScale(0, RoundingMode.HALF_EVEN).toPlainString() + "%"; }

    /** Indian digit grouping (₹1,25,000). */
    private static String money(BigDecimal v) {
        return com.familywealth.notification.NotificationChecks.money(v == null ? BigDecimal.ZERO : v, 0);
    }
}
