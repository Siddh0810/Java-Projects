package com.familywealth.watchlist;

import com.familywealth.watchlist.PriceAlert.Kind;
import com.familywealth.watchlist.WatchlistMath.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class WatchlistMathTest {
    static final LocalDate D = LocalDate.of(2026, 12, 11);
    static PricePoint p(LocalDate d, String v) { return new PricePoint(d, new BigDecimal(v)); }

    @Test
    void dayChangeNeedsARecentPreviousPrice() {
        Change c = WatchlistMath.dayChange(List.of(p(D.minusDays(3), "100"), p(D, "104.5"))).orElseThrow();   // over a weekend
        assertThat(c.pct()).isEqualByComparingTo("4.50");
        assertThat(c.amount()).isEqualByComparingTo("4.5");
        assertThat(WatchlistMath.dayChange(List.of(p(D.minusDays(30), "100"), p(D, "104")))).isEmpty();
        assertThat(WatchlistMath.dayChange(List.of(p(D, "104")))).isEmpty();
    }

    @Test
    void periodReturnsOnlyWhereHistoryReachesBack() {
        List<PricePoint> h = new ArrayList<>();
        h.add(p(D.minusMonths(3).minusDays(2), "80"));     // just before the 3-month mark (within tolerance)
        h.add(p(D.minusMonths(1), "90"));
        h.add(p(D.minusWeeks(1), "95"));
        h.add(p(D, "100"));
        Map<String, BigDecimal> r = WatchlistMath.returns(h);
        assertThat(r.get("1W")).isEqualByComparingTo("5.26");
        assertThat(r.get("1M")).isEqualByComparingTo("11.11");
        assertThat(r.get("3M")).isEqualByComparingTo("25.00");
        assertThat(r).doesNotContainKeys("6M", "1Y");      // not enough history: blank, not 0%
    }

    @Test
    void priceAlertsFireAtOrBeyondTheTargetOnFreshPricesOnly() {
        PricePoint latest = p(D, "250");
        assertThat(WatchlistMath.evaluate(Kind.PRICE_ABOVE, new BigDecimal("250"), latest, true, Optional.empty(), null)).isPresent();
        assertThat(WatchlistMath.evaluate(Kind.PRICE_ABOVE, new BigDecimal("251"), latest, true, Optional.empty(), null)).isEmpty();
        assertThat(WatchlistMath.evaluate(Kind.PRICE_BELOW, new BigDecimal("260"), latest, true, Optional.empty(), null).orElseThrow().message())
                .contains("250.00").contains("260.00");
        assertThat(WatchlistMath.evaluate(Kind.PRICE_ABOVE, new BigDecimal("200"), latest, false, Optional.empty(), null)).isEmpty();   // stale
    }

    @Test
    void moveAlertsFireOncePerPriceDateInTheirDirection() {
        List<PricePoint> h = List.of(p(D.minusDays(1), "100"), p(D, "94"));
        Optional<Change> day = WatchlistMath.dayChange(h);
        assertThat(WatchlistMath.evaluate(Kind.DAY_MOVE_DOWN, new BigDecimal("5"), h.getLast(), true, day, null)).isPresent();
        assertThat(WatchlistMath.evaluate(Kind.DAY_MOVE, new BigDecimal("6"), h.getLast(), true, day, null).orElseThrow().message()).startsWith("fell 6.00%");
        assertThat(WatchlistMath.evaluate(Kind.DAY_MOVE_UP, new BigDecimal("5"), h.getLast(), true, day, null)).isEmpty();
        assertThat(WatchlistMath.evaluate(Kind.DAY_MOVE_DOWN, new BigDecimal("7"), h.getLast(), true, day, null)).isEmpty();
        assertThat(WatchlistMath.evaluate(Kind.DAY_MOVE_DOWN, new BigDecimal("5"), h.getLast(), true, day, D)).isEmpty();   // already fired for this date
        assertThat(WatchlistMath.evaluate(Kind.DAY_MOVE, new BigDecimal("1"), h.getLast(), true, Optional.empty(), null)).isEmpty();
    }

    @Test
    void oneShotPriceAlertDisarmsAfterFiring() {
        PriceAlert a = new PriceAlert(1L, Kind.PRICE_ABOVE, BigDecimal.TEN, null);
        a.triggered(new BigDecimal("11"), D);
        assertThat(a.isActive()).isFalse();
        PriceAlert m = new PriceAlert(1L, Kind.DAY_MOVE, BigDecimal.ONE, null);
        m.triggered(new BigDecimal("11"), D);
        assertThat(m.isActive()).isTrue();
        assertThat(m.getTriggerCount()).isEqualTo(1);
    }
}
