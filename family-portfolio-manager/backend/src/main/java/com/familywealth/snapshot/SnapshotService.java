package com.familywealth.snapshot;

import com.familywealth.config.AppProperties;
import com.familywealth.holdings.service.HoldingsCalculationService;
import com.familywealth.holdings.service.PositionKey;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.marketdata.FxRate;
import com.familywealth.marketdata.FxRateRepository;
import com.familywealth.marketdata.MarketPrice;
import com.familywealth.marketdata.MarketPriceRepository;
import com.familywealth.snapshot.SnapshotCalculator.DayValue;
import com.familywealth.snapshot.SnapshotCalculator.Position;
import com.familywealth.snapshot.SnapshotCalculator.PricePoint;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * Builds and serves daily portfolio values. Stored rows (member_daily_values) are derived data:
 * they are rebuilt from the ledger and stored prices whenever a change marks a member dirty, and can
 * always be rebuilt from scratch.
 */
@Service
public class SnapshotService {
    private static final Logger log = LoggerFactory.getLogger(SnapshotService.class);
    private static final long LOCK_NAMESPACE = 0x534E4150L << 32;   // "SNAP"

    private final HoldingsCalculationService holdings;
    private final LedgerTransactionRepository ledger;
    private final InstrumentRepository instruments;
    private final MarketPriceRepository prices;
    private final FxRateRepository fxRates;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final SnapshotCalculator calculator;
    private final String baseCurrency;
    private final Clock clock;

    public SnapshotService(HoldingsCalculationService holdings, LedgerTransactionRepository ledger, InstrumentRepository instruments,
                           MarketPriceRepository prices, FxRateRepository fxRates, JdbcTemplate jdbc, PlatformTransactionManager txManager,
                           AppProperties props) {
        this.holdings = holdings;
        this.ledger = ledger;
        this.instruments = instruments;
        this.prices = prices;
        this.fxRates = fxRates;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.baseCurrency = props.baseCurrency();
        this.calculator = new SnapshotCalculator(props.baseCurrency(), props.marketData().staleAfterDays());
        this.clock = Clock.system(ZoneId.of(props.marketData().zone()));
    }

    public LocalDate today() { return LocalDate.now(clock); }

    // ================================================================== compute

    /** Daily values for one member on the given days, computed now from the ledger and stored prices. */
    public List<DayValue> compute(Long memberId, List<LocalDate> days) {
        if (days.isEmpty()) return List.of();
        Inputs in = tx.execute(s -> inputs(memberId, days.getLast()));
        return calculator.values(memberId, days, in.positions(), in.prices(), in.fx(), in.accountLevel());
    }

    /** Everything needed to value one member up to {@code last}: positions, prices, FX and account-level entries. */
    private record Inputs(List<Position> positions, Map<Long, NavigableMap<LocalDate, PricePoint>> prices,
                          Map<String, NavigableMap<LocalDate, BigDecimal>> fx, List<AccountLevelEntry> accountLevel) {}

    private Inputs inputs(Long memberId, LocalDate last) {
        List<Position> positions = new ArrayList<>();
        Set<Long> instrumentIds = new HashSet<>();
        for (Object[] row : ledger.findAllActivePositionKeys()) {
            if (!memberId.equals(row[0])) continue;
            PositionKey key = new PositionKey((Long) row[0], (Long) row[1], (Long) row[2]);
            positions.add(new Position(memberId, key.instrumentId(), null, holdings.statesByDate(key)));
            instrumentIds.add(key.instrumentId());
        }
        Map<Long, Instrument> byId = new HashMap<>();
        instruments.findAllById(instrumentIds).forEach(i -> byId.put(i.getId(), i));
        positions.replaceAll(p -> new Position(p.memberId(), p.instrumentId(), byId.get(p.instrumentId()).getCurrency(), p.states()));

        Map<Long, NavigableMap<LocalDate, PricePoint>> priceMap = new HashMap<>();
        if (!instrumentIds.isEmpty()) {
            for (MarketPrice p : prices.findHistory(instrumentIds, last, DataQuality.INVALID)) {
                // ordered by date then fetch time: a later fetch for the same date wins
                priceMap.computeIfAbsent(p.getInstrumentId(), k -> new TreeMap<>()).put(p.getPriceDate(), new PricePoint(p.getPrice(), p.getQuality()));
            }
        }
        Set<String> currencies = new HashSet<>();
        byId.values().forEach(i -> { if (!baseCurrency.equals(i.getCurrency())) currencies.add(i.getCurrency()); });
        Map<String, NavigableMap<LocalDate, BigDecimal>> fx = new HashMap<>();
        if (!currencies.isEmpty()) {
            for (FxRate r : fxRates.findHistory(baseCurrency, currencies, last)) {
                fx.computeIfAbsent(r.getFromCurrency(), k -> new TreeMap<>()).put(r.getRateDate(), r.getRate());
            }
        }
        List<AccountLevelEntry> accountLevel = AccountLevelEntry.of(ledger.findAccountLevelPnl(List.of(memberId)));
        return new Inputs(positions, priceMap, fx, accountLevel);
    }

