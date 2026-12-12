package com.familywealth.importer.parse;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * RFC 4180 CSV reader: quoted fields, doubled quotes, embedded delimiters and newlines.
 * Detects a UTF-8 BOM, falls back to Windows-1252 for legacy exports, and picks the delimiter
 * (comma, semicolon, tab or pipe) that splits the first lines most consistently.
 */
public final class CsvGridReader {
    private static final char[] CANDIDATES = {',', ';', '\t', '|'};

    private CsvGridReader() {}

    public static RawGrid read(byte[] bytes, int maxRows) {
        String text = decode(bytes);
        if (text.indexOf('\0') >= 0) throw new ImportParseException("NOT_A_TEXT_FILE", "The file is not a text CSV file");
        char delimiter = detectDelimiter(text);
        List<List<String>> rows = new ArrayList<>();
        List<Integer> lines = new ArrayList<>();

        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean fieldStarted = false;
        int record = 1;
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') { field.append('"'); i += 2; continue; }
                    quoted = false;
                } else {
                    field.append(c);
                }
                i++;
                continue;
            }
            if (c == '"' && !fieldStarted) { quoted = true; fieldStarted = true; i++; continue; }
            if (c == delimiter) {
                row.add(field.toString()); field.setLength(0); fieldStarted = false; i++; continue;
            }
            if (c == '\r' || c == '\n') {
                row.add(field.toString()); field.setLength(0); fieldStarted = false;
                addRow(rows, lines, row, record, maxRows);
                row = new ArrayList<>();
                record++;
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                i++;
                continue;
            }
            field.append(c);
            fieldStarted = true;
            i++;
        }
        if (quoted) throw new ImportParseException("UNTERMINATED_QUOTE", "A quoted field starting near record " + record + " is never closed");
        if (fieldStarted || field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            addRow(rows, lines, row, record, maxRows);
        }
        return new RawGrid(rows, lines);
    }

    private static void addRow(List<List<String>> rows, List<Integer> lines, List<String> row, int record, int maxRows) {
        if (row.stream().allMatch(s -> s.isBlank())) return;
        if (rows.size() >= maxRows + 50) {
            throw new ImportParseException("TOO_MANY_ROWS", "The file has more than " + maxRows + " rows. Split it into smaller files.");
        }
        rows.add(row.stream().map(String::strip).toList());
        lines.add(record);
    }

    static String decode(byte[] bytes) {
        int offset = 0;
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) offset = 3;
        if (bytes.length >= 2 && ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE || (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF)) {
            return new String(bytes, StandardCharsets.UTF_16);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, offset, bytes.length - offset, Charset.forName("windows-1252"));
        }
    }

    /** Chooses the candidate whose per-line count is highest and most consistent over the first lines. */
    static char detectDelimiter(String text) {
        String[] sample = text.lines().filter(l -> !l.isBlank()).limit(20).toArray(String[]::new);
        char best = ',';
        double bestScore = -1;
        for (char d : CANDIDATES) {
            int min = Integer.MAX_VALUE;
            int total = 0;
            for (String line : sample) {
                int count = countOutsideQuotes(line, d);
                total += count;
                if (count > 0) min = Math.min(min, count);
            }
            if (total == 0) continue;
            double score = total + (min == Integer.MAX_VALUE ? 0 : min * sample.length);
            if (score > bestScore) { bestScore = score; best = d; }
        }
        return best;
    }

    private static int countOutsideQuotes(String line, char d) {
        int count = 0;
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') q = !q;
            else if (c == d && !q) count++;
        }
        return count;
    }
}
