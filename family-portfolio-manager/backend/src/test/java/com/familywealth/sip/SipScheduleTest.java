package com.familywealth.sip;

import com.familywealth.sip.SipPlan.Frequency;
import com.familywealth.sip.SipSchedule.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SipScheduleTest {
    static final LocalDate START = LocalDate.of(2025, 1, 20);

    static Plan monthly(String amount, String stepUp) {
        return new Plan(Frequency.MONTHLY, 5, null, START, null, new BigDecimal(amount), stepUp == null ? null : new BigDecimal(stepUp));
    }

    @Test
    void monthlyDuesStartOnTheFirstDayOnOrAfterStart() {
        List<Due> d = SipSchedule.dues(monthly("5000", null), LocalDate.of(2025, 5, 5));
        assertThat(d).extracting(Due::date).containsExactly(LocalDate.of(2025, 2, 5), LocalDate.of(2025, 3, 5),
                LocalDate.of(2025, 4, 5), LocalDate.of(2025, 5, 5));
    }

    @Test
    void quarterlyWeeklyAndEndDate() {
        Plan q = new Plan(Frequency.QUARTERLY, 20, null, START, LocalDate.of(2025, 10, 1), new BigDecimal("3000"), null);
        assertThat(SipSchedule.dues(q, LocalDate.of(2026, 1, 1))).extracting(Due::date)
                .containsExactly(LocalDate.of(2025, 1, 20), LocalDate.of(2025, 4, 20), LocalDate.of(2025, 7, 20));
        Plan w = new Plan(Frequency.WEEKLY, null, DayOfWeek.MONDAY.getValue(), START, null, new BigDecimal("500"), null);
        assertThat(SipSchedule.dues(w, LocalDate.of(2025, 2, 3))).extracting(Due::date)
                .containsExactly(LocalDate.of(2025, 1, 20), LocalDate.of(2025, 1, 27), LocalDate.of(2025, 2, 3));
    }

    @Test
    void stepUpAppliesEachFullYear() {
        Plan p = monthly("5000", "10");
        assertThat(SipSchedule.amountOn(p, LocalDate.of(2026, 1, 5))).isEqualByComparingTo("5000");   // under a year
        assertThat(SipSchedule.amountOn(p, LocalDate.of(2026, 2, 5))).isEqualByComparingTo("5500");
        assertThat(SipSchedule.amountOn(p, LocalDate.of(2027, 2, 5))).isEqualByComparingTo("6050");
    }

    @Test
    void matchesPurchasesWithinWindowAndTolerance() {
        LocalDate today = LocalDate.of(2025, 6, 1);
        List<Due> dues = SipSchedule.dues(monthly("5000", null), today);       // Feb..May 5
        List<Purchase> buys = List.of(
                new Purchase(1, LocalDate.of(2025, 2, 6), new BigDecimal("5000.25")),   // includes stamp duty
                new Purchase(2, LocalDate.of(2025, 3, 3), new BigDecimal("4995")),
                new Purchase(3, LocalDate.of(2025, 4, 8), new BigDecimal("20000")),     // lump sum: not an instalment
                new Purchase(4, LocalDate.of(2025, 5, 20), new BigDecimal("5000")));    // too late for May 5
        List<Instalment> r = SipSchedule.match(dues, buys, List.of(), today);
        assertThat(r).extracting(Instalment::status).containsExactly(InstalmentStatus.PAID, InstalmentStatus.PAID,
                InstalmentStatus.MISSED, InstalmentStatus.MISSED);
        assertThat(r.get(0).transactionId()).isEqualTo(1L);
        assertThat(r.get(1).paidOn()).isEqualTo(LocalDate.of(2025, 3, 3));
    }

    @Test
    void graceUpcomingAndPausedInstalments() {
        List<Due> dues = SipSchedule.dues(monthly("5000", null), LocalDate.of(2025, 5, 31));
        List<Instalment> r = SipSchedule.match(dues, List.of(), List.of(new Pause(LocalDate.of(2025, 2, 1), LocalDate.of(2025, 4, 1))),
                LocalDate.of(2025, 5, 10));
        assertThat(r).extracting(Instalment::status).containsExactly(InstalmentStatus.SKIPPED, InstalmentStatus.SKIPPED,
                InstalmentStatus.MISSED, InstalmentStatus.DUE);
        assertThat(SipSchedule.upcoming(monthly("5000", null), LocalDate.of(2025, 5, 10), 2)).extracting(Due::date)
                .containsExactly(LocalDate.of(2025, 6, 5), LocalDate.of(2025, 7, 5));
    }

    @Test
    void aPurchaseIsUsedForOneInstalmentOnly() {
        Plan w = new Plan(Frequency.WEEKLY, null, 1, START, null, new BigDecimal("500"), null);
        List<Due> dues = SipSchedule.dues(w, LocalDate.of(2025, 1, 27));
        List<Instalment> r = SipSchedule.match(dues, List.of(new Purchase(9, LocalDate.of(2025, 1, 24), new BigDecimal("500"))), List.of(),
                LocalDate.of(2025, 3, 1));
        assertThat(r).extracting(Instalment::status).containsExactly(InstalmentStatus.PAID, InstalmentStatus.MISSED);
    }

    @Test
    void detectsMonthlyPattern() {
        List<Purchase> buys = List.of(
                new Purchase(1, LocalDate.of(2025, 1, 10), new BigDecimal("10000")),     // one-off
                new Purchase(2, LocalDate.of(2025, 3, 5), new BigDecimal("2000.10")),
                new Purchase(3, LocalDate.of(2025, 4, 7), new BigDecimal("2000.10")),
                new Purchase(4, LocalDate.of(2025, 5, 5), new BigDecimal("1999.90")),
                new Purchase(5, LocalDate.of(2025, 6, 5), new BigDecimal("2000.10")));
        Detected d = SipSchedule.detectMonthly(buys).orElseThrow();
        assertThat(d.purchases()).isEqualTo(4);
        assertThat(d.dayOfMonth()).isEqualTo(5);
        assertThat(d.amount()).isEqualByComparingTo("2000");
        assertThat(d.start()).isEqualTo(LocalDate.of(2025, 3, 5));
        assertThat(SipSchedule.detectMonthly(buys.subList(0, 3))).isEmpty();
    }
}