    // ================================================================== rebuild

    public record RebuildResult(int members, int days) {}

    /**
     * Rebuilds every member marked dirty (and members never built), from the marked day to the last
     * weekday. Safe to run concurrently: each member is locked for its rebuild, and a mark made while
     * a rebuild runs is kept for the next pass.
     */
    public RebuildResult processDirty() {
        LocalDate to = SnapshotCalculator.weekdayOnOrBefore(today());
        List<Object[]> dirty = jdbc.query("select family_member_id, from_date, marked_at from snapshot_dirty",
                (rs, i) -> new Object[]{rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getTimestamp(3)});
        Map<Long, LocalDate> work = new LinkedHashMap<>();
        Map<Long, Timestamp> markedAt = new HashMap<>();
        for (Object[] d : dirty) {
            work.put((Long) d[0], (LocalDate) d[1]);
            markedAt.put((Long) d[0], (Timestamp) d[2]);
        }
        // members with transactions but no stored values yet
        jdbc.query("""
                select distinct t.family_member_id from ledger_transactions t
                where t.status = 'ACTIVE' and not exists (select 1 from member_daily_values v where v.family_member_id = t.family_member_id)""",
                rs -> { work.putIfAbsent(rs.getLong(1), LocalDate.MIN); });
        int members = 0, days = 0;
        for (var e : work.entrySet()) {
            Integer n = rebuild(e.getKey(), e.getValue(), to, markedAt.get(e.getKey()));
            if (n != null) {
                members++;
                days += n;
            }
        }
        if (members > 0) log.info("Rebuilt daily values for {} member(s), {} day(s)", members, days);
        return new RebuildResult(members, days);
    }

    /** Returns the number of days written, or null if another instance holds this member's lock. */
    Integer rebuild(Long memberId, LocalDate requestedFrom, LocalDate to, Timestamp markedAt) {
        LocalDate first = ledger.findFirstTradeDate(memberId);
        if (first == null) {
            tx.executeWithoutResult(s -> {
                jdbc.update("delete from member_daily_values where family_member_id = ?", memberId);
                clearMark(memberId, markedAt);
            });
            return 0;
        }
        LocalDate from = requestedFrom.isBefore(first) ? first : requestedFrom;
        List<LocalDate> days = SnapshotCalculator.weekdays(from, to);
        return tx.execute(s -> {
            Boolean locked = jdbc.queryForObject("select pg_try_advisory_xact_lock(?)", Boolean.class, LOCK_NAMESPACE | memberId);
            if (!Boolean.TRUE.equals(locked)) return null;
            List<DayValue> values = compute(memberId, days);
            jdbc.update("delete from member_daily_values where family_member_id = ? and (value_date >= ? or value_date < ?)",
                    memberId, Date.valueOf(from), Date.valueOf(first));
            jdbc.batchUpdate("""
                    insert into member_daily_values (family_member_id, value_date, invested_base, priced_cost_base, market_value_base,
                      realized_pnl_base, income_base, expensed_base, open_positions, unpriced_positions, stale_positions)
                    values (?,?,?,?,?,?,?,?,?,?,?)""", values, 500, (ps, v) -> {
                ps.setLong(1, v.memberId());
                ps.setDate(2, Date.valueOf(v.date()));
                ps.setBigDecimal(3, v.investedBase());
                ps.setBigDecimal(4, v.pricedCostBase());
                ps.setBigDecimal(5, v.marketValueBase());
                ps.setBigDecimal(6, v.realizedPnlBase());
                ps.setBigDecimal(7, v.incomeBase());
                ps.setBigDecimal(8, v.expensedBase());
                ps.setInt(9, v.openPositions());
                ps.setInt(10, v.unpricedPositions());
                ps.setInt(11, v.stalePositions());
            });
            clearMark(memberId, markedAt);
            return values.size();
        });
    }

    /** Clears the mark this rebuild handled; a newer mark (set while rebuilding) stays for the next pass. */
    private void clearMark(Long memberId, Timestamp markedAt) {
        if (markedAt != null) jdbc.update("delete from snapshot_dirty where family_member_id = ? and marked_at <= ?", memberId, markedAt);
    }

    // ================================================================== read

