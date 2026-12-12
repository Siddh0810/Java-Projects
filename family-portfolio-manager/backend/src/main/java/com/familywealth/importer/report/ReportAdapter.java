package com.familywealth.importer.report;

import com.familywealth.importer.parse.ImportField;
import com.familywealth.importer.parse.ImportPreset;
import com.familywealth.importer.parse.TableExtractor;

import java.util.*;

/**
 * Turns a broker's report workbook into rows in the import template's shape (keyed by
 * {@link ImportField#templateHeader()}), so every report goes through the same validation, duplicate
 * detection and posting as any other import. Adapters only restructure the broker's data; they never
 * invent values. Each output row keeps a "source" note pointing at the sheet and line(s) it came from.
 */
public interface ReportAdapter {

    ImportPreset preset();

    Result read(byte[] workbook, int maxRows);

    record Result(TableExtractor.Table table, List<String> notices) {}

    String SOURCE = "source";

    static List<String> headers() {
        List<String> h = new ArrayList<>(ImportField.TRANSACTION_TEMPLATE.stream().map(ImportField::templateHeader).toList());
        h.add(SOURCE);
        return h;
    }

    /** Builds a template row; null values become blank cells. */
    static Map<String, String> row(Object... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String h : headers()) m.put(h, "");
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            m.put(((ImportField) kv[i]).templateHeader(), v == null ? "" : v.toString());
        }
        return m;
    }

    static Map<ImportField, String> identityMapping() {
        Map<ImportField, String> m = new EnumMap<>(ImportField.class);
        ImportField.TRANSACTION_TEMPLATE.forEach(f -> m.put(f, f.templateHeader()));
        return m;
    }
}
