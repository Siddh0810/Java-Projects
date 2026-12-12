package com.familywealth.marketdata;

/**
 * Freshness/quality of a valuation input. MANUAL marks values entered by a user (e.g. for assets
 * without a market feed) so they are never mistaken for provider data.
 */
public enum DataQuality { LIVE, DELAYED, END_OF_DAY, LAST_KNOWN, STALE, MISSING, INVALID, MANUAL }
