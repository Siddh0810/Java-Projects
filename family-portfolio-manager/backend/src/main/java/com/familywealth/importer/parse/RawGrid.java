package com.familywealth.importer.parse;

import java.util.List;

/**
 * A file's cells exactly as read, before any interpretation. {@code lineNumbers} holds the
 * 1-based physical row (spreadsheet row / CSV record) of each row so errors can point the user at
 * the right place in their own file.
 */
public record RawGrid(List<List<String>> rows, List<Integer> lineNumbers) {
    public RawGrid {
        if (rows.size() != lineNumbers.size()) throw new IllegalArgumentException("rows/lineNumbers size mismatch");
    }
}
