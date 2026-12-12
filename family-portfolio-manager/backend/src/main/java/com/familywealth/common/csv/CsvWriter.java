package com.familywealth.common.csv;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Small CSV builder: RFC 4180 quoting and a guard against spreadsheet formula injection. */
public final class CsvWriter {
    private final StringBuilder sb = new StringBuilder();

    public CsvWriter row(Object... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(cell(cells[i]));
        }
        sb.append("\r\n");
        return this;
    }

    public CsvWriter row(List<?> cells) { return row(cells.toArray()); }

    public static String cell(Object o) {
        if (o == null) return "";
        if (o instanceof BigDecimal b) return b.stripTrailingZeros().toPlainString();
        if (o instanceof Number || o instanceof Boolean) return o.toString();
        return escape(o.toString());
    }

    public static String escape(String v) {
        String out = v;
        if (!out.isEmpty() && "=+-@\t\r".indexOf(out.charAt(0)) >= 0) out = "'" + out;
        if (out.contains(",") || out.contains("\"") || out.contains("\n") || !out.equals(v)) {
            out = "\"" + out.replace("\"", "\"\"") + "\"";
        }
        return out;
    }

    /** UTF-8 with BOM so Excel opens rupee signs and names correctly. */
    public ResponseEntity<byte[]> download(String filename) {
        byte[] body = ("﻿" + sb).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body);
    }
}
