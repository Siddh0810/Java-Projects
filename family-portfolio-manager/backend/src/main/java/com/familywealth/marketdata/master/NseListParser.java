package com.familywealth.marketdata.master;

import com.familywealth.importer.parse.CsvGridReader;
import com.familywealth.importer.parse.RawGrid;
import com.familywealth.transaction.domain.AssetType;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Parses NSE's public listing files (main board EQUITY_L.csv, SME_EQUITY_L.csv, eq_etfseclist.csv).
 * Columns are found by name because the three files spell them differently.
 */
public final class NseListParser {
    private NseListParser() {}

    public record Listing(String isin, String symbol, String name, AssetType assetType, String series) {}

    public static List<Listing> parse(String csv, AssetType type) {
        RawGrid g = CsvGridReader.read(csv.getBytes(StandardCharsets.UTF_8), 50_000);
        if (g.rows().isEmpty()) return List.of();
        List<String> h = g.rows().getFirst().stream().map(s -> s.strip().toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "")).toList();
        int sym = h.indexOf("SYMBOL");
        int isin = firstOf(h, "ISINNUMBER", "ISIN");
        int name = firstOf(h, "NAMEOFCOMPANY", "SECURITYNAME");
        int under = h.indexOf("UNDERLYINGASSET");
        int series = h.indexOf("SERIES");
        if (sym < 0 || isin < 0) throw new IllegalArgumentException("Unexpected NSE list format: " + g.rows().getFirst());
        List<Listing> out = new ArrayList<>();
        for (List<String> r : g.rows().subList(1, g.rows().size())) {
            String i = cell(r, isin).toUpperCase(Locale.ROOT);
            String s = cell(r, sym);
            if (!i.matches("IN[A-Z0-9]{9}[0-9]") || s.isEmpty()) continue;
            String n = type == AssetType.ETF && under >= 0 && !cell(r, under).isEmpty() ? cell(r, under) + " ETF (" + s + ")" : cell(r, name);
            out.add(new Listing(i, s, n.isEmpty() ? s : n, type, series < 0 ? null : cell(r, series)));
        }
        return out;
    }

    private static int firstOf(List<String> h, String... names) {
        for (String n : names) if (h.contains(n)) return h.indexOf(n);
        return -1;
    }

    private static String cell(List<String> r, int i) {
        return i >= 0 && i < r.size() ? r.get(i).strip() : "";
    }
}
