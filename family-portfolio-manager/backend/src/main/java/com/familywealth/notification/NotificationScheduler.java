package com.familywealth.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Daily notification checks (times in app.market-data.zone). Disable with NOTIFICATION_SCHEDULER_ENABLED=false. */
@Component
@ConditionalOnProperty(prefix = "app.notifications", name = "scheduler-enabled", havingValue = "true")
public class NotificationScheduler {
    private static final Logger log = LoggerFactory.getLogger(NotificationScheduler.class);
    private final NotificationChecks checks;

    private final com.familywealth.insights.InsightAlerts insightAlerts;
    private final com.familywealth.insights.summary.MonthlySummaryService monthly;

    public NotificationScheduler(NotificationChecks checks, com.familywealth.insights.InsightAlerts insightAlerts,
                                 com.familywealth.insights.summary.MonthlySummaryService monthly) {
        this.checks = checks;
        this.insightAlerts = insightAlerts;
        this.monthly = monthly;
    }

    /** The monthly family summary, on the 1st at 08:00. */
    @Scheduled(cron = "${app.notifications.monthly-cron:0 0 8 1 * *}", zone = "${app.market-data.zone:Asia/Kolkata}")
    public void monthlySummary() {
        try {
            int n = monthly.sendAll(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")));
            log.info("Monthly summaries: {} sent", n);
        } catch (RuntimeException e) {
            log.error("Monthly summaries failed", e);
        }
    }

    /** Asset mix drift, unused tax-free allowance (Feb-Mar) and goals behind: once a morning, each at most once per period. */
    @Scheduled(cron = "${app.notifications.insights-cron:0 30 9 * * *}", zone = "${app.market-data.zone:Asia/Kolkata}")
    public void insightAlerts() {
        try {
            var c = insightAlerts.run(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")));
            log.info("Insight alerts: {} user(s), {} created", c.users(), c.created());
        } catch (RuntimeException e) {
            log.error("Insight alerts failed", e);
        }
    }

    @Scheduled(cron = "${app.notifications.daily-cron:0 0 18 * * MON-FRI}", zone = "${app.market-data.zone:Asia/Kolkata}")
    public void endOfDay() {
        try {
            var c = checks.endOfDay();
            log.info("End-of-day notifications: {} user(s), {} created", c.users(), c.created());
        } catch (RuntimeException e) {
            log.error("End-of-day notifications failed", e);
        }
    }

    @Scheduled(cron = "${app.notifications.sip-cron:0 0 8 * * *}", zone = "${app.market-data.zone:Asia/Kolkata}")
    public void sipReminders() {
        try {
            var c = checks.sipReminders();
            log.info("SIP reminders: {} user(s), {} created", c.users(), c.created());
        } catch (RuntimeException e) {
            log.error("SIP reminders failed", e);
        }
    }
}
