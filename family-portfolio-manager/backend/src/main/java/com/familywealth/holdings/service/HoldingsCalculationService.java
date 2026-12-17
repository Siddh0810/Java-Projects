package com.familywealth.holdings.service;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.money.FinancialMath;
import com.familywealth.holdings.engine.*;
import com.familywealth.holdings.entity.AcquisitionLotEntity;
import com.familywealth.holdings.entity.Holding;
import com.familywealth.holdings.entity.LotDisposalEntity;
import com.familywealth.holdings.repository.AcquisitionLotRepository;
import com.familywealth.holdings.repository.HoldingRepository;
import com.familywealth.holdings.repository.LotDisposalRepository;
import com.familywealth.transaction.domain.Leg;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Derives holdings, acquisition lots and lot disposals by replaying the complete ACTIVE ledger of a
 * position through {@link PositionLedgerEngine}. The holdings tables are a refreshable projection:
 * they can always be deleted and rebuilt from the ledger.
 */
@Service
public class HoldingsCalculationService {
    private static final Logger log = LoggerFactory.getLogger(HoldingsCalculationService.class);

    private final LedgerTransactionRepository txns;
    private final HoldingRepository holdings;
    private final AcquisitionLotRepository lots;
    private final LotDisposalRepository disposals;
    private final InvestmentAccountRepository accounts;
    private final JdbcTemplate jdbc;

