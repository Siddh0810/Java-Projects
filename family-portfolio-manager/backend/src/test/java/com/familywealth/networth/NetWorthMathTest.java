package com.familywealth.networth;

import com.familywealth.networth.NetWorthItem.Compounding;
import com.familywealth.networth.NetWorthMath.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NetWorthMathTest {
    static final LocalDate START = LocalDate.of(2025, 1, 1);
    static Terms fd(Compounding c, LocalDate maturity) { return new Terms(new BigDecimal("100000"), new BigDecimal("7"), START, maturity, c); }

    @Test
    void quarterlyDepositCompoundsCompletedPeriodsAndAccruesThePart() {
        assertThat(NetWorthMath.depositValue(fd(Compounding.QUARTERLY, null), LocalDate.of(2026, 1, 1))).isEqualByComparingTo("107185.90");
        assertThat(NetWorthMath.depositValue(fd(Compounding.QUARTERLY, null), LocalDate.of(2026, 2, 15))).isEqualByComparingTo("108110.93");
        assertThat(NetWorthMath.depositValue(fd(Compounding.SIMPLE, null), LocalDate.of(2026, 1, 1))).isEqualByComparingTo("107000.00");
        assertThat(NetWorthMath.depositValue(fd(Compounding.YEARLY, null), START)).isEqualByComparingTo("100000.00");
    }

    @Test
    void depositStopsGrowingAtMaturityAndIsZeroBeforeStartOrAfterClosing() {
        Terms t = fd(Compounding.QUARTERLY, LocalDate.of(2026, 1, 1));
        Valuation after = NetWorthMath.valueOn(t, null, List.of(), LocalDate.of(2027, 6, 1));
        assertThat(after.state()).isEqualTo(State.MATURED);
        assertThat(after.amount()).isEqualByComparingTo("107185.90");
        assertThat(after.asOf()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(NetWorthMath.valueOn(t, null, List.of(), LocalDate.of(2024, 12, 1)).state()).isEqualTo(State.NOT_STARTED);
        Valuation closed = NetWorthMath.valueOn(t, LocalDate.of(2025, 6, 1), List.of(), LocalDate.of(2025, 7, 1));
        assertThat(closed.state()).isEqualTo(State.CLOSED);
        assertThat(closed.amount()).isEqualByComparingTo("0");
    }

    @Test
    void enteredValuesUseLatestOnOrBeforeTheDate() {
        List<Entry> es = List.of(new Entry(LocalDate.of(2025, 1, 31), new BigDecimal("500000"), "MANUAL"),
                new Entry(LocalDate.of(2025, 6, 30), new BigDecimal("520000"), "STATEMENT"));
        assertThat(NetWorthMath.valueOn(null, null, es, LocalDate.of(2025, 3, 1)).amount()).isEqualByComparingTo("500000");
        Valuation v = NetWorthMath.valueOn(null, null, es, LocalDate.of(2025, 8, 1));
        assertThat(v.amount()).isEqualByComparingTo("520000");
        assertThat(v.source()).isEqualTo("STATEMENT");
        assertThat(v.stale()).isFalse();
        assertThat(NetWorthMath.valueOn(null, null, es, LocalDate.of(2026, 1, 10)).stale()).isTrue();
    }

    @Test
    void missingValueIsNotZero() {
        Valuation v = NetWorthMath.valueOn(null, null, List.of(), LocalDate.of(2025, 3, 1));
        assertThat(v.state()).isEqualTo(State.NOT_VALUED);
        assertThat(v.amount()).isNull();
        assertThat(NetWorthMath.share(null, new BigDecimal("50"))).isNull();
    }

    @Test
    void ownershipShare() {
        assertThat(NetWorthMath.share(new BigDecimal("8000000"), new BigDecimal("50"))).isEqualByComparingTo("4000000.00");
        assertThat(NetWorthMath.share(new BigDecimal("100.01"), new BigDecimal("33.33"))).isEqualByComparingTo("33.33");
    }
}
