package com.familywealth.topup;

import com.familywealth.marketdata.IntradayQuotes.Quote;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.*;

import static org.assertj.core.api.Assertions.assertThat;

class TopupSignalsTest {
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final Instant NOON = LocalDateTime.of(2026, 12, 16, 12, 0).atZone(IST).toInstant();

    static Quote q(String changePct, Instant at) { return new Quote("NSEI.INDX", new BigDecimal("24000"), new BigDecimal("24400"), new BigDecimal(changePct), at); }

    @Test
    void aFallBeyondTheRuleMeetsItAndAnExactlyEqualFallToo() {
        var drop = new BigDecimal("1.50");
        assertThat(TopupSignals.evaluate(q("-1.80", NOON.minusSeconds(900)), drop, true, NOON, IST).meetsRule()).isTrue();
        assertThat(TopupSignals.evaluate(q("-1.50", NOON.minusSeconds(900)), drop, true, NOON, IST).meetsRule()).isTrue();
        assertThat(TopupSignals.evaluate(q("-1.49", NOON.minusSeconds(900)), drop, true, NOON, IST).meetsRule()).isFalse();
        assertThat(TopupSignals.evaluate(q("0.70", NOON.minusSeconds(900)), drop, true, NOON, IST).meetsRule()).isFalse();
    }

    @Test
    void yesterdaysPriceNeverTriggersEvenIfItWasAFall() {
        var r = TopupSignals.evaluate(q("-3.00", NOON.minus(Duration.ofHours(20))), new BigDecimal("1"), true, NOON, IST);
        assertThat(r.status()).isEqualTo(TopupSignals.Status.NOT_TODAY);
        assertThat(r.meetsRule()).isFalse();
    }

    @Test
    void anOldQuoteFromTodayIsShownWithAWarning() {
        var r = TopupSignals.evaluate(q("-2.00", NOON.minus(Duration.ofMinutes(90))), new BigDecimal("1"), true, NOON, IST);
        assertThat(r.status()).isEqualTo(TopupSignals.Status.OLD);
        assertThat(r.note()).contains("90 minutes old");
    }

    @Test
    void noFeedOrNoQuoteIsSaidPlainlyAndNeverCountsAsAFall() {
        assertThat(TopupSignals.evaluate(null, BigDecimal.ONE, false, NOON, IST).status()).isEqualTo(TopupSignals.Status.NOT_CONFIGURED);
        var missing = TopupSignals.evaluate(null, BigDecimal.ONE, true, NOON, IST);
        assertThat(missing.status()).isEqualTo(TopupSignals.Status.MISSING);
        assertThat(missing.meetsRule()).isFalse();
    }
}
