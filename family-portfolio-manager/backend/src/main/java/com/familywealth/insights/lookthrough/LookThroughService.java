package com.familywealth.insights.lookthrough;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.importer.parse.CsvGridReader;
import com.familywealth.importer.parse.ExcelGridReader;
import com.familywealth.importer.parse.ImportParseException;
import com.familywealth.importer.parse.RawGrid;
import com.familywealth.insights.InsightsSupport;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.transaction.domain.AssetType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/** Fund portfolio disclosures a family uploads, and the look-through and overlap built from them. */
@Service
public class LookThroughService {
    static final int MAX_ROWS = 5000;
    static final int STALE_AFTER_DAYS = 45;

    private final NamedParameterJdbcTemplate jdbc;
    private final InsightsSupport support;
    private final InstrumentRepository instruments;
    private final AuditService audit;

    public LookThroughService(NamedParameterJdbcTemplate jdbc, InsightsSupport support, InstrumentRepository instruments, AuditService audit) {
        this.jdbc = jdbc;
        this.support = support;
        this.instruments = instruments;
        this.audit = audit;
    }

    public record DisclosureView(Long id, Long instrumentId, String fundName, LocalDate asOf, String fileName, int lines,
                                 BigDecimal totalWeight, Instant uploadedAt, boolean stale) {}

    public record UploadResult(DisclosureView disclosure, List<String> warnings) {}

    public record ExposureView(LocalDate asOf, LookThroughMath.Result result, BigDecimal coveragePct, List<String> notes) {}

    public record OverlapPair(Long fundA, String nameA, Long fundB, String nameB, LookThroughMath.Overlap overlap) {}

    public record OverlapView(List<DisclosureView> funds, List<OverlapPair> pairs, List<String> notes) {}

    // ================================================================== disclosures

    public List<String> sheets(String fileName, byte[] bytes) {
        if (!isExcel(fileName)) return List.of();
        try {
            return ExcelGridReader.sheetNames(bytes);
        } catch (ImportParseException e) {
            throw new BusinessRuleException(e.code(), e.getMessage());
        }
    }

    @Transactional
    public UploadResult upload(Long instrumentId, LocalDate asOf, String fileName, String sheet, byte[] bytes) {
        support.assertCanWrite();
        Long household = support.household();
        Instrument fund = instruments.findVisible(instrumentId, household).orElseThrow(() -> new NotFoundException("Instrument", instrumentId));
        if (fund.getAssetType() != AssetType.MUTUAL_FUND && fund.getAssetType() != AssetType.ETF) {
            throw new BusinessRuleException("NOT_A_FUND", "Portfolio disclosures are for mutual funds and ETFs");
        }
        if (asOf == null || asOf.isAfter(LocalDate.now())) throw new BusinessRuleException("DISCLOSURE_DATE", "Give the date of the portfolio (not in the future)");
        DisclosureParser.Parsed parsed;
        try {
            RawGrid grid = isExcel(fileName) ? ExcelGridReader.read(bytes, sheet, MAX_ROWS) : CsvGridReader.read(bytes, MAX_ROWS);
            parsed = DisclosureParser.parse(grid);
        } catch (ImportParseException e) {
            throw new BusinessRuleException(e.code(), e.getMessage());
        } catch (DisclosureParser.DisclosureException e) {
            throw new BusinessRuleException(e.code, e.getMessage());
        }
        var p = new MapSqlParameterSource("h", household).addValue("i", instrumentId);
        // One statement that inserts or replaces, so two uploads of the same fund at once queue up instead of clashing.
        Long id = jdbc.queryForObject("""
                insert into fund_disclosures (household_id, instrument_id, as_of, file_name, total_weight, uploaded_by)
                values (:h, :i, :d, :f, :t, :u)
                on conflict (household_id, instrument_id) do update set as_of = excluded.as_of, file_name = excluded.file_name,
                    total_weight = excluded.total_weight, uploaded_by = excluded.uploaded_by, created_at = now()
                returning id""", p.addValue("d", asOf).addValue("f", trim(fileName, 255))
                .addValue("t", parsed.totalWeight()).addValue("u", CurrentUser.idOrNull()), Long.class);
        jdbc.update("delete from fund_disclosure_lines where disclosure_id = :d", new MapSqlParameterSource("d", id));
        List<MapSqlParameterSource> rows = parsed.lines().stream().map(l -> new MapSqlParameterSource("d", id).addValue("isin", l.isin())
                .addValue("n", l.name()).addValue("s", l.sector()).addValue("w", l.weightPct())).toList();
        jdbc.batchUpdate("insert into fund_disclosure_lines (disclosure_id, isin, name, sector, weight_pct) values (:d, :isin, :n, :s, :w)",
                rows.toArray(MapSqlParameterSource[]::new));
        audit.record("FUND_DISCLOSURE", id, "UPLOAD", null, Map.of("fund", instrumentId, "asOf", asOf.toString(), "lines", parsed.lines().size()), null);
        return new UploadResult(disclosures().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow(), parsed.warnings());
    }

