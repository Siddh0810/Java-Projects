package com.familywealth.marketdata.refresh;

import com.familywealth.common.exception.ConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Scheduled refreshes (times in app.market-data.zone, Asia/Kolkata by default):
 * <ul>
 *   <li>after the Indian equity close: stock/ETF prices and FX (Mon–Fri 16:15)</li>
 *   <li>after AMFI publishes NAVs: all prices again (Mon–Sat 23:15)</li>
 * </ul>
 * Disable with MARKET_DATA_SCHEDULER_ENABLED=false (e.g. on all but one instance; the run lock
 * prevents overlap anyway).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "app.market-data", name = "scheduler-enabled", havingValue = "true")
public class MarketDataScheduler {
    private static final Logger log = LoggerFactory.getLogger(MarketDataScheduler.class);
    private final MarketDataRefreshService refresh;

    public MarketDataScheduler(MarketDataRefreshService refresh) {
        this.refresh = refresh;
    }

    @Scheduled(cron = "${app.market-data.equity-cron:0 15 16 * * MON-FRI}", zone = "${app.market-data.zone:Asia/Kolkata}")
    public void afterEquityClose() {
        run("equity close", () -> {
            refresh.refreshPrices(MarketDataRun.Trigger.SCHEDULED, null);
            refresh.refreshFx(MarketDataRun.Trigger.SCHEDULED);
        });
    }

    @Scheduled(cron = "${app.market-data.nav-cron:0 15 23 * * MON-SAT}", zone = "${app.market-data.zone:Asia/Kolkata}")
    public void afterNavPublication() {
        run("NAV publication", () -> refresh.refreshPrices(MarketDataRun.Trigger.SCHEDULED, null));
    }

    private void run(String what, Runnable job) {
        try {
            job.run();
        } catch (ConflictException e) {
            log.info("Skipped scheduled refresh ({}): another run is in progress", what);
        } catch (RuntimeException e) {
            log.error("Scheduled market data refresh ({}) failed", what, e);
        }
    }
}
