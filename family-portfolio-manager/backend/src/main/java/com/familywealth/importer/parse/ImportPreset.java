package com.familywealth.importer.parse;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** How the columns of an uploaded file are interpreted. */
public enum ImportPreset {
    /** The downloadable Family Wealth template (CSV or Excel). */
    TEMPLATE(Kind.TRANSACTIONS, "CSV_TEMPLATE", EnumSet.of(ImportField.TYPE, ImportField.TRADE_DATE, ImportField.QUANTITY)),
    /**
     * Zerodha Console trade book export (symbol, isin, trade_date, exchange, segment, series,
     * trade_type, auction, quantity, price, trade_id, order_id, order_execution_time).
     */
    ZERODHA_TRADEBOOK(Kind.TRANSACTIONS, "BROKER_TRADEBOOK",
            EnumSet.of(ImportField.SYMBOL, ImportField.TRADE_DATE, ImportField.TYPE, ImportField.QUANTITY, ImportField.PRICE)),
    /** Any spreadsheet; the user confirms which column holds which field. */
    CUSTOM(Kind.TRANSACTIONS, "CSV_TEMPLATE", EnumSet.of(ImportField.TYPE, ImportField.TRADE_DATE)),
    /** Nuvama (Edelweiss) "Equity Overview &amp; Historical" P&amp;L workbook: trades, charges and dividends. */
    NUVAMA_PNL(Kind.TRANSACTIONS, "BROKER_PNL_REPORT", EnumSet.noneOf(ImportField.class)),
    /** Groww stocks P&amp;L workbook: trades rebuilt from matched lots. */
    GROWW_PNL(Kind.TRANSACTIONS, "BROKER_PNL_REPORT", EnumSet.noneOf(ImportField.class)),
    /** CAMS / KFintech Consolidated Account Statement (PDF, usually protected with the PAN): every mutual fund folio. */
    CAS_PDF(Kind.TRANSACTIONS, "CAS_CAMS_KFINTECH", EnumSet.noneOf(ImportField.class)),
    /** Holdings statement (template or broker export) for reconciliation only. */
    HOLDINGS_STATEMENT(Kind.HOLDINGS, "HOLDINGS_STATEMENT", EnumSet.of(ImportField.QUANTITY));

    public enum Kind { TRANSACTIONS, HOLDINGS }

    private final Kind kind;
    private final String sourceCode;
    private final Set<ImportField> required;

    ImportPreset(Kind kind, String sourceCode, Set<ImportField> required) {
        this.kind = kind;
        this.sourceCode = sourceCode;
        this.required = required;
    }

    public Kind kind() { return kind; }

    /** Broker report workbooks read by a dedicated adapter instead of column mapping. */
    public boolean isReport() { return this == NUVAMA_PNL || this == GROWW_PNL || this == CAS_PDF; }
    public Set<ImportField> requiredColumns() { return required; }

    /** Import source recorded on the job; Excel uploads of the template use EXCEL_TEMPLATE. */
    public String sourceCode(FileFormat format) {
        if ("CSV_TEMPLATE".equals(sourceCode) && format != FileFormat.CSV) return "EXCEL_TEMPLATE";
        return sourceCode;
    }

    public List<ImportField> fields() {
        return kind == Kind.HOLDINGS ? ImportField.HOLDINGS_TEMPLATE
                : this == ZERODHA_TRADEBOOK ? withSegment(ImportField.TRANSACTION_TEMPLATE) : ImportField.TRANSACTION_TEMPLATE;
    }

    private static List<ImportField> withSegment(List<ImportField> base) {
        var l = new java.util.ArrayList<>(base);
        l.add(ImportField.SEGMENT);
        return List.copyOf(l);
    }

    public enum FileFormat { CSV, XLSX, XLS, PDF }
}
