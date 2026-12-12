package com.familywealth.marketdata;

import java.util.Set;

/** Published after new prices are stored (provider refresh, back-fill or manual entry), so alerts and notifications can be checked. */
public record PricesUpdatedEvent(String source, Set<Long> instrumentIds) {}
