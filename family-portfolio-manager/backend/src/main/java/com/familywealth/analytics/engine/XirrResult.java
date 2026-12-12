package com.familywealth.analytics.engine;

import java.math.BigDecimal;

/**
 * XIRR outcome. When {@code rate} is null the return could not be computed and {@code reason}
 * explains why (the UI must show "unavailable", never 0%).
 */
public record XirrResult(BigDecimal rate, String reason, int iterations) {
    public static XirrResult unavailable(String reason) { return new XirrResult(null, reason, 0); }
    public boolean available() { return rate != null; }
}
