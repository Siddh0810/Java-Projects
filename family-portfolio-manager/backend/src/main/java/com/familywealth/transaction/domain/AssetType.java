package com.familywealth.transaction.domain;

public enum AssetType {
    STOCK, ETF, MUTUAL_FUND, BOND, GOLD, SOVEREIGN_GOLD_BOND, FIXED_DEPOSIT, RECURRING_DEPOSIT,
    PPF, EPF, NPS, REAL_ESTATE, CASH, INSURANCE, CRYPTO, OTHER;

    public boolean isMutualFund() { return this == MUTUAL_FUND; }
}
