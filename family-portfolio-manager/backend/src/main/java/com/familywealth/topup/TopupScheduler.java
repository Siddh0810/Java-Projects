package com.familywealth.topup;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The midday Lumpsum Check: 12:00 on weekdays (India time), leaving time before the 3 PM mutual fund cut-off. */
@Component
@ConditionalOnProperty(prefix = "app.topup", name = "scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class TopupScheduler {
    private static final Logger log = LoggerFactory.getLogger(TopupScheduler.class);
    private final TopupService service;

    public TopupScheduler(TopupService service) { this.service = service; }

    @Scheduled(cron = "${app.topup.check-cron:0 0 12 * * MON-FRI}", zone = "${app.market-data.zone:Asia/Kolkata}")
    public void midday() {
        try {
            var r = service.checkAll();
            log.info("Lumpsum check: {} active rules, {} quotes, {} alerts", r.rules(), r.quoted(), r.alerts());
        } catch (RuntimeException e) {
            log.error("Lumpsum check failed", e);
        }
    }
}
