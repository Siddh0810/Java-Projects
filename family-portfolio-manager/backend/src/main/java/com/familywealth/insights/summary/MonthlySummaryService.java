package com.familywealth.insights.summary;

import com.familywealth.auth.entity.Role;
import com.familywealth.auth.entity.User;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.auth.security.RunAsUser;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.insights.allocation.AllocationMath;
import com.familywealth.insights.allocation.AllocationService;
import com.familywealth.insights.goals.GoalMath;
import com.familywealth.insights.goals.GoalService;
import com.familywealth.networth.NetWorthItem;
import com.familywealth.networth.NetWorthService;
import com.familywealth.notification.NotificationChecks;
import com.familywealth.notification.NotificationService;
import com.familywealth.notification.NotificationService.Outcome;
import com.familywealth.notification.NotificationType;
import com.familywealth.sip.SipSchedule;
import com.familywealth.sip.SipService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.*;

/**
 * The monthly family summary: net worth and its change, last month's SIPs, deposits maturing soon, goals and the asset
 * mix. Sent on the 1st as a notification (and by email when the user has email on and the server can send mail).
 * Each person's summary covers only the family members they may see.
 */
@Service
public class MonthlySummaryService {
    private static final Logger log = LoggerFactory.getLogger(MonthlySummaryService.class);
    static final int MATURING_DAYS = 60;

    private final NetWorthService netWorth;
    private final SipService sips;
    private final GoalService goals;
    private final AllocationService allocation;
    private final AccessControlService access;
    private final UserRepository users;
    private final NotificationService notifications;
    private final TransactionTemplate tx;

    public MonthlySummaryService(NetWorthService netWorth, SipService sips, GoalService goals, AllocationService allocation, AccessControlService access,
                                 UserRepository users, NotificationService notifications, TransactionTemplate tx) {
        this.netWorth = netWorth;
        this.sips = sips;
        this.goals = goals;
        this.allocation = allocation;
        this.access = access;
        this.users = users;
        this.notifications = notifications;
        this.tx = tx;
    }

    public record Maturing(String name, String memberName, LocalDate maturityDate, BigDecimal value) {}

    public record Summary(String month, LocalDate asOf, BigDecimal netWorth, BigDecimal netWorthChange, BigDecimal investments, BigDecimal investmentsChange,
                          boolean complete, int sipsPaid, int sipsMissed, List<String> missedSips, List<Maturing> maturing, int goalsOnTrack, int goalsBehind,
                          List<String> behindGoals, List<String> mixOff, String text) {}

    /** The summary of the month before {@code today} for the signed-in user. */
    @Transactional(readOnly = true)
    public Summary summary(Set<Long> scope, LocalDate today) {
        YearMonth last = YearMonth.from(today).minusMonths(1);
        var nw = netWorth.overview(scope, today);
        NetWorthService.Point monthAgo = nw.history().stream().filter(p -> !p.date().isAfter(today.minusMonths(1)))
                .max(Comparator.comparing(NetWorthService.Point::date)).orElse(null);
        BigDecimal nwChange = monthAgo == null || !monthAgo.complete() ? null : nw.netWorth().subtract(monthAgo.netWorth());
        BigDecimal invChange = monthAgo == null || !monthAgo.complete() ? null : nw.investments().subtract(monthAgo.investments());

        int paid = 0, missed = 0;
        List<String> missedNames = new ArrayList<>();
        for (var p : sips.overview(scope, today).plans()) {
            for (var i : p.recent()) {
                if (!YearMonth.from(i.dueDate()).equals(last)) continue;
                if (i.status() == SipSchedule.InstalmentStatus.PAID) paid++;
                else if (i.status() == SipSchedule.InstalmentStatus.MISSED) { missed++; missedNames.add(p.instrumentName() + " (" + p.memberName() + ")"); }
            }
        }
        List<Maturing> maturing = nw.items().stream()
                .filter(i -> i.kind() == NetWorthItem.Kind.ASSET && i.closedOn() == null && i.maturityDate() != null
                        && !i.maturityDate().isBefore(today) && !i.maturityDate().isAfter(today.plusDays(MATURING_DAYS)))
                .sorted(Comparator.comparing(NetWorthService.ItemView::maturityDate))
                .map(i -> new Maturing(i.name(), i.memberName(), i.maturityDate(), i.familyShare())).toList();

        int onTrack = 0, behind = 0;
        List<String> behindNames = new ArrayList<>();
        for (var g : goals.goals().goals()) {
            if (g.projection().status() == GoalMath.Status.ON_TRACK) onTrack++;
            else if (g.projection().status() == GoalMath.Status.BEHIND) { behind++; behindNames.add(g.name()); }
        }
        List<String> mixOff = allocation.allocation(scope, null).plan().rows().stream()
                .filter(r -> r.status() == AllocationMath.Status.OVER || r.status() == AllocationMath.Status.UNDER)
                .map(r -> label(r.assetClass()) + " " + r.pct().setScale(0, java.math.RoundingMode.HALF_EVEN) + "% (target " + r.targetPct().setScale(0, java.math.RoundingMode.HALF_EVEN) + "%)")
                .toList();
        String month = last.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + last.getYear();
        Summary s = new Summary(month, today, nw.netWorth(), nwChange, nw.investments(), invChange, nw.investmentsComplete(), paid, missed, missedNames,
                maturing, onTrack, behind, behindNames, mixOff, null);
        return withText(s);
    }

