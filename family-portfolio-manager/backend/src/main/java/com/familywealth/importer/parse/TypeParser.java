package com.familywealth.importer.parse;

import com.familywealth.transaction.domain.AssetType;
import com.familywealth.transaction.domain.TransactionType;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Maps the many ways statements describe a transaction ("B", "Purchase", "SIP", "Redemption"...)
 * to ledger types, then adapts generic buy/sell/dividend to mutual-fund types for MF schemes.
 * Unknown descriptions are not guessed: the user maps them once and the mapping is remembered.
 */
public final class TypeParser {
    private TypeParser() {}

    private static final Map<String, TransactionType> ALIASES = new HashMap<>();

    static {
        for (TransactionType t : TransactionType.values()) ALIASES.put(key(t.name()), t);
        put(TransactionType.BUY, "b", "buy", "bought", "purchase", "p", "buy order", "delivery buy");
        put(TransactionType.SELL, "s", "sell", "sold", "sale", "sell order", "delivery sell");
        put(TransactionType.DIVIDEND, "dividend", "div", "dividend credit", "cash dividend");
        put(TransactionType.BONUS_SHARES, "bonus", "bonus issue", "bonus shares");
        put(TransactionType.STOCK_SPLIT, "split", "stock split", "sub division", "subdivision");
        put(TransactionType.RIGHTS_ISSUE, "rights", "rights issue", "rights allotment");
        put(TransactionType.SIP_PURCHASE, "sip", "sip purchase", "systematic investment", "systematic investment purchase");
        put(TransactionType.LUMP_SUM_PURCHASE, "lumpsum", "lump sum", "lump sum purchase", "new purchase", "fresh purchase");
        put(TransactionType.ADDITIONAL_PURCHASE, "additional purchase");
        put(TransactionType.PARTIAL_REDEMPTION, "redemption", "redeem", "partial redemption", "swp", "systematic withdrawal");
        put(TransactionType.FULL_REDEMPTION, "full redemption");
        put(TransactionType.SWITCH_IN, "switch in", "switch-in", "stp in");
        put(TransactionType.SWITCH_OUT, "switch out", "switch-out", "stp out");
        put(TransactionType.IDCW_PAYOUT, "idcw", "idcw payout", "dividend payout");
        put(TransactionType.IDCW_REINVESTMENT, "idcw reinvestment", "dividend reinvestment", "div reinvest", "reinvestment");
        put(TransactionType.STAMP_DUTY, "stamp duty");
        put(TransactionType.DEPOSIT, "deposit", "funds added", "pay in", "payin");
        put(TransactionType.WITHDRAWAL, "withdrawal", "funds withdrawn", "pay out", "payout");
        put(TransactionType.FEES, "fee", "fees", "amc", "account maintenance");
        put(TransactionType.TAX, "tax", "tds");
    }

    private static void put(TransactionType t, String... aliases) {
        for (String a : aliases) ALIASES.put(key(a), t);
    }

    public static String key(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Null when the description is not recognised. */
    public static TransactionType parse(String raw) {
        if (ValueParsers.isBlank(raw)) return null;
        return ALIASES.get(key(raw));
    }

    /** Mutual fund schemes use MF types; a generic BUY on a scheme is a lump-sum purchase, etc. */
    public static TransactionType adaptToAsset(TransactionType t, AssetType assetType) {
        if (t == null || assetType == null || !assetType.isMutualFund()) return t;
        return switch (t) {
            case BUY, RIGHTS_ISSUE -> TransactionType.LUMP_SUM_PURCHASE;
            case SELL -> TransactionType.PARTIAL_REDEMPTION;
            case DIVIDEND, DIVIDEND_RECEIPT -> TransactionType.IDCW_PAYOUT;
            default -> t;
        };
    }

    /** Types that must be recorded with both legs linked, through their dedicated screens. */
    public static boolean isLinked(TransactionType t) {
        return t == TransactionType.TRANSFER_IN || t == TransactionType.TRANSFER_OUT
                || t == TransactionType.MERGER || t == TransactionType.DEMERGER;
    }
}
