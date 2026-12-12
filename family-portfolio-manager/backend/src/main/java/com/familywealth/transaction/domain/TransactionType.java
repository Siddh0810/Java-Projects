package com.familywealth.transaction.domain;

import static com.familywealth.transaction.domain.TransactionEffect.*;

/**
 * Supported ledger transaction types (spec section 30.2), grouped by the asset family they apply to.
 */
public enum TransactionType {
    // ---- Stocks / exchange-traded instruments ----
    BUY(Group.SECURITY, ACQUIRE),
    SELL(Group.SECURITY, DISPOSE),
    DIVIDEND(Group.SECURITY, INCOME),
    STOCK_SPLIT(Group.SECURITY, SPLIT),
    BONUS_SHARES(Group.SECURITY, BONUS),
    RIGHTS_ISSUE(Group.SECURITY, ACQUIRE),
    MERGER(Group.SECURITY, LINKED_MOVE),
    DEMERGER(Group.SECURITY, LINKED_MOVE),
    TRANSFER_IN(Group.ANY_INSTRUMENT, LINKED_MOVE),
    TRANSFER_OUT(Group.ANY_INSTRUMENT, LINKED_MOVE),
    CHARGES(Group.ANY_INSTRUMENT, EXPENSE),
    OTHER_ADJUSTMENT(Group.ANY_INSTRUMENT, ADJUSTMENT),

    // ---- Mutual funds ----
    LUMP_SUM_PURCHASE(Group.MUTUAL_FUND, ACQUIRE),
    SIP_PURCHASE(Group.MUTUAL_FUND, ACQUIRE),
    ADDITIONAL_PURCHASE(Group.MUTUAL_FUND, ACQUIRE),
    PARTIAL_REDEMPTION(Group.MUTUAL_FUND, DISPOSE),
    FULL_REDEMPTION(Group.MUTUAL_FUND, DISPOSE_ALL),
    IDCW_PAYOUT(Group.MUTUAL_FUND, INCOME),
    IDCW_REINVESTMENT(Group.MUTUAL_FUND, INCOME_REINVEST),
    SWITCH_IN(Group.MUTUAL_FUND, ACQUIRE),
    SWITCH_OUT(Group.MUTUAL_FUND, DISPOSE),
    STAMP_DUTY(Group.MUTUAL_FUND, EXPENSE),

    // ---- Common / account-level ----
    DEPOSIT(Group.CASH, CASH),
    WITHDRAWAL(Group.CASH, CASH),
    FEES(Group.CASH_OR_INSTRUMENT, EXPENSE),
    TAX(Group.CASH_OR_INSTRUMENT, EXPENSE),
    DIVIDEND_RECEIPT(Group.CASH_OR_INSTRUMENT, INCOME),
    CASH_ADJUSTMENT(Group.CASH, CASH);

    public enum Group {
        /** Exchange-traded / non-MF instruments only. */
        SECURITY,
        /** Mutual fund schemes only. */
        MUTUAL_FUND,
        /** Any instrument. */
        ANY_INSTRUMENT,
        /** No instrument: account-level cash movement. */
        CASH,
        /** Either account-level or on an instrument. */
        CASH_OR_INSTRUMENT
    }

    private final Group group;
    private final TransactionEffect effect;

    TransactionType(Group group, TransactionEffect effect) {
        this.group = group;
        this.effect = effect;
    }

    public Group group() { return group; }
    public TransactionEffect effect() { return effect; }

    public boolean requiresInstrument() {
        return group == Group.SECURITY || group == Group.MUTUAL_FUND || group == Group.ANY_INSTRUMENT;
    }

    public boolean forbidsInstrument() { return group == Group.CASH; }

    public boolean allowsAssetType(AssetType assetType) {
        return switch (group) {
            case SECURITY -> !assetType.isMutualFund();
            case MUTUAL_FUND -> assetType.isMutualFund();
            case ANY_INSTRUMENT, CASH_OR_INSTRUMENT -> true;
            case CASH -> false;
        };
    }

    public boolean requiresQuantity() {
        return effect == ACQUIRE || effect == DISPOSE || effect == INCOME_REINVEST || effect == ADJUSTMENT;
    }

    /** Same-day processing priority: corporate actions first, then inflows, then outflows, then income/expense. */
    public int sameDayPriority() {
        return switch (effect) {
            case SPLIT, BONUS -> 0;
            case ACQUIRE, INCOME_REINVEST -> 2;
            case ADJUSTMENT -> 3;
            case DISPOSE, DISPOSE_ALL -> 4;
            case LINKED_MOVE -> 1;
            case INCOME, EXPENSE, CASH -> 5;
        };
    }
}
