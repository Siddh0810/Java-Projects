package com.familywealth.notification;

import java.math.BigDecimal;

/**
 * Kinds of notification (spec section 18). Each has defaults that apply until the user changes them,
 * and some have a threshold the user can tune.
 */
public enum NotificationType {
    PRICE_ALERT("Watchlist alerts", "A target price or daily-move alert you set on a watchlist has fired.", true, false, null, null, false),
    STOCK_MOVEMENT("Big move in a holding", "A stock or fund you hold moved by at least this much in a day.", true, false, new BigDecimal("5"), "%", false),
    PORTFOLIO_MOVEMENT("Big move in the portfolio", "Your portfolio's value changed by at least this much in a day.", true, false, new BigDecimal("2"), "%", false),
    DAILY_SUMMARY("Daily portfolio summary", "Value and the day's change, each weekday evening.", true, false, null, null, false),
    NAV_UPDATE("Mutual fund NAVs updated", "New NAVs arrived for funds you hold (once a day).", false, false, null, null, false),
    UPCOMING_SIP("Upcoming SIP instalment", "A SIP instalment is due within this many days.", true, false, new BigDecimal("3"), "days", false),
    MISSING_MARKET_DATA("Holdings without a current price", "Some holdings have no price or only an old one, so totals leave them out.", true, false, null, null, false),
    PROVIDER_FAILURE("Market data refresh problems", "A price refresh failed or partly failed (platform administrators).", true, false, null, null, true),
    IMPORT_COMPLETED("Import finished", "An import you confirmed has been posted to the ledger.", true, false, null, null, false),
    TOPUP_SIGNAL("Lumpsum top-up signals", "An index fund you follow fell more than your Lumpsum Check rule by midday.", true, false, null, null, false),
    ALLOCATION_DRIFT("Asset mix off target", "Family administrators: a type of asset is outside the band of the family's target mix (at most once a month each).", true, false, null, null, false),
    TAX_HARVEST("Tax-free allowance unused", "In February and March: someone still has at least this much of the yearly tax-free long-term gain unused.",
            true, false, new BigDecimal("25000"), "₹", false),
    GOAL_BEHIND("Goal falling behind", "A family goal is not on track for its date (at most once a month each).", true, false, null, null, false),
    MONTHLY_SUMMARY("Monthly family summary", "On the 1st: net worth and its change, SIPs paid and missed, deposits maturing soon, goals and the asset mix.",
            true, true, null, null, false);

    public final String label;
    public final String description;
    public final boolean defaultInApp;
    public final boolean defaultEmail;
    public final BigDecimal defaultThreshold;
    public final String thresholdUnit;
    public final boolean adminOnly;

    NotificationType(String label, String description, boolean defaultInApp, boolean defaultEmail, BigDecimal defaultThreshold,
                     String thresholdUnit, boolean adminOnly) {
        this.label = label;
        this.description = description;
        this.defaultInApp = defaultInApp;
        this.defaultEmail = defaultEmail;
        this.defaultThreshold = defaultThreshold;
        this.thresholdUnit = thresholdUnit;
        this.adminOnly = adminOnly;
    }
}
