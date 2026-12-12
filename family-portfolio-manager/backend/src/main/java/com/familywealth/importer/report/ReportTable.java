package com.familywealth.importer.report;

import com.familywealth.importer.parse.ImportParseException;
import com.familywealth.importer.parse.RawGrid;

import java.util.*;

/**
 * A table located inside a broker report sheet by its column headings. Broker reports put several
 * tables on one sheet (summary, realised, unrealised...) separated by blank lines and titles, so a
 * table runs from its heading row to the first blank line. "Total" rows are skipped.
 */
public record ReportTable(String sheet, List<String> headers, List<Row> rows) {

    public record Row(int line, Map<String, String> values) {
        public String get(String header) {
            String v = values.get(header.toLowerCase(Locale.ROOT));
            return v == null || v.isBlank() ? null : v.strip();
        }
    }

    /** All tables on the sheet whose heading row contains every one of {@code required} (case-insensitive). */
    public static List<ReportTable> find(String sheet, RawGrid grid, String... required) {
        Set<String> need = new HashSet<>();
        for (String r : required) need.add(r.toLowerCase(Locale.ROOT));
        List<ReportTable> out = new ArrayList<>();
        List<List<String>> rows = grid.rows();
        for (int i = 0; i < rows.size(); i++) {
            List<String> norm = rows.get(i).stream().map(s -> s.strip().toLowerCase(Locale.ROOT)).toList();
            if (!norm.containsAll(need)) continue;
            List<Row> data = new ArrayList<>();
            int prevLine = grid.lineNumbers().get(i);
            for (int j = i + 1; j < rows.size(); j++) {
                int line = grid.lineNumbers().get(j);
                if (line > prevLine + 1) break;                  // blank line ends the table
                prevLine = line;
                List<String> cells = rows.get(j);
                String first = cells.stream().filter(s -> !s.isBlank()).findFirst().orElse("");
                if (first.equalsIgnoreCase("total")) continue;
                Map<String, String> values = new LinkedHashMap<>();
                for (int c = 0; c < norm.size() && c < cells.size(); c++) {
                    if (!norm.get(c).isEmpty()) values.put(norm.get(c), cells.get(c));
                }
                data.add(new Row(line, values));
            }
            out.add(new ReportTable(sheet, rows.get(i).stream().map(String::strip).toList(), data));
            i += data.size();
        }
        return out;
    }

    public static ReportTable require(String sheet, RawGrid grid, String what, String... required) {
        return find(sheet, grid, required).stream().findFirst().orElseThrow(() -> new ImportParseException("NOT_THIS_REPORT",
                "Sheet '" + sheet + "' has no " + what + " table (columns " + String.join(", ", required) + "). Is this the right report type?"));
    }
}
