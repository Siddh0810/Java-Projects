package com.familywealth.holdings.engine;

import com.familywealth.transaction.domain.Leg;
import com.familywealth.transaction.domain.TransactionType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.familywealth.transaction.domain.TransactionType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Deterministic financial test cases for the ledger replay engine (spec sections 26 and 35).
 * Every expected value below is hand-computed and shown in comments.
 */
class PositionLedgerEngineTest {

    private final PositionLedgerEngine engine = new PositionLedgerEngine();
    private long nextId = 1;

    private static LocalDate d(String s) { return LocalDate.parse(s); }
    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    private LedgerEntry tx(TransactionType type, String date, String qty, String gross, String charges) {
        return LedgerEntry.simple(nextId++, type, d(date), qty, gross, charges);
    }

    private LedgerEntry full(TransactionType type, Leg leg, String date, String qty, String gross, String charges, String taxes,
                             String fx, String ratioFrom, String ratioTo, String pct, Long link) {
        return new LedgerEntry(nextId++, type, leg, d(date),
                qty == null ? null : bd(qty), gross == null ? null : bd(gross), charges == null ? null : bd(charges),
                taxes == null ? null : bd(taxes), fx == null ? null : bd(fx),
                ratioFrom == null ? null : bd(ratioFrom), ratioTo == null ? null : bd(ratioTo), pct == null ? null : bd(pct), link);
    }

    @Nested
    @DisplayName("Stocks")
    class Stocks {