    public record Point(LocalDate date, BigDecimal investedBase, BigDecimal marketValueBase, BigDecimal unrealizedPnlBase,
                        BigDecimal totalPnlBase, int openPositions, int unpricedPositions, int stalePositions, boolean complete) {}

    public record History(List<Point> points, boolean updating, LocalDate firstDate) {}

    /** Stored daily values summed over the members, from..to. {@code updating} = some member has pending changes. */
    public History history(Collection<Long> memberIds, LocalDate from, LocalDate to) {
        if (memberIds.isEmpty()) return new History(List.of(), false, null);
        Long[] ids = memberIds.toArray(Long[]::new);
        String in = String.join(",", Collections.nCopies(ids.length, "?"));
        List<Object> args = new ArrayList<>(Arrays.asList(ids));
        args.add(Date.valueOf(from));
        args.add(Date.valueOf(to));
        List<Point> points = jdbc.query("""
                select value_date, sum(invested_base), sum(market_value_base), sum(market_value_base - priced_cost_base),
                       sum(market_value_base - priced_cost_base + realized_pnl_base + income_base - expensed_base),
                       sum(open_positions), sum(unpriced_positions), sum(stale_positions)
                from member_daily_values where family_member_id in (%s) and value_date between ? and ?
                group by value_date order by value_date""".formatted(in),
                (rs, i) -> new Point(rs.getDate(1).toLocalDate(), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                        rs.getBigDecimal(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getInt(7) == 0), args.toArray());
        Integer pending = jdbc.queryForObject("select count(*) from snapshot_dirty where family_member_id in (%s)".formatted(in), Integer.class, (Object[]) ids);
        LocalDate first = jdbc.queryForObject("select min(value_date) from member_daily_values where family_member_id in (%s)".formatted(in),
                LocalDate.class, (Object[]) ids);
        return new History(points, pending != null && pending > 0, first);
    }

    public record DayChange(LocalDate date, LocalDate previousDate, BigDecimal marketValueBase, BigDecimal previousMarketValueBase,
                            BigDecimal changeBase, BigDecimal changePct, boolean complete, int unpricedPositions, String note) {}

    /**
     * Change in total P&amp;L since the previous weekday, computed live (today's prices as they are now).
     * Using total P&amp;L rather than market value means purchases and sales during the day do not show
     * up as gains or losses.
     */
    public DayChange dayChange(Collection<Long> memberIds) {
        LocalDate day = SnapshotCalculator.weekdayOnOrBefore(today());
        LocalDate prev = SnapshotCalculator.weekdayOnOrBefore(day.minusDays(1));
        List<LocalDate> days = List.of(prev, day);
        BigDecimal mvNow = BigDecimal.ZERO, mvPrev = BigDecimal.ZERO, comparablePrev = BigDecimal.ZERO, change = BigDecimal.ZERO;
        int unpriced = 0, leftOut = 0;
        for (Long m : memberIds) {
            Inputs in = tx.execute(s -> inputs(m, day));
            List<DayValue> all = calculator.values(m, days, in.positions(), in.prices(), in.fx(), in.accountLevel());
            mvPrev = mvPrev.add(all.get(0).marketValueBase());
            mvNow = mvNow.add(all.get(1).marketValueBase());
            unpriced += all.get(1).unpricedPositions();
            // Only holdings priced on both days can show a change: one priced today but not yesterday (a first price,
            // a provider gap) would otherwise appear as a one-day gain of its whole value.
            for (Position p : in.positions()) {
                List<DayValue> v = calculator.values(m, days, List.of(p), in.prices(), in.fx(), List.of());
                DayValue p0 = v.get(0), p1 = v.get(1);
                if (p0.openPositions() + p1.openPositions() == 0 && p0.totalPnlBase().compareTo(p1.totalPnlBase()) == 0) continue;
                if (!p0.complete() || !p1.complete()) { leftOut++; continue; }
                change = change.add(p1.totalPnlBase().subtract(p0.totalPnlBase()));
                comparablePrev = comparablePrev.add(p0.marketValueBase());
            }
            // fees and dividends booked to the account are real changes, whatever the prices
            List<DayValue> acct = calculator.values(m, days, List.of(), in.prices(), in.fx(), in.accountLevel());
            change = change.add(acct.get(1).totalPnlBase().subtract(acct.get(0).totalPnlBase()));
        }
        BigDecimal pct = comparablePrev.signum() > 0 ? change.multiply(BigDecimal.valueOf(100)).divide(comparablePrev, 2, java.math.RoundingMode.HALF_EVEN) : null;
        String note = leftOut == 0 ? null
                : leftOut + " holding(s) without a price on both days are left out of the change.";
        return new DayChange(day, prev, mvNow, mvPrev, change, pct, leftOut == 0, unpriced, note);
    }
}
