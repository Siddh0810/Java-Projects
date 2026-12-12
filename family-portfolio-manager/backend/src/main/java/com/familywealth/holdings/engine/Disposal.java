package com.familywealth.holdings.engine;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Portion of a lot consumed by a sale/redemption, with realized P&L in local and base currency. */
public record Disposal(
        int lotSequence,
        long disposalTransactionId,
        LocalDate acquiredOn,
        LocalDate disposedOn,
        BigDecimal quantity,
        BigDecimal cost,
        BigDecimal proceeds,
        BigDecimal costBase,
        BigDecimal proceedsBase) {

    public BigDecimal realizedPnl() { return proceeds.subtract(cost); }
    public BigDecimal realizedPnlBase() { return proceedsBase.subtract(costBase); }
    public long holdingPeriodDays() { return java.time.temporal.ChronoUnit.DAYS.between(acquiredOn, disposedOn); }
}