        @Test
        @DisplayName("TEST 1: multiple purchases -> total quantity, average cost and cost basis")
        void multiplePurchases() {
            // 10 @ 100 + 20 brokerage = 1020; 5 @ 120 + 10 = 610; 15 @ 90 + 0 = 1350 -> 30 units, 2980 cost
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "10", "1000", "20"),
                    tx(BUY, "2024-02-10", "5", "600", "10"),
                    tx(BUY, "2024-03-10", "15", "1350", "0")));
            assertThat(s.quantity()).isEqualByComparingTo("30");
            assertThat(s.costBasis()).isEqualByComparingTo("2980");
            assertThat(s.averageCost()).isEqualByComparingTo("99.33333333");
            assertThat(s.openLots()).hasSize(3);
            assertThat(s.realizedPnl()).isEqualByComparingTo("0");
            assertThat(s.totalInvestedBase()).isEqualByComparingTo("2980");
        }

        @Test
        @DisplayName("TEST 2: partial sale uses FIFO and realizes P&L against the oldest lots")
        void partialSaleFifo() {
            // Lots: L1 10 @ cost 1020, L2 5 @ cost 610.
            // Sell 12 @ 150 = 1800 gross, 18 charges -> proceeds 1782.
            // FIFO: all of L1 (cost 1020) + 2 of L2 (cost 610*2/5 = 244) -> cost 1264, realized 518.
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "10", "1000", "20"),
                    tx(BUY, "2024-02-10", "5", "600", "10"),
                    tx(SELL, "2024-06-01", "12", "1800", "18")));
            assertThat(s.quantity()).isEqualByComparingTo("3");
            assertThat(s.costBasis()).isEqualByComparingTo("366");          // 610 - 244
            assertThat(s.realizedPnl()).isEqualByComparingTo("518");
            assertThat(s.disposals()).hasSize(2);
            Disposal first = s.disposals().get(0);
            assertThat(first.quantity()).isEqualByComparingTo("10");
            assertThat(first.cost()).isEqualByComparingTo("1020");
            assertThat(first.proceeds()).isEqualByComparingTo("1485");      // 1782 * 10/12
            Disposal second = s.disposals().get(1);
            assertThat(second.proceeds()).isEqualByComparingTo("297");      // remainder 1782 - 1485
            assertThat(first.proceeds().add(second.proceeds())).isEqualByComparingTo("1782");
            assertThat(first.holdingPeriodDays()).isEqualTo(143);
        }

        @Test
        @DisplayName("Complete sale closes the position with zero cost basis and exact realized P&L")
        void completeSale() {
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "3", "100", "0"),
                    tx(BUY, "2024-01-11", "3", "100", "0"),
                    tx(BUY, "2024-01-12", "3", "100", "0"),
                    tx(SELL, "2024-02-01", "9", "400", "0")));
            assertThat(s.quantity()).isEqualByComparingTo("0");
            assertThat(s.costBasis()).isEqualByComparingTo("0");
            assertThat(s.averageCost()).isNull();
            assertThat(s.realizedPnl()).isEqualByComparingTo("100");
            // Proceeds 400 split 3 ways: 133.3333 + 133.3333 + 133.3334 - no drift
            assertThat(s.disposals().stream().map(Disposal::proceeds).reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualByComparingTo("400");
        }

        @Test
        void sellingMoreThanHeldIsRejected() {
            assertThatThrownBy(() -> engine.replay(List.of(
                    tx(BUY, "2024-01-10", "10", "1000", "0"),
                    tx(SELL, "2024-02-10", "11", "1200", "0"))))
                    .isInstanceOf(LedgerReplayException.class)
                    .satisfies(e -> assertThat(((LedgerReplayException) e).code()).isEqualTo("INSUFFICIENT_HOLDINGS"));
        }

        @Test
        @DisplayName("A back-dated sale before the purchase is rejected even if entered later")
        void backDatedSaleBeforePurchase() {
            assertThatThrownBy(() -> engine.replay(List.of(
                    tx(BUY, "2024-03-10", "10", "1000", "0"),
                    tx(SELL, "2024-02-10", "5", "600", "0"))))
                    .isInstanceOf(LedgerReplayException.class);
        }

        @Test
        @DisplayName("Same-day buy then sell is allowed regardless of entry order")
        void sameDayOrdering() {
            var sell = tx(SELL, "2024-03-10", "5", "550", "0");
            var buy = tx(BUY, "2024-03-10", "10", "1000", "0");
            var s = engine.replay(List.of(sell, buy));
            assertThat(s.quantity()).isEqualByComparingTo("5");
            assertThat(s.realizedPnl()).isEqualByComparingTo("50");
        }

        @Test
        @DisplayName("Stock split changes quantity but not cost; no P&L is generated")
        void stockSplit() {
            // 10 @ 1000 = 10000; 1:5 split -> 50 units, cost 10000, avg 200
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "10", "10000", "0"),
                    full(STOCK_SPLIT, null, "2024-05-01", null, null, null, null, null, "1", "5", null, null),
                    tx(SELL, "2024-06-01", "25", "5500", "0")));
            assertThat(s.quantity()).isEqualByComparingTo("25");
            assertThat(s.costBasis()).isEqualByComparingTo("5000");
            assertThat(s.realizedPnl()).isEqualByComparingTo("500");       // 5500 - 25*200
        }

        @Test
        @DisplayName("Purchases on the split ex-date are not split again")
        void buyOnSplitDate() {
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "10", "10000", "0"),
                    tx(BUY, "2024-05-01", "5", "1000", "0"),
                    full(STOCK_SPLIT, null, "2024-05-01", null, null, null, null, null, "1", "5", null, null)));
            assertThat(s.quantity()).isEqualByComparingTo("55");
        }

        @Test
        @DisplayName("Bonus shares add a zero-cost lot; total cost unchanged, average cost falls")
        void bonusShares() {
            // 10 @ 100 = 1000; 1:1 bonus -> 20 units, cost 1000, avg 50
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "10", "1000", "0"),
                    full(BONUS_SHARES, null, "2024-04-01", null, null, null, null, null, "1", "1", null, null)));
            assertThat(s.quantity()).isEqualByComparingTo("20");
            assertThat(s.costBasis()).isEqualByComparingTo("1000");
            assertThat(s.averageCost()).isEqualByComparingTo("50");
            assertThat(s.realizedPnl()).isEqualByComparingTo("0");
            assertThat(s.lots().get(1).origin()).isEqualTo(LotOrigin.BONUS);
            assertThat(s.lots().get(1).acquiredOn()).isEqualTo(d("2024-04-01"));
        }

        @Test
        @DisplayName("Bonus ratio credits only whole shares")
        void bonusRatioFloors() {
            // 7 shares, 1 bonus for every 2 held -> 3 (3.5 floored)
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "7", "700", "0"),
                    full(BONUS_SHARES, null, "2024-04-01", null, null, null, null, null, "2", "1", null, null)));
            assertThat(s.quantity()).isEqualByComparingTo("10");
        }

        @Test
        @DisplayName("Dividends are income, not cost reduction, and do not change holdings")
        void dividend() {
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "10", "1000", "0"),
                    full(DIVIDEND, null, "2024-07-01", null, "50", null, "5", null, null, null, null, null)));
            assertThat(s.quantity()).isEqualByComparingTo("10");
            assertThat(s.costBasis()).isEqualByComparingTo("1000");
            assertThat(s.incomeBase()).isEqualByComparingTo("50");
            assertThat(s.taxesWithheldBase()).isEqualByComparingTo("5");
        }

        @Test
        @DisplayName("Foreign-currency purchase and sale compute base-currency P&L including FX movement")
        void multiCurrency() {
            // Buy 10 @ USD 100 at 83 INR -> cost 1000 USD / 83000 INR
            // Sell 10 @ USD 110 at 85 INR -> proceeds 1100 USD / 93500 INR
            var s = engine.replay(List.of(
                    full(BUY, null, "2024-01-10", "10", "1000", "0", "0", "83", null, null, null, null),
                    full(SELL, null, "2024-06-10", "10", "1100", "0", "0", "85", null, null, null, null)));
            assertThat(s.realizedPnl()).isEqualByComparingTo("100");
            assertThat(s.realizedPnlBase()).isEqualByComparingTo("10500");
        }

        @Test
        @DisplayName("Standalone charges are expensed, not added to cost basis")
        void standaloneCharges() {
            var s = engine.replay(List.of(
                    tx(BUY, "2024-01-10", "10", "1000", "0"),
                    tx(CHARGES, "2024-01-31", null, "25", "0")));
            assertThat(s.costBasis()).isEqualByComparingTo("1000");
            assertThat(s.expensedChargesBase()).isEqualByComparingTo("25");
        }
    }

    @Nested
    @DisplayName("Mutual funds")
    class MutualFunds {

        @Test
        @DisplayName("TEST 3: SIP installments increase units and cost basis")
        void sipInstallments() {
            // 5000 @ 50 = 100 units; 5000 @ 40 = 125 units; 5000 @ 62.5 = 80 units
            var s = engine.replay(List.of(
                    tx(SIP_PURCHASE, "2024-01-05", "100", "5000", "0"),
                    tx(SIP_PURCHASE, "2024-02-05", "125", "5000", "0"),
                    tx(SIP_PURCHASE, "2024-03-05", "80", "5000", "0")));
            assertThat(s.quantity()).isEqualByComparingTo("305");
            assertThat(s.costBasis()).isEqualByComparingTo("15000");
            assertThat(s.averageCost()).isEqualByComparingTo("49.18032787");
        }

        @Test
        @DisplayName("Additional lump-sum purchase adds a lot")
        void additionalPurchase() {
            var s = engine.replay(List.of(
                    tx(LUMP_SUM_PURCHASE, "2024-01-05", "1000.123", "25000", "1.25"),
                    tx(ADDITIONAL_PURCHASE, "2024-06-05", "200.5", "6000", "0.3")));
            assertThat(s.quantity()).isEqualByComparingTo("1200.623");
            assertThat(s.costBasis()).isEqualByComparingTo("31001.55");
        }

        @Test
        @DisplayName("TEST 4: partial redemption reduces units FIFO and realizes P&L")
        void partialRedemption() {
            // Lots: 100 u cost 5000, 125 u cost 5000. Redeem 150 u @ NAV 60 = 9000.
            // FIFO cost: 5000 + 5000*50/125 = 7000 -> realized 2000. Remaining 75 u cost 3000.
            var s = engine.replay(List.of(
                    tx(SIP_PURCHASE, "2024-01-05", "100", "5000", "0"),
                    tx(SIP_PURCHASE, "2024-02-05", "125", "5000", "0"),
                    tx(PARTIAL_REDEMPTION, "2024-09-05", "150", "9000", "0")));
            assertThat(s.quantity()).isEqualByComparingTo("75");
            assertThat(s.costBasis()).isEqualByComparingTo("3000");
            assertThat(s.realizedPnl()).isEqualByComparingTo("2000");
        }

        @Test
        @DisplayName("Full redemption without quantity redeems all units")
        void fullRedemption() {
            var s = engine.replay(List.of(
                    tx(SIP_PURCHASE, "2024-01-05", "100.123", "5000", "0"),
                    tx(FULL_REDEMPTION, "2024-09-05", null, "6000", "0")));
            assertThat(s.quantity()).isEqualByComparingTo("0");
            assertThat(s.realizedPnl()).isEqualByComparingTo("1000");
        }

        @Test
        void fullRedemptionQuantityMismatchRejected() {
            assertThatThrownBy(() -> engine.replay(List.of(
                    tx(SIP_PURCHASE, "2024-01-05", "100", "5000", "0"),
                    tx(FULL_REDEMPTION, "2024-09-05", "90", "6000", "0"))))
                    .isInstanceOf(LedgerReplayException.class);
        }

        @Test
        @DisplayName("IDCW reinvestment: income recognised once, new units at reinvested cost (no double count)")
        void idcwReinvestment() {
            // 100 units cost 1000; IDCW 100 gross, 10 TDS -> 90 reinvested -> 9 units @ 10
            var s = engine.replay(List.of(
                    tx(LUMP_SUM_PURCHASE, "2024-01-05", "100", "1000", "0"),
                    full(IDCW_REINVESTMENT, null, "2024-04-05", "9", "100", null, "10", null, null, null, null, null)));
            assertThat(s.quantity()).isEqualByComparingTo("109");
            assertThat(s.costBasis()).isEqualByComparingTo("1090");
            assertThat(s.incomeBase()).isEqualByComparingTo("100");
            assertThat(s.taxesWithheldBase()).isEqualByComparingTo("10");
            assertThat(s.totalInvestedBase()).isEqualByComparingTo("1000"); // external money only
        }

        @Test
        @DisplayName("Switch out realizes P&L like a redemption")
        void switchOut() {
            var s = engine.replay(List.of(
                    tx(LUMP_SUM_PURCHASE, "2024-01-05", "100", "1000", "0"),
                    tx(SWITCH_OUT, "2024-04-05", "100", "1200", "0")));
            assertThat(s.realizedPnl()).isEqualByComparingTo("200");
        }
    }

    @Nested
    @DisplayName("Linked movements")
    class Linked {

        @Test
        @DisplayName("Transfer between family members carries cost and dates without realizing P&L")
        void transferBetweenMembers() {
            var buy1 = tx(BUY, "2020-01-10", "10", "1000", "0");
            var buy2 = tx(BUY, "2022-01-10", "10", "1500", "0");
            var out = full(TRANSFER_OUT, Leg.OUT, "2024-01-01", "15", null, null, null, null, null, null, null, null);
            var source = engine.replay(List.of(buy1, buy2, out));
            assertThat(source.quantity()).isEqualByComparingTo("5");
            assertThat(source.costBasis()).isEqualByComparingTo("750");
            assertThat(source.realizedPnl()).isEqualByComparingTo("0");
            assertThat(source.disposals()).isEmpty();

            var in = full(TRANSFER_IN, Leg.IN, "2024-01-01", "15", null, null, null, null, null, null, null, out.transactionId());
            var target = engine.replay(List.of(in), source.carriedOut());
            assertThat(target.quantity()).isEqualByComparingTo("15");
            assertThat(target.costBasis()).isEqualByComparingTo("1750");
            assertThat(target.lots().get(0).acquiredOn()).isEqualTo(d("2020-01-10"));
            assertThat(target.totalInvestedBase()).isEqualByComparingTo("0");
            // TEST 10 building block: total family cost is conserved across the transfer
            assertThat(source.costBasis().add(target.costBasis())).isEqualByComparingTo("2500");
            assertThat(source.quantity().add(target.quantity())).isEqualByComparingTo("20");
        }

        @Test
        void unresolvedTransferInIsRejected() {
            assertThatThrownBy(() -> engine.replay(List.of(
                    full(TRANSFER_IN, Leg.IN, "2024-01-01", "15", null, null, null, null, null, null, null, 999L))))
                    .isInstanceOf(LedgerReplayException.class);
        }

        @Test
        @DisplayName("Merger moves the full cost basis into the new company's shares")
        void merger() {
            var buy = tx(BUY, "2020-01-10", "100", "10000", "0");
            var out = full(MERGER, Leg.OUT, "2023-07-13", null, null, null, null, null, null, null, null, null);
            var old = engine.replay(List.of(buy, out));
            assertThat(old.quantity()).isEqualByComparingTo("0");
            assertThat(old.realizedPnl()).isEqualByComparingTo("0");
            // Swap ratio 1.68 new shares per old share -> 168 shares
            var in = full(MERGER, Leg.IN, "2023-07-13", "168", null, null, null, null, null, null, null, out.transactionId());
            var merged = engine.replay(List.of(in), old.carriedOut());
            assertThat(merged.quantity()).isEqualByComparingTo("168");
            assertThat(merged.costBasis()).isEqualByComparingTo("10000");
            assertThat(merged.lots().get(0).acquiredOn()).isEqualTo(d("2020-01-10"));
        }

        @Test
        @DisplayName("Demerger apportions cost between parent and resulting company")
        void demerger() {
            var buy1 = tx(BUY, "2020-01-10", "60", "6000", "0");
            var buy2 = tx(BUY, "2021-01-10", "40", "6000", "0");
            var out = full(DEMERGER, Leg.OUT, "2023-08-01", null, null, null, null, null, null, null, "0.25", null);
            var parent = engine.replay(List.of(buy1, buy2, out));
            assertThat(parent.quantity()).isEqualByComparingTo("100");
            assertThat(parent.costBasis()).isEqualByComparingTo("9000");   // 12000 * 0.75
            var in = full(DEMERGER, Leg.IN, "2023-08-01", "100", null, null, null, null, null, null, null, out.transactionId());
            var child = engine.replay(List.of(in), parent.carriedOut());
            assertThat(child.quantity()).isEqualByComparingTo("100");
            assertThat(child.costBasis()).isEqualByComparingTo("3000");
            assertThat(child.lots()).hasSize(2);
            assertThat(child.lots().get(0).remainingQuantity()).isEqualByComparingTo("60");
            assertThat(child.lots().get(0).remainingCost()).isEqualByComparingTo("1500");
        }
    }

    @Test
    @DisplayName("Replay is deterministic and independent of input order")
    void deterministic() {
        List<LedgerEntry> entries = new ArrayList<>(List.of(
                tx(BUY, "2024-01-10", "10", "1000", "20"),
                tx(BUY, "2024-02-10", "5", "600", "10"),
                tx(SELL, "2024-06-01", "12", "1800", "18"),
                tx(DIVIDEND, "2024-07-01", null, "30", "0")));
        var a = engine.replay(entries);
        java.util.Collections.reverse(entries);
        var b = engine.replay(entries, Map.of());
        assertThat(a.realizedPnl()).isEqualByComparingTo(b.realizedPnl());
        assertThat(a.costBasis()).isEqualByComparingTo(b.costBasis());
        assertThat(a.incomeBase()).isEqualByComparingTo(b.incomeBase());
    }
}
