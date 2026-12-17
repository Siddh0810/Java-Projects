package com.familywealth.insights.risk;

import com.familywealth.analytics.service.BenchmarkService;
import com.familywealth.insights.InsightsSupport;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.marketdata.MarketPrice;
import com.familywealth.marketdata.MarketPriceRepository;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/** Returns, volatility, drawdown, rolling returns and beta for each holding, next to a Nifty 50 benchmark. */
@Service
public class RiskService {
    private final InsightsSupport support;
    private final MarketPriceRepository prices;
    private final BenchmarkService benchmarks;
    private final NamedParameterJdbcTemplate jdbc;

    public RiskService(InsightsSupport support, MarketPriceRepository prices, BenchmarkService benchmarks, NamedParameterJdbcTemplate jdbc) {
        this.support = support;
        this.prices = prices;
        this.benchmarks = benchmarks;
        this.jdbc = jdbc;
    }

    public record HoldingRisk(Long instrumentId, String name, BigDecimal value, BigDecimal weightPct, RiskMath.Metrics metrics, BigDecimal excess1yPct) {}

    public record RiskView(String benchmarkName, RiskMath.Metrics benchmark, List<HoldingRisk> holdings, BigDecimal weightedReturn1yPct,
                           BigDecimal weightedCoveragePct, List<String> notes) {}

    public RiskView risk(Set<Long> scope) {
        LocalDate today = LocalDate.now();
        InsightsSupport.Positions ps = support.positions(scope);
        Map<Long, BigDecimal> value = new LinkedHashMap<>();
        Map<Long, String> names = new HashMap<>();
        for (var p : ps.priced()) {
            value.merge(p.instrument().getId(), p.value(), BigDecimal::add);
            names.put(p.instrument().getId(), p.instrument().getName());
        }
        var bench = benchmarks.benchmarks().stream().findFirst().orElse(null);
        Set<Long> ids = new HashSet<>(value.keySet());
        if (bench != null) ids.add(bench.instrument().getId());
        Map<Long, List<RiskMath.Point>> series = new HashMap<>();
        if (!ids.isEmpty()) {
            for (MarketPrice mp : prices.findSince(ids, today.minusYears(3).minusDays(14))) {
                if (mp.getQuality() == DataQuality.INVALID) continue;
                series.computeIfAbsent(mp.getInstrumentId(), k -> new ArrayList<>()).add(new RiskMath.Point(mp.getPriceDate(), mp.getPrice()));
            }
        }
        Map<Long, List<RiskMath.Adjustment>> adjustments = corporateActions(value.keySet());
        List<RiskMath.Point> benchSeries = bench == null ? List.of() : RiskMath.clean(series.getOrDefault(bench.instrument().getId(), List.of()), List.of());
        RiskMath.Metrics benchMetrics = bench == null ? null : RiskMath.metrics(benchSeries, null, today);

        BigDecimal total = value.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        List<HoldingRisk> out = new ArrayList<>();
        BigDecimal weighted = BigDecimal.ZERO, covered = BigDecimal.ZERO;
        for (var e : value.entrySet()) {
            var s = RiskMath.clean(series.getOrDefault(e.getKey(), List.of()), adjustments.getOrDefault(e.getKey(), List.of()));
            var m = RiskMath.metrics(s, benchSeries, today);
            BigDecimal w = total.signum() == 0 ? BigDecimal.ZERO : e.getValue().multiply(BigDecimal.valueOf(100)).divide(total, 2, RoundingMode.HALF_EVEN);
            BigDecimal excess = m.return1yPct() != null && benchMetrics != null && benchMetrics.return1yPct() != null
                    ? m.return1yPct().subtract(benchMetrics.return1yPct()) : null;
            if (m.return1yPct() != null) {
                weighted = weighted.add(m.return1yPct().multiply(e.getValue()));
                covered = covered.add(e.getValue());
            }
            out.add(new HoldingRisk(e.getKey(), names.get(e.getKey()), e.getValue().setScale(2, RoundingMode.HALF_EVEN), w, m, excess));
        }
        out.sort(Comparator.comparing(HoldingRisk::value).reversed());
        List<String> notes = new ArrayList<>();
        String unpriced = InsightsSupport.unpricedNote(ps);
        if (unpriced != null) notes.add(unpriced);
        notes.add("Figures come from the prices on record (load more history under Platform → Market Data → back-fill). Past returns do not predict future ones.");
        notes.add("Volatility is the yearly spread of weekly returns; maximum drawdown is the largest fall from a peak in the last year; beta compares weekly moves with the benchmark (1 = moves like it).");
        notes.add("The weighted 1-year return is what your current holdings did over the year, not your own return (see Analytics for that).");
        if (bench == null) notes.add("No benchmark is configured.");
        return new RiskView(bench == null ? null : bench.name(), benchMetrics, out,
                covered.signum() == 0 ? null : weighted.divide(covered, 2, RoundingMode.HALF_EVEN),
                total.signum() == 0 ? null : covered.multiply(BigDecimal.valueOf(100)).divide(total, 2, RoundingMode.HALF_EVEN), notes);
    }

    /** Splits and bonuses this family recorded, as price adjustment factors (split to/from; bonus 1 + to/from). */
    private Map<Long, List<RiskMath.Adjustment>> corporateActions(Set<Long> instrumentIds) {
        Map<Long, List<RiskMath.Adjustment>> out = new HashMap<>();
        if (instrumentIds.isEmpty()) return out;
        jdbc.query("""
                select distinct t.instrument_id, t.trade_date, t.txn_type, t.ratio_from, t.ratio_to from ledger_transactions t
                join family_members m on m.id = t.family_member_id
                where m.household_id = :h and t.instrument_id in (:ids) and t.status = 'ACTIVE'
                  and t.txn_type in ('STOCK_SPLIT', 'BONUS_SHARES') and t.ratio_from > 0 and t.ratio_to > 0""",
                new MapSqlParameterSource("h", support.household()).addValue("ids", instrumentIds), rs -> {
                    BigDecimal from = rs.getBigDecimal(4), to = rs.getBigDecimal(5);
                    BigDecimal f = "STOCK_SPLIT".equals(rs.getString(3)) ? to.divide(from, 8, RoundingMode.HALF_EVEN)
                            : BigDecimal.ONE.add(to.divide(from, 8, RoundingMode.HALF_EVEN));
                    out.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new RiskMath.Adjustment(rs.getObject(2, LocalDate.class), f));
                });
        return out;
    }
}
