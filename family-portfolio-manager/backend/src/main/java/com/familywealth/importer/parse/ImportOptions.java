package com.familywealth.importer.parse;

/**
 * Per-import settings chosen by the user.
 *
 * @param dateFormat      explicit pattern such as {@code dd/MM/yyyy}; null = auto (ISO / day-first)
 * @param defaultExchange exchange assumed when the file has symbols but no exchange column (e.g. NSE)
 * @param sheetName       Excel sheet to read; null = first visible sheet
 */
public record ImportOptions(String dateFormat, String defaultExchange, String sheetName) {
    public static ImportOptions defaults() { return new ImportOptions(null, null, null); }
}
