package com.familywealth.insights.lookthrough;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Look-through: your direct shares plus the shares inside your funds (each fund's value spread by its disclosed
 * weights), added up per company. And overlap: how much of two funds' portfolios is the same.
 */
public final class LookThroughMath {
    private LookThroughMath() {}

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** A priced position: a share held directly, or a fund (looked through if it has a disclosure). */
    public record Position(Long instrumentId, String name, String isin, String sector, boolean fund, BigDecimal value) {}

    public record Source(String via, BigDecimal value) {}

    public record Exposure(String key, String name, String isin, String sector, BigDecimal value, BigDecimal pctOfLookedThrough,
                           List<Source> sources) {}

    public record SectorShare(String sector, BigDecimal value, BigDecimal pct) {}

    public record NotLookedThrough(Long instrumentId, String name, BigDecimal value, String reason) {}

    public record Result(BigDecimal lookedThroughValue, BigDecimal totalValue, List<Exposure> exposures, List<SectorShare> sectors,
                         List<NotLookedThrough> notLookedThrough) {}

    /** Money-market and cash lines in fund portfolios, which carry no industry. */
    static final java.util.regex.Pattern CASH = java.util.regex.Pattern.compile(
            "(?i)\\b(treps|cblo|reverse repo|repo|net receivables?|net current assets|cash( and| &)? (cash )?equivalents?|cash|margin money)\\b");
    static final String CASH_SECTOR = "Cash and equivalents";

    public static String key(String isin, String name) {
        return isin != null && !isin.isBlank() ? isin.toUpperCase(Locale.ROOT) : "NAME:" + DisclosureParser.normalizeName(name);
    }

    public static Result exposure(List<Position> positions, Map<Long, List<DisclosureParser.Line>> disclosures, Map<Long, String> fundNames) {
        Map<String, BigDecimal> value = new HashMap<>();
        Map<String, String[]> meta = new HashMap<>();            // name, isin, sector
        Map<String, Map<String, BigDecimal>> via = new HashMap<>();
        List<NotLookedThrough> skipped = new ArrayList<>();
        BigDecimal looked = BigDecimal.ZERO, total = BigDecimal.ZERO;
        for (Position p : positions) {
            total = total.add(p.value());
            if (!p.fund()) {
                add(value, meta, via, key(p.isin(), p.name()), p.name(), p.isin(), p.sector(), "Held directly", p.value());
                looked = looked.add(p.value());
                continue;
            }
            List<DisclosureParser.Line> lines = disclosures.get(p.instrumentId());
            if (lines == null || lines.isEmpty()) {
                skipped.add(new NotLookedThrough(p.instrumentId(), p.name(), p.value(), "No portfolio disclosure uploaded for this fund"));
                continue;
            }
            String fundName = fundNames.getOrDefault(p.instrumentId(), p.name());
            for (DisclosureParser.Line l : lines) {
                BigDecimal v = p.value().multiply(l.weightPct()).divide(HUNDRED, 4, RoundingMode.HALF_EVEN);
                add(value, meta, via, key(l.isin(), l.name()), l.name(), l.isin(), l.sector(), fundName, v);
                looked = looked.add(v);
            }
        }
        final BigDecimal base = looked;
        List<Exposure> exposures = value.entrySet().stream().map(e -> {
            String[] m = meta.get(e.getKey());
            List<Source> sources = via.get(e.getKey()).entrySet().stream().map(s -> new Source(s.getKey(), s.getValue().setScale(2, RoundingMode.HALF_EVEN)))
                    .sorted(Comparator.comparing(Source::value).reversed()).toList();
            String sector = m[2] != null && !m[2].isBlank() ? m[2].strip() : CASH.matcher(m[0]).find() ? CASH_SECTOR : null;
            return new Exposure(e.getKey(), m[0], m[1], sector, e.getValue().setScale(2, RoundingMode.HALF_EVEN), pct(e.getValue(), base), sources);
        }).sorted(Comparator.comparing(Exposure::value).reversed()).toList();
        // Sectors from the merged rows, so shares held directly take the sector a fund file gives the same company.
        Map<String, BigDecimal> sectors = new HashMap<>();
        for (Exposure x : exposures) sectors.merge(x.sector() == null ? "Not classified" : x.sector(), x.value(), BigDecimal::add);
        List<SectorShare> sectorShares = sectors.entrySet().stream()
                .map(e -> new SectorShare(e.getKey(), e.getValue().setScale(2, RoundingMode.HALF_EVEN), pct(e.getValue(), base)))
                .sorted(Comparator.comparing(SectorShare::value).reversed()).toList();
        return new Result(looked.setScale(2, RoundingMode.HALF_EVEN), total.setScale(2, RoundingMode.HALF_EVEN), exposures, sectorShares, skipped);
    }

    private static void add(Map<String, BigDecimal> value, Map<String, String[]> meta, Map<String, Map<String, BigDecimal>> via,
                            String key, String name, String isin, String sector, String source, BigDecimal v) {
        value.merge(key, v, BigDecimal::add);
        meta.compute(key, (k, m) -> m == null ? new String[]{name, isin, sector} : new String[]{m[0], m[1] != null ? m[1] : isin, m[2] != null ? m[2] : sector});
        via.computeIfAbsent(key, k -> new LinkedHashMap<>()).merge(source, v, BigDecimal::add);
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? BigDecimal.ZERO : part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_EVEN);
    }

    // ================================================================== overlap

    public record Common(String name, BigDecimal weightA, BigDecimal weightB) {}

    public record Overlap(BigDecimal overlapPct, int commonHoldings, List<Common> top) {}

    /** Overlap = sum over common holdings of the smaller weight: the share of each portfolio that is the same. */
    public static Overlap overlap(List<DisclosureParser.Line> a, List<DisclosureParser.Line> b) {
        Map<String, DisclosureParser.Line> mb = new HashMap<>();
        for (DisclosureParser.Line l : b) mb.merge(key(l.isin(), l.name()), l, (x, y) -> new DisclosureParser.Line(x.isin(), x.name(), x.sector(), x.weightPct().add(y.weightPct())));
        Map<String, DisclosureParser.Line> ma = new LinkedHashMap<>();
        for (DisclosureParser.Line l : a) ma.merge(key(l.isin(), l.name()), l, (x, y) -> new DisclosureParser.Line(x.isin(), x.name(), x.sector(), x.weightPct().add(y.weightPct())));
        BigDecimal sum = BigDecimal.ZERO;
        List<Common> common = new ArrayList<>();
        for (var e : ma.entrySet()) {
            DisclosureParser.Line lb = mb.get(e.getKey());
            if (lb == null) continue;
            sum = sum.add(e.getValue().weightPct().min(lb.weightPct()));
            common.add(new Common(e.getValue().name(), e.getValue().weightPct(), lb.weightPct()));
        }
        common.sort(Comparator.comparing((Common c) -> c.weightA().min(c.weightB())).reversed());
        return new Overlap(sum.setScale(2, RoundingMode.HALF_EVEN), common.size(), common.subList(0, Math.min(10, common.size())));
    }
}
