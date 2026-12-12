package com.familywealth.marketdata.provider;

import java.util.List;

/**
 * Whether a provider can be used, and if not, exactly which settings are missing. Shown on the
 * Market Data page so a missing key is never mistaken for "no price available".
 */
public record ProviderStatus(String code, String name, String coverage, boolean enabled, boolean configured,
                             List<String> missingSettings, String note) {
    public boolean usable() { return enabled && configured; }
}
