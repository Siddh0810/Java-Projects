package com.familywealth.analytics.engine;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A dated cash flow from the investor's perspective: negative = money paid into the investment,
 * positive = money received (sale proceeds, income, terminal market value).
 */
public record CashFlow(LocalDate date, BigDecimal amount) {
    public static CashFlow of(String date, String amount) {
        return new CashFlow(LocalDate.parse(date), new BigDecimal(amount));
    }
}
