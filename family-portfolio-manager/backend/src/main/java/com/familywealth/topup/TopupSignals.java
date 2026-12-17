package com.familywealth.topup;

import com.familywealth.marketdata.IntradayQuotes.Quote;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** The rule itself, free of any data source: is today's move at least as bad as the user's drop? */
public final class TopupSignals {
    private TopupSignals() {}

    public enum Status {
        /** A quote from today, fresh enough to act on. */
        OK,
        /** From today but older than usual for a delayed feed: shown, with a warning. */
        OLD,
        /** The latest quote is from an earlier day: the market has not opened yet today, or it is a holiday. */
        NOT_TODAY,
        /** No quote for this index or ETF. */
        MISSING,
        /** No quote source is set up. */
        NOT_CONFIGURED
    }

    /** A delayed feed is normally about 15 minutes behind; beyond this the quote is flagged as old. */
    static final Duration OLD_AFTER = Duration.ofMinutes(45);

    public record Result(Status status, boolean meetsRule, String note) {}

    public static Result evaluate(Quote q, BigDecimal dropPct, boolean configured, Instant now, ZoneId zone) {
        if (!configured) return new Result(Status.NOT_CONFIGURED, false, "No live prices are set up on this app.");
        if (q == null) return new Result(Status.MISSING, false, "No live price for this index right now.");
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalDate quoteDay = q.at().atZone(zone).toLocalDate();
        if (!quoteDay.equals(today)) {
            return new Result(Status.NOT_TODAY, false, "No trading today yet (latest price is from " + quoteDay + "): the market may not have opened, or it is a holiday.");
        }
        boolean meets = q.changePct().compareTo(dropPct.negate()) <= 0;
        if (Duration.between(q.at(), now).compareTo(OLD_AFTER) > 0) {
            long mins = Duration.between(q.at(), now).toMinutes();
            return new Result(Status.OLD, meets, "This price is " + mins + " minutes old; the market may have moved since.");
        }
        return new Result(Status.OK, meets, null);
    }
}
