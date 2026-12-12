package com.familywealth.snapshot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps daily values current: every couple of minutes it rebuilds members with pending changes
 * (imports, back-dated trades, loaded price history), and each night after the NAV refresh it makes
 * sure today's values are recorded. Disable with SNAPSHOT_SCHEDULER_ENABLED=false.
 */
@Component
@ConditionalOnProperty(prefix = "app.snapshots", name = "scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class SnapshotScheduler {
    private static final Logger log = LoggerFactory.getLogger(SnapshotScheduler.class);
    private final SnapshotService snapshots;
    private final SnapshotInvalidator invalidator;

    public SnapshotScheduler(SnapshotService snapshots, SnapshotInvalidator invalidator) {
        this.snapshots = snapshots;
        this.invalidator = invalidator;
    }

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "${app.snapshots.rebuild-interval:PT2M}")
    public void rebuildPending() {
        try {
            snapshots.processDirty();
        } catch (RuntimeException e) {
            log.error("Daily value rebuild failed", e);
        }
    }

    @Scheduled(cron = "${app.snapshots.nightly-cron:0 45 23 * * MON-FRI}", zone = "${app.market-data.zone:Asia/Kolkata}")
    public void recordToday() {
        try {
            invalidator.everyone(snapshots.today());
            snapshots.processDirty();
        } catch (RuntimeException e) {
            log.error("Nightly daily value snapshot failed", e);
        }
    }
}