    static Summary withText(Summary s) {
        StringBuilder t = new StringBuilder();
        t.append("Net worth ").append(m(s.netWorth()));
        if (s.netWorthChange() != null) t.append(" (").append(signed(s.netWorthChange())).append(" in a month)");
        t.append(". Investments ").append(m(s.investments()));
        if (s.investmentsChange() != null) t.append(" (").append(signed(s.investmentsChange())).append(")");
        t.append(".\n");
        if (!s.complete()) t.append("Some holdings have no current price, so totals leave them out.\n");
        if (s.sipsPaid() + s.sipsMissed() > 0) {
            t.append("SIPs in ").append(s.month()).append(": ").append(s.sipsPaid()).append(" paid");
            if (s.sipsMissed() > 0) t.append(", ").append(s.sipsMissed()).append(" missed (").append(String.join(", ", s.missedSips())).append(")");
            t.append(".\n");
        }
        if (!s.maturing().isEmpty()) {
            t.append("Maturing in the next ").append(MATURING_DAYS).append(" days: ");
            t.append(String.join("; ", s.maturing().stream().map(x -> x.name() + " on " + x.maturityDate().format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
                    + (x.value() == null ? "" : " (" + m(x.value()) + ")")).toList())).append(".\n");
        }
        if (s.goalsOnTrack() + s.goalsBehind() > 0) {
            t.append("Goals: ").append(s.goalsOnTrack()).append(" on track");
            if (s.goalsBehind() > 0) t.append(", ").append(s.goalsBehind()).append(" behind (").append(String.join(", ", s.behindGoals())).append(")");
            t.append(".\n");
        }
        if (!s.mixOff().isEmpty()) t.append("Asset mix off target: ").append(String.join(", ", s.mixOff())).append(".\n");
        t.append("Figures use the prices on record. This is information, not advice.");
        String text = t.length() > 990 ? t.substring(0, 987) + "..." : t.toString();
        return new Summary(s.month(), s.asOf(), s.netWorth(), s.netWorthChange(), s.investments(), s.investmentsChange(), s.complete(), s.sipsPaid(),
                s.sipsMissed(), s.missedSips(), s.maturing(), s.goalsOnTrack(), s.goalsBehind(), s.behindGoals(), s.mixOff(), text);
    }

    /** On the 1st: everyone's summary, once a month each. */
    public int sendAll(LocalDate today) {
        int created = 0;
        String key = YearMonth.from(today).minusMonths(1).toString();
        for (User u : users.findAll()) {
            if (!u.isEnabled()) continue;
            Set<Long> visible = access.visibleMemberIdsFor(u.getId(), u.getRoles().contains(Role.ADMIN), u.getLinkedMemberId(), u.getHouseholdId());
            if (visible.isEmpty()) continue;
            try {
                Integer n = RunAsUser.run(u, tx, () -> {
                    Summary s = summary(visible, today);
                    return notifications.notify(u.getId(), NotificationType.MONTHLY_SUMMARY, "Your family in " + s.month(), s.text(), "/",
                            "monthly:" + key) == Outcome.CREATED ? 1 : 0;
                });
                created += n == null ? 0 : n;
            } catch (RuntimeException e) {
                log.warn("Monthly summary failed for user {}", u.getId(), e);
            }
        }
        return created;
    }

    private static String m(BigDecimal v) { return v == null ? "-" : NotificationChecks.money(v, 0); }

    private static String signed(BigDecimal v) { return (v.signum() > 0 ? "+" : v.signum() < 0 ? "−" : "") + NotificationChecks.money(v.abs(), 0); }

    private static String label(AllocationMath.AssetClass c) {
        String s = c.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