    public HoldingsCalculationService(LedgerTransactionRepository txns, HoldingRepository holdings, AcquisitionLotRepository lots,
                                      LotDisposalRepository disposals, InvestmentAccountRepository accounts, JdbcTemplate jdbc) {
        this.txns = txns;
        this.holdings = holdings;
        this.lots = lots;
        this.disposals = disposals;
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    public static PositionKey keyOf(LedgerTransaction t) {
        return t.getInstrumentId() == null ? null : new PositionKey(t.getFamilyMemberId(), t.getAccountId(), t.getInstrumentId());
    }

    /**
     * Serializes concurrent work on the same positions for the rest of the current DB transaction.
     * Keys are locked in sorted order to avoid deadlocks.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Collection<PositionKey> keys) {
        new TreeSet<>(keys).forEach(k -> jdbc.query("select pg_advisory_xact_lock(?)", rs -> null, k.lockKey()));
    }

    /**
     * Rebuilds the given positions plus every position that received lots from them via linked
     * movements (transfers, mergers, demergers), so corrections propagate downstream.
     * Throws BusinessRuleException (rolling back the caller's transaction) if the resulting ledger is
     * financially inconsistent.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void rebuildPositions(Collection<PositionKey> keys) {
        Set<PositionKey> closure = withDependents(keys);
        lock(closure);
        Map<PositionKey, PositionState> cache = new HashMap<>();
        for (PositionKey key : new TreeSet<>(closure)) {
            persist(key, replay(key, cache, new HashSet<>()));
        }
    }

    /** Replays a position in memory without persisting (used for validation and reconciliation). */
    @Transactional(readOnly = true)
    public PositionState replayOnly(PositionKey key) {
        return replay(key, new HashMap<>(), new HashSet<>());
    }

    /**
     * Replays a position with extra, not-yet-saved entries appended (import preview). Throws
     * {@link LedgerReplayException} naming the offending entry id, so callers can map it back to a row.
     */
    // Callers (import preview) catch the replay error per row; it must not doom their transaction.
    @Transactional(readOnly = true, noRollbackFor = {LedgerReplayException.class, BusinessRuleException.class})
    public PositionState simulate(PositionKey key, List<LedgerEntry> additional) {
        List<LedgerTransaction> list = txns.findActiveForPosition(key.memberId(), key.accountId(), key.instrumentId());
        Map<Long, List<CarriedLot>> inbound = resolveInbound(list, new HashMap<>(), new HashSet<>());
        List<LedgerEntry> entries = new ArrayList<>(toEntries(list));
        entries.addAll(additional);
        return engineFor(key).replay(entries, inbound);
    }

    public static LedgerEntry toEntry(LedgerTransaction t, long id) {
        return new LedgerEntry(id, t.getType(), t.getLeg(), t.getTradeDate(), t.getQuantity(),
                t.getGrossAmount(), t.getCharges(), t.getTaxes(), t.getFxRate(), t.getRatioFrom(), t.getRatioTo(),
                t.getCostApportionPct(), t.getLinkedTransactionId());
    }

    /** Units held immediately before {@code date} (corporate actions apply from the start of the ex-date). */
    @Transactional(readOnly = true)
    public BigDecimal quantityBefore(PositionKey key, LocalDate date) {
        return stateBefore(key, date).quantity();
    }

    /**
     * The position's state at the end of each day on which it had transactions (key = trade date). The
     * state on any other day is that of the latest key on or before it. Ledger and inbound links are
     * loaded once and prefixes replayed in memory.
     */
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    public NavigableMap<LocalDate, PositionState> statesByDate(PositionKey key) {
        List<LedgerTransaction> list = txns.findActiveForPosition(key.memberId(), key.accountId(), key.instrumentId());
        Map<Long, List<CarriedLot>> inbound = resolveInbound(list, new HashMap<>(), new HashSet<>());
        PositionLedgerEngine engine = engineFor(key);
        List<LedgerEntry> all = toEntries(list);
        NavigableMap<LocalDate, PositionState> out = new TreeMap<>();
        for (LocalDate d : new TreeSet<>(list.stream().map(LedgerTransaction::getTradeDate).toList())) {
            try {
                out.put(d, engine.replay(all.stream().filter(e -> !e.tradeDate().isAfter(d)).toList(), inbound));
            } catch (LedgerReplayException e) {
                throw new BusinessRuleException(e.code(), e.getMessage());
            }
        }
        return out;
    }

    /** Position state from transactions dated strictly before {@code date}. */
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    public PositionState stateBefore(PositionKey key, LocalDate date) {
        List<LedgerTransaction> before = txns.findActiveForPosition(key.memberId(), key.accountId(), key.instrumentId())
                .stream().filter(t -> t.getTradeDate().isBefore(date)).toList();
        Map<Long, List<CarriedLot>> inbound = resolveInbound(before, new HashMap<>(), new HashSet<>());
        try {
            return engineFor(key).replay(toEntries(before), inbound);
        } catch (LedgerReplayException e) {
            throw new BusinessRuleException(e.code(), e.getMessage());
        }
    }

    @Transactional
    public int rebuildAll() {
        Set<PositionKey> keys = new HashSet<>();
        for (Object[] row : txns.findAllActivePositionKeys()) {
            keys.add(new PositionKey((Long) row[0], (Long) row[1], (Long) row[2]));
        }
        holdings.findAll().forEach(h -> keys.add(new PositionKey(h.getFamilyMemberId(), h.getAccountId(), h.getInstrumentId())));
        rebuildPositions(keys);
        log.info("Rebuilt {} positions from the ledger", keys.size());
        return keys.size();
    }

    public record Mismatch(PositionKey key, String field, BigDecimal stored, BigDecimal recalculated, String detail) {}

    /** Compares the stored projection with a fresh replay of the ledger. Never modifies data. */
    @Transactional(readOnly = true)
    public List<Mismatch> verifyAll() { return verify(null); }

    /** As {@link #verifyAll()}, limited to positions of the given members (null = everyone, for platform checks). */
    @Transactional(readOnly = true)
    public List<Mismatch> verify(Set<Long> memberIds) {
        List<Mismatch> out = new ArrayList<>();
        Map<PositionKey, PositionState> cache = new HashMap<>();
        Set<PositionKey> ledgerKeys = new HashSet<>();
        for (Object[] row : txns.findAllActivePositionKeys()) {
            if (memberIds == null || memberIds.contains((Long) row[0])) ledgerKeys.add(new PositionKey((Long) row[0], (Long) row[1], (Long) row[2]));
        }
        for (PositionKey key : ledgerKeys) {
            PositionState s;
            try {
                s = replay(key, cache, new HashSet<>());
            } catch (BusinessRuleException e) {
                out.add(new Mismatch(key, "ledger", null, null, e.getMessage()));
                continue;
            }
            var stored = holdings.findByFamilyMemberIdAndAccountIdAndInstrumentId(key.memberId(), key.accountId(), key.instrumentId());
            if (stored.isEmpty()) {
                out.add(new Mismatch(key, "holding", null, s.quantity(), "Holding projection missing"));
                continue;
            }
            Holding h = stored.get();
            compare(out, key, "quantity", h.getQuantity(), FinancialMath.qty(s.quantity()));
            compare(out, key, "costBasisBase", h.getCostBasisBase(), s.costBasisBase());
            compare(out, key, "realizedPnlBase", h.getRealizedPnlBase(), s.realizedPnlBase());
            compare(out, key, "incomeBase", h.getIncomeBase(), s.incomeBase());
        }
        for (Holding h : holdings.findAll()) {
            if (memberIds != null && !memberIds.contains(h.getFamilyMemberId())) continue;
            var key = new PositionKey(h.getFamilyMemberId(), h.getAccountId(), h.getInstrumentId());
            if (!ledgerKeys.contains(key)) out.add(new Mismatch(key, "holding", h.getQuantity(), null, "Holding has no active ledger transactions"));
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------

    private static void compare(List<Mismatch> out, PositionKey key, String field, BigDecimal stored, BigDecimal calc) {
        if (stored == null || calc == null || stored.compareTo(calc) != 0) out.add(new Mismatch(key, field, stored, calc, null));
    }

    private Set<PositionKey> withDependents(Collection<PositionKey> keys) {
        Set<PositionKey> result = new HashSet<>();
        Deque<PositionKey> queue = new ArrayDeque<>(keys);
        while (!queue.isEmpty()) {
            PositionKey k = queue.poll();
            if (k == null || !result.add(k)) continue;
            List<Long> outIds = txns.findActiveForPosition(k.memberId(), k.accountId(), k.instrumentId()).stream()
                    .filter(t -> t.getLeg() == Leg.OUT).map(LedgerTransaction::getId).toList();
            if (outIds.isEmpty()) continue;
            txns.findActiveLinkedTo(outIds).stream().map(HoldingsCalculationService::keyOf).filter(Objects::nonNull).forEach(queue::add);
        }
        return result;
    }

    private PositionState replay(PositionKey key, Map<PositionKey, PositionState> cache, Set<PositionKey> visiting) {
        PositionState cached = cache.get(key);
        if (cached != null) return cached;
        if (!visiting.add(key)) {
            throw new BusinessRuleException("CIRCULAR_LINK", "Circular linked movements detected involving position " + key);
        }
        List<LedgerTransaction> list = txns.findActiveForPosition(key.memberId(), key.accountId(), key.instrumentId());
        Map<Long, List<CarriedLot>> inbound = resolveInbound(list, cache, visiting);
        PositionState state;
        try {
            state = engineFor(key).replay(toEntries(list), inbound);
        } catch (LedgerReplayException e) {
            throw new BusinessRuleException(e.code(), e.getMessage());
        }
        visiting.remove(key);
        cache.put(key, state);
        return state;
    }

    private Map<Long, List<CarriedLot>> resolveInbound(List<LedgerTransaction> list, Map<PositionKey, PositionState> cache,
                                                       Set<PositionKey> visiting) {
        Map<Long, List<CarriedLot>> inbound = new HashMap<>();
        for (LedgerTransaction t : list) {
            if (t.getLeg() != Leg.IN || t.getLinkedTransactionId() == null) continue;
            LedgerTransaction src = txns.findById(t.getLinkedTransactionId())
                    .filter(LedgerTransaction::isActive)
                    .orElseThrow(() -> new BusinessRuleException("LINK_NOT_RESOLVED",
                            "Transaction " + t.getId() + " is linked to " + t.getLinkedTransactionId() + ", which is not active"));
            PositionState srcState = replay(keyOf(src), cache, visiting);
            List<CarriedLot> carried = srcState.carriedOut().get(src.getId());
            if (carried != null) inbound.put(src.getId(), carried);
        }
        return inbound;
    }

    private PositionLedgerEngine engineFor(PositionKey key) {
        CostBasisMethod method = accounts.findById(key.accountId()).map(InvestmentAccount::getCostBasisMethod).orElse(CostBasisMethod.FIFO);
        return new PositionLedgerEngine(method);
    }

    static List<LedgerEntry> toEntries(List<LedgerTransaction> list) {
        return list.stream().map(t -> new LedgerEntry(t.getId(), t.getType(), t.getLeg(), t.getTradeDate(), t.getQuantity(),
                t.getGrossAmount(), t.getCharges(), t.getTaxes(), t.getFxRate(), t.getRatioFrom(), t.getRatioTo(),
                t.getCostApportionPct(), t.getLinkedTransactionId())).toList();
    }

    private void persist(PositionKey key, PositionState s) {
        Holding h = holdings.findByFamilyMemberIdAndAccountIdAndInstrumentId(key.memberId(), key.accountId(), key.instrumentId()).orElse(null);
        if (h != null) {
            disposals.deleteByHoldingId(h.getId());
            lots.deleteByHoldingId(h.getId());
        }
        if (s.transactionCount() == 0) {
            if (h != null) holdings.delete(h);
            return;
        }
        if (h == null) h = new Holding(key.memberId(), key.accountId(), key.instrumentId());
        h.applyProjection(FinancialMath.qty(s.quantity()), s.costBasis(), s.costBasisBase(), s.averageCost(),
                s.realizedPnl(), s.realizedPnlBase(), s.income(), s.incomeBase(), s.taxesWithheldBase(),
                s.expensedChargesBase(), s.totalInvestedBase(), s.firstAcquiredOn(), s.lastTransactionOn(), s.transactionCount());
        h = holdings.save(h);

        Map<Integer, Long> lotIds = new HashMap<>();
        for (Lot l : s.lots()) {
            var e = lots.save(new AcquisitionLotEntity(h.getId(), l.sourceTransactionId(), l.sequence(), l.acquiredOn(),
                    l.originalQuantity(), l.remainingQuantity(), l.originalCost(), l.remainingCost(), l.remainingCostBase(),
                    l.origin().name()));
            lotIds.put(l.sequence(), e.getId());
        }
        for (Disposal d : s.disposals()) {
            disposals.save(new LotDisposalEntity(h.getId(), lotIds.get(d.lotSequence()), d.disposalTransactionId(), d.acquiredOn(),
                    d.disposedOn(), d.quantity(), d.cost(), d.proceeds(), d.realizedPnl(), d.costBase(), d.proceedsBase(),
                    d.realizedPnlBase(), (int) d.holdingPeriodDays()));
        }
    }
}