    @Transactional(readOnly = true)
    public List<DisclosureView> disclosures() {
        LocalDate stale = LocalDate.now().minusDays(STALE_AFTER_DAYS);
        return jdbc.query("""
                select d.id, d.instrument_id, i.name, d.as_of, d.file_name, d.total_weight, d.created_at,
                       (select count(*) from fund_disclosure_lines l where l.disclosure_id = d.id) as lines
                from fund_disclosures d join instruments i on i.id = d.instrument_id
                where d.household_id = :h order by i.name""", new MapSqlParameterSource("h", support.household()),
                (rs, n) -> new DisclosureView(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                        rs.getInt(8), rs.getBigDecimal(6), rs.getTimestamp(7).toInstant(), rs.getObject(4, LocalDate.class).isBefore(stale)));
    }

    @Transactional
    public void delete(Long id) {
        support.assertCanWrite();
        int n = jdbc.update("delete from fund_disclosures where id = :id and household_id = :h", new MapSqlParameterSource("id", id).addValue("h", support.household()));
        if (n == 0) throw new NotFoundException("Disclosure", id);
        audit.record("FUND_DISCLOSURE", id, "DELETE", null, null, null);
    }

    private Map<Long, List<DisclosureParser.Line>> lines(Collection<Long> fundIds) {
        if (fundIds.isEmpty()) return Map.of();
        Map<Long, List<DisclosureParser.Line>> out = new HashMap<>();
        jdbc.query("""
                select d.instrument_id, l.isin, l.name, l.sector, l.weight_pct from fund_disclosure_lines l join fund_disclosures d on d.id = l.disclosure_id
                where d.household_id = :h and d.instrument_id in (:ids)""", new MapSqlParameterSource("h", support.household()).addValue("ids", fundIds),
                rs -> { out.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new DisclosureParser.Line(rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5))); });
        return out;
    }

    // ================================================================== analysis

    @Transactional(readOnly = true)
    public ExposureView exposure(Set<Long> scope) {
        InsightsSupport.Positions ps = support.positions(scope);
        List<LookThroughMath.Position> positions = new ArrayList<>();
        Map<Long, String> names = new HashMap<>();
        for (InsightsSupport.Position p : ps.priced()) {
            Instrument i = p.instrument();
            boolean fund = i.getAssetType() == AssetType.MUTUAL_FUND || i.getAssetType() == AssetType.ETF;
            boolean equityLike = fund || i.getAssetType() == AssetType.STOCK;
            if (!equityLike) continue;                              // bonds, deposits etc. are not company exposure
            positions.add(new LookThroughMath.Position(i.getId(), i.getName(), i.getIsin(), i.getSector(), fund, p.value()));
            names.put(i.getId(), i.getName());
        }
        var result = LookThroughMath.exposure(positions, lines(names.keySet()), names);
        List<String> notes = new ArrayList<>();
        String unpriced = InsightsSupport.unpricedNote(ps);
        if (unpriced != null) notes.add(unpriced);
        if (!result.notLookedThrough().isEmpty()) notes.add("Funds without an uploaded portfolio are not looked through; upload their latest monthly portfolio file.");
        long stale = disclosures().stream().filter(DisclosureView::stale).count();
        if (stale > 0) notes.add(stale + " fund portfolio(s) are more than " + STALE_AFTER_DAYS + " days old; funds change their holdings, so upload the latest month.");
        notes.add("Fund holdings are as of each disclosure date; the fund may have traded since.");
        BigDecimal coverage = result.totalValue().signum() == 0 ? BigDecimal.ZERO
                : result.lookedThroughValue().multiply(BigDecimal.valueOf(100)).divide(result.totalValue(), 2, java.math.RoundingMode.HALF_EVEN);
        return new ExposureView(LocalDate.now(), result, coverage, notes);
    }

    /** Overlap between every pair of funds that have an uploaded portfolio (or only the given ones). */
    @Transactional(readOnly = true)
    public OverlapView overlap(List<Long> fundIds) {
        List<DisclosureView> funds = disclosures();
        if (fundIds != null && !fundIds.isEmpty()) funds = funds.stream().filter(d -> fundIds.contains(d.instrumentId())).toList();
        Map<Long, List<DisclosureParser.Line>> lines = lines(funds.stream().map(DisclosureView::instrumentId).toList());
        List<OverlapPair> pairs = new ArrayList<>();
        for (int a = 0; a < funds.size(); a++) {
            for (int b = a + 1; b < funds.size(); b++) {
                DisclosureView fa = funds.get(a), fb = funds.get(b);
                pairs.add(new OverlapPair(fa.instrumentId(), fa.fundName(), fb.instrumentId(), fb.fundName(),
                        LookThroughMath.overlap(lines.getOrDefault(fa.instrumentId(), List.of()), lines.getOrDefault(fb.instrumentId(), List.of()))));
            }
        }
        pairs.sort(Comparator.comparing((OverlapPair p) -> p.overlap().overlapPct()).reversed());
        return new OverlapView(funds, pairs, funds.size() < 2 ? List.of("Upload the portfolios of at least two funds to compare them.")
                : List.of("Overlap is the share of the portfolios that is the same: the sum, over common holdings, of the smaller weight."));
    }

    static boolean isExcel(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return n.endsWith(".xlsx") || n.endsWith(".xls");
    }

    private static String trim(String s, int max) { return s == null ? null : s.length() > max ? s.substring(0, max) : s; }
}
