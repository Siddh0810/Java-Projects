package com.familywealth.importer.parse;

import java.util.List;
import java.util.Locale;

/**
 * Target fields an imported column can be mapped to. {@code templateHeader} is the column name in
 * the downloadable template; aliases cover common broker / spreadsheet spellings and are compared
 * after {@link #normalize(String)}.
 */
public enum ImportField {
    MEMBER("member", "familymember", "member name", "investor", "holder", "holdername", "owner"),
    ACCOUNT("account", "accountname", "demat", "folio", "folionumber", "folio no", "clientid", "client id", "broker account"),
    TYPE("type", "transactiontype", "txntype", "tradetype", "trade_type", "buysell", "buy/sell", "action", "side", "transaction"),
    TRADE_DATE("trade_date", "tradedate", "date", "transactiondate", "txndate", "orderdate", "navdate", "allotmentdate", "order_execution_time"),
    SETTLEMENT_DATE("settlement_date", "settlementdate", "settledate", "valuedate"),
    SYMBOL("symbol", "tradingsymbol", "ticker", "scrip", "scripcode", "stock", "instrument", "stocksymbol"),
    EXCHANGE("exchange", "exch", "market"),
    ISIN("isin", "isincode"),
    SCHEME_CODE("scheme_code", "schemecode", "amficode", "amfi", "amfischemecode"),
    INSTRUMENT_NAME("instrument_name", "instrumentname", "name", "schemename", "scheme", "securityname", "companyname", "fund", "fundname", "security"),
    QUANTITY("quantity", "qty", "units", "shares", "noofshares", "quantityavailable", "qty."),
    PRICE("price", "rate", "nav", "tradeprice", "price/nav", "unitprice", "avgprice", "averageprice", "purchaseprice"),
    GROSS_AMOUNT("gross_amount", "grossamount", "amount", "value", "tradevalue", "investedamount", "consideration"),
    CHARGES("charges", "brokerage", "fees", "commission", "totalcharges"),
    TAXES("taxes", "tax", "stt", "tds", "gst", "stampduty", "taxwithheld"),
    CURRENCY("currency", "ccy"),
    FX_RATE("fx_rate", "fxrate", "exchangerate", "conversionrate"),
    RATIO_FROM("ratio_from", "ratiofrom", "oldshares"),
    RATIO_TO("ratio_to", "ratioto", "newshares"),
    EXTERNAL_REFERENCE("external_reference", "externalreference", "reference", "tradeid", "trade_id", "transactionid", "txnid", "contractnote", "refno"),
    NOTES("notes", "remarks", "comment", "comments", "description"),
    SEGMENT("segment", "series_segment", "instrumenttype"),

    // ---- Holdings statements (reconciliation) ----
    AVERAGE_COST("average_cost", "averagecost", "avgcost", "avg.cost", "avg. cost", "averagebuyprice", "costprice", "averageprice", "avgprice", "buyavg"),
    MARKET_VALUE("market_value", "marketvalue", "currentvalue", "cur.val", "cur. val", "valuation", "presentvalue", "holdingvalue");

    private final String templateHeader;
    private final List<String> aliases;

    ImportField(String templateHeader, String... aliases) {
        this.templateHeader = templateHeader;
        this.aliases = java.util.Arrays.stream(aliases).map(ImportField::normalize).distinct().toList();
    }

    public String templateHeader() { return templateHeader; }

    public boolean matches(String header) {
        String h = normalize(header);
        return h.equals(normalize(templateHeader)) || aliases.contains(h);
    }

    /** Lower-case, letters and digits only: "Avg. Cost (₹)" → "avgcost". */
    public static String normalize(String header) {
        if (header == null) return "";
        String h = header.toLowerCase(Locale.ROOT);
        int paren = h.indexOf('(');
        if (paren > 0) h = h.substring(0, paren);
        return h.replaceAll("[^a-z0-9]", "");
    }

    public static final List<ImportField> TRANSACTION_TEMPLATE = List.of(
            MEMBER, ACCOUNT, TYPE, TRADE_DATE, SETTLEMENT_DATE, SYMBOL, EXCHANGE, ISIN, SCHEME_CODE, INSTRUMENT_NAME,
            QUANTITY, PRICE, GROSS_AMOUNT, CHARGES, TAXES, CURRENCY, FX_RATE, RATIO_FROM, RATIO_TO, EXTERNAL_REFERENCE, NOTES);

    public static final List<ImportField> HOLDINGS_TEMPLATE = List.of(
            MEMBER, ACCOUNT, SYMBOL, EXCHANGE, ISIN, SCHEME_CODE, INSTRUMENT_NAME, QUANTITY, AVERAGE_COST, MARKET_VALUE);
}
