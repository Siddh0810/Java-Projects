package com.familywealth.importer.parse;

import java.util.*;

/**
 * Finds the header row in a {@link RawGrid} (broker exports often start with a few lines of
 * account details) and suggests a column mapping from the header names.
 */
public final class TableExtractor {
    private TableExtractor() {}

    /** One data row keyed by header name, with its physical line number in the file. */
    public record DataRow(int lineNumber, Map<String, String> values) {}

    /** {@code skippedTotalLines}: "Total" summary lines that were not treated as transactions (reported to the user). */
    public record Table(List<String> headers, int headerLine, List<DataRow> rows, List<Integer> skippedTotalLines) {}

    /**
     * The header is the first row (within the first 30) in which at least two cells match known
     * field names; if none does, the first row is used and the user maps the columns.
     */
    public static Table extract(RawGrid grid, List<ImportField> fields) {
        if (grid.rows().isEmpty()) throw new ImportParseException("EMPTY_FILE", "The file contains no rows");
        int headerIdx = 0;
        int bestMatches = 0;
        for (int i = 0; i < Math.min(30, grid.rows().size()); i++) {
            int matches = 0;
            for (String cell : grid.rows().get(i)) {
                if (fields.stream().anyMatch(f -> f.matches(cell))) matches++;
            }
            if (matches > bestMatches && matches >= 2) {
                bestMatches = matches;
                headerIdx = i;
                if (matches >= 4) break;
            }
        }
        List<String> headers = uniqueHeaders(grid.rows().get(headerIdx));
        List<DataRow> rows = new ArrayList<>();
        List<Integer> skipped = new ArrayList<>();
        for (int i = headerIdx + 1; i < grid.rows().size(); i++) {
            List<String> cells = grid.rows().get(i);
            Map<String, String> values = new LinkedHashMap<>();
            for (int c = 0; c < headers.size(); c++) values.put(headers.get(c), c < cells.size() ? cells.get(c) : "");
            for (int c = headers.size(); c < cells.size(); c++) {
                if (!cells.get(c).isBlank()) values.put("column_" + (c + 1), cells.get(c));
            }
            if (values.values().stream().allMatch(String::isBlank)) continue;
            if (isTrailer(cells)) { skipped.add(grid.lineNumbers().get(i)); continue; }
            rows.add(new DataRow(grid.lineNumbers().get(i), values));
        }
        return new Table(headers, grid.lineNumbers().get(headerIdx), rows, skipped);
    }

    /** Suggests field → header. Exact template names win over aliases; each header is used once. */
    public static Map<ImportField, String> suggestMapping(List<String> headers, List<ImportField> fields) {
        Map<ImportField, String> mapping = new EnumMap<>(ImportField.class);
        Set<String> used = new HashSet<>();
        for (ImportField f : fields) {
            for (String h : headers) {
                if (!used.contains(h) && ImportField.normalize(h).equals(ImportField.normalize(f.templateHeader()))) {
                    mapping.put(f, h);
                    used.add(h);
                    break;
                }
            }
        }
        for (ImportField f : fields) {
            if (mapping.containsKey(f)) continue;
            for (String h : headers) {
                if (!used.contains(h) && f.matches(h)) {
                    mapping.put(f, h);
                    used.add(h);
                    break;
                }
            }
        }
        return mapping;
    }

    private static List<String> uniqueHeaders(List<String> raw) {
        List<String> out = new ArrayList<>();
        Map<String, Integer> seen = new HashMap<>();
        for (int i = 0; i < raw.size(); i++) {
            String h = raw.get(i).isBlank() ? "column_" + (i + 1) : raw.get(i).strip();
            int n = seen.merge(h.toLowerCase(Locale.ROOT), 1, Integer::sum);
            out.add(n == 1 ? h : h + " (" + n + ")");
        }
        return out;
    }

    /** "Total" lines at the end of exports are not transactions. */
    private static boolean isTrailer(List<String> cells) {
        long nonBlank = cells.stream().filter(s -> !s.isBlank()).count();
        String first = cells.stream().filter(s -> !s.isBlank()).findFirst().orElse("").toLowerCase(Locale.ROOT);
        return nonBlank <= 4 && (first.equals("total") || first.equals("grand total") || first.startsWith("total "));
    }
}
