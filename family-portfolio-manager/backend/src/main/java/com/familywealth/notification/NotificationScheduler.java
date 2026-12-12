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

    public NotificationScheduler(NotificationChecks checks) {
        this.checks = checks;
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
