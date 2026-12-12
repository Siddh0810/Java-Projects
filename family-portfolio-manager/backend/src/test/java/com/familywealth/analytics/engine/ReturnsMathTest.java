package com.familywealth.analytics.engine;

import com.familywealth.analytics.engine.ReturnsMath.Movement;
import com.familywealth.transaction.domain.Leg;
import com.familywealth.transaction.domain.TransactionType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class ReturnsMathTest {
    static final LocalDate D1 = LocalDate.of(2024, 1, 1), D2 = LocalDate.of(2024, 7, 1), D3 = LocalDate.of(2025, 1, 1);

    static Movement m(long id, long member, TransactionType type, LocalDate d, String net) {
        return new Movement(id, member, 10L, type, null, d, new BigDecimal(net), null, Set.of());
    }

    static Movement linked(long id, long member, TransactionType type, Leg leg, LocalDate d, String carried, Long... counterparts) {
        return new Movement(id, member, 10L, type, leg, d, BigDecimal.ZERO, carried == null ? null : new BigDecimal(carried), Set.of(counterparts));
    }

    @Test
    void purchasesSalesIncomeAndFeesBecomeSignedFlows() {
        List<CashFlow> f = ReturnsMath.flows(List.of(
                m(1, 1, TransactionType.BUY, D1, "1000"),
                m(2, 1, TransactionType.DIVIDEND, D2, "20"),
                m(3, 1, TransactionType.FEES, D2, "5"),
                m(4, 1, TransactionType.SELL, D3, "600"),
                m(5, 1, TransactionType.IDCW_REINVESTMENT, D2, "50"),
                m(6, 1, TransactionType.BONUS_SHARES, D2, "0"),
                m(7, 1, TransactionType.DEPOSIT, D1, "5000")), id -> true);
        assertThat(f).extracting(CashFlow::date).containsExactly(D1, D2, D3);
        assertThat(f).extracting(c -> c.amount().stripTrailingZeros().toPlainString()).containsExactly("-1000", "15", "600");
        assertThat(ReturnsMath.moneyIn(f)).isEqualByComparingTo("1000");
        assertThat(ReturnsMath.moneyOut(f)).isEqualByComparingTo("615");
    }

    @Test
    void transfersInsideTheScopeAreNotFlowsButCrossingItAreAtCarriedCost() {
        Movement out = linked(1, 1, TransactionType.TRANSFER_OUT, Leg.OUT, D2, "400", 2L);
        Movement in = linked(2, 2, TransactionType.TRANSFER_IN, Leg.IN, D2, "400", 1L);
        assertThat(ReturnsMath.flows(List.of(out, in), id -> id == 1 || id == 2)).isEmpty();           // whole family
        assertThat(ReturnsMath.flows(List.of(out), id -> id == 1)).extracting(c -> c.amount().toPlainString()).containsExactly("400");
        assertThat(ReturnsMath.flows(List.of(in), id -> id == 2)).extracting(c -> c.amount().toPlainString()).containsExactly("-400");
        // from outside the family with a stated cost
        Movement external = new Movement(3, 1L, 10L, TransactionType.TRANSFER_IN, Leg.IN, D1, new BigDecimal("250"), null, Set.of());
        assertThat(ReturnsMath.flows(List.of(external), id -> true)).extracting(c -> c.amount().toPlainString()).containsExactly("-250");
    }

    @Test
    void benchmarkBuysAndSellsUnitsOnTheSameDays() {
        NavigableMap<LocalDate, BigDecimal> px = new TreeMap<>(Map.of(D1, new BigDecimal("10"), D2, new BigDecimal("20"), D3, new BigDecimal("15")));
        List<CashFlow> flows = List.of(new CashFlow(D1, new BigDecimal("-1000")), new CashFlow(D2, new BigDecimal("400")));
        ReturnsMath.BenchmarkOutcome o = ReturnsMath.benchmark(flows, px, D3, new XirrCalculator());
        // 100 units bought at 10, 20 sold at 20, 80 left × 15
        assertThat(o.valueToday()).isEqualByComparingTo("1200");
        assertThat(o.xirr().available()).isTrue();
    }

    @Test
    void benchmarkIsUnavailableWithoutNearbyPricesOrWhenOversold() {
        NavigableMap<LocalDate, BigDecimal> px = new TreeMap<>(Map.of(D2, new BigDecimal("10")));
        assertThat(ReturnsMath.benchmark(List.of(new CashFlow(D1, new BigDecimal("-100"))), px, D3, new XirrCalculator()).reason())
                .contains("No benchmark price near");
        NavigableMap<LocalDate, BigDecimal> px2 = new TreeMap<>(Map.of(D1, new BigDecimal("10"), D2, new BigDecimal("5"), D3, new BigDecimal("5")));
        List<CashFlow> oversold = List.of(new CashFlow(D1, new BigDecimal("-100")), new CashFlow(D2, new BigDecimal("300")));
        assertThat(ReturnsMath.benchmark(oversold, px2, D3, new XirrCalculator()).reason()).contains("More was taken out");
    }
}
