package com.familywealth.snapshot;

import com.familywealth.holdings.engine.LedgerEntry;
import com.familywealth.holdings.engine.PositionLedgerEngine;
import com.familywealth.holdings.engine.PositionState;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.snapshot.SnapshotCalculator.DayValue;
import com.familywealth.snapshot.SnapshotCalculator.Position;
import com.familywealth.snapshot.SnapshotCalculator.PricePoint;
import com.familywealth.transaction.domain.TransactionType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class SnapshotCalculatorTest {
    static final long MEMBER = 1L, STOCK = 10L, US_STOCK = 20L;
    // 2026-03-02 is a Monday
    static final LocalDate MON = LocalDate.of(2026, 3, 2), TUE = MON.plusDays(1), WED = MON.plusDays(2), THU = MON.plusDays(3), FRI = MON.plusDays(4);

    final SnapshotCalculator calc = new SnapshotCalculator("INR", 4);
    long id = 1;

    LedgerEntry e(TransactionType type, LocalDate d, String qty, String gross) {
        return LedgerEntry.simple(id++, type, d, qty, gross, "0");
    }

    /** States after each trade date, exactly as the snapshot service builds them. */
    NavigableMap<LocalDate, PositionState> states(LedgerEntry... entries) {
        PositionLedgerEngine engine = new PositionLedgerEngine();
        NavigableMap<LocalDate, PositionState> out = new TreeMap<>();
        for (LocalDate d : new TreeSet<>(Arrays.stream(entries).map(LedgerEntry::tradeDate).toList())) {
            out.put(d, engine.replay(Arrays.stream(entries).filter(x -> !x.tradeDate().isAfter(d)).toList()));
        }
        return out;
    }

    static NavigableMap<LocalDate, PricePoint> prices(Object... dateThenPrice) {
        NavigableMap<LocalDate, PricePoint> m = new TreeMap<>();
        for (int i = 0; i < dateThenPrice.length; i += 2) {
            m.put((LocalDate) dateThenPrice[i], new PricePoint(new BigDecimal((String) dateThenPrice[i + 1]), DataQuality.END_OF_DAY));
        }
        return m;
    }

    List<DayValue> run(List<LocalDate> days, List<Position> positions, Map<Long, NavigableMap<LocalDate, PricePoint>> prices,
                       Map<String, NavigableMap<LocalDate, BigDecimal>> fx, List<AccountLevelEntry> accountLevel) {
        return calc.values(MEMBER, days, positions, prices, fx, accountLevel);
    }

    @Test
    void pricesCarryForwardAndValuesFollowTheLedger() {
        Position p = new Position(MEMBER, STOCK, "INR", states(
                e(TransactionType.BUY, MON, "10", "1000"),
                e(TransactionType.SELL, THU, "4", "480")));
        List<DayValue> v = run(List.of(MON, TUE, WED, THU, FRI), List.of(p),
                Map.of(STOCK, prices(MON, "100", WED, "110", THU, "120")), Map.of(), List.of());

        assertThat(v.get(1).marketValueBase()).isEqualByComparingTo("1000");     // Tuesday uses Monday's price
        assertThat(v.get(2).marketValueBase()).isEqualByComparingTo("1100");
        assertThat(v.get(3).marketValueBase()).isEqualByComparingTo("720");      // 6 left × 120
        assertThat(v.get(3).investedBase()).isEqualByComparingTo("600");
        assertThat(v.get(3).realizedPnlBase()).isEqualByComparingTo("80");       // 480 − 4 × 100
        assertThat(v.get(4).marketValueBase()).isEqualByComparingTo("720");      // Friday: Thursday's price
        // Total P&L moves only with prices, not with the sale itself: Wed 100, Thu 120 + 80 = 200
        assertThat(v.get(2).totalPnlBase()).isEqualByComparingTo("100");
        assertThat(v.get(3).totalPnlBase()).isEqualByComparingTo("200");
        assertThat(v).allMatch(DayValue::complete);
    }

    @Test
    void purchaseAtMarketPriceDoesNotChangeTotalPnl() {
        Position p = new Position(MEMBER, STOCK, "INR", states(
                e(TransactionType.BUY, MON, "10", "1000"),
                e(TransactionType.BUY, TUE, "10", "1000")));
        List<DayValue> v = run(List.of(MON, TUE), List.of(p), Map.of(STOCK, prices(MON, "100")), Map.of(), List.of());
        assertThat(v.get(1).marketValueBase()).isEqualByComparingTo("2000");
        assertThat(v.get(1).totalPnlBase()).isEqualByComparingTo(v.get(0).totalPnlBase());
    }

    @Test
    void missingPriceIsCountedNotValuedAtZero() {
        Position p = new Position(MEMBER, STOCK, "INR", states(e(TransactionType.BUY, MON, "10", "1000")));
        DayValue v = run(List.of(MON), List.of(p), Map.of(), Map.of(), List.of()).getFirst();
        assertThat(v.unpricedPositions()).isEqualTo(1);
        assertThat(v.complete()).isFalse();
        assertThat(v.investedBase()).isEqualByComparingTo("1000");
        assertThat(v.pricedCostBase()).isEqualByComparingTo("0");
        assertThat(v.unrealizedPnlBase()).isEqualByComparingTo("0");             // no fake −1000 loss
    }

    @Test
    void stalePricesAreFlaggedAndVeryOldOnesNotUsed() {
        Position p = new Position(MEMBER, STOCK, "INR", states(e(TransactionType.BUY, MON.minusDays(200), "1", "100")));
        Map<Long, NavigableMap<LocalDate, PricePoint>> px = Map.of(STOCK, prices(MON.minusDays(10), "105", MON.minusDays(120), "90"));
        DayValue v = run(List.of(MON), List.of(p), px, Map.of(), List.of()).getFirst();
        assertThat(v.stalePositions()).isEqualTo(1);                             // 10 days old > 4-day limit
        assertThat(v.marketValueBase()).isEqualByComparingTo("105");
        DayValue tooOld = run(List.of(MON.minusDays(20)), List.of(p), px, Map.of(), List.of()).getFirst();
        assertThat(tooOld.unpricedPositions()).isEqualTo(1);                     // only a 100-day-old price exists then
    }

    @Test
    void accountLevelFeesAndDividendsCountFromTheirDate() {
        Position p = new Position(MEMBER, STOCK, "INR", states(e(TransactionType.BUY, MON, "1", "100")));
        List<AccountLevelEntry> acct = List.of(
                new AccountLevelEntry(MEMBER, TransactionType.FEES, WED, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("30")),
                new AccountLevelEntry(MEMBER, TransactionType.DIVIDEND_RECEIPT, THU, new BigDecimal("12"), BigDecimal.ZERO, BigDecimal.ZERO),
                new AccountLevelEntry(2L, TransactionType.FEES, MON, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("999")));
        List<DayValue> v = run(List.of(TUE, WED, THU), List.of(p), Map.of(STOCK, prices(MON, "100")), Map.of(), acct);
        assertThat(v.get(0).totalPnlBase()).isEqualByComparingTo("0");
        assertThat(v.get(1).totalPnlBase()).isEqualByComparingTo("-30");
        assertThat(v.get(2).totalPnlBase()).isEqualByComparingTo("-18");
    }

    @Test
    void foreignHoldingsNeedARecentExchangeRate() {
        Position p = new Position(MEMBER, US_STOCK, "USD", states(e(TransactionType.BUY, MON, "2", "100")));
        Map<Long, NavigableMap<LocalDate, PricePoint>> px = Map.of(US_STOCK, prices(MON, "60"));
        assertThat(run(List.of(MON), List.of(p), px, Map.of(), List.of()).getFirst().unpricedPositions()).isEqualTo(1);
        NavigableMap<LocalDate, BigDecimal> usd = new TreeMap<>(Map.of(MON.minusDays(1), new BigDecimal("83")));
        DayValue v = run(List.of(MON), List.of(p), px, Map.of("USD", usd), List.of()).getFirst();
        assertThat(v.marketValueBase()).isEqualByComparingTo("9960");            // 2 × 60 × 83
    }

    @Test
    void weekdayHelpers() {
        assertThat(SnapshotCalculator.weekdays(FRI, FRI.plusDays(3))).containsExactly(FRI, FRI.plusDays(3));
        assertThat(SnapshotCalculator.weekdayOnOrBefore(FRI.plusDays(2))).isEqualTo(FRI);
    }
}
