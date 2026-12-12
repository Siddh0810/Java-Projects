package com.familywealth.holdings.engine;

import com.familywealth.common.money.FinancialMath;
import com.familywealth.transaction.domain.Leg;
import com.familywealth.transaction.domain.TransactionType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.familywealth.common.money.FinancialMath.money;
import static com.familywealth.common.money.FinancialMath.prorateMoney;
import static com.familywealth.common.money.FinancialMath.prorateQty;

/**
 * Pure, deterministic replay of a single position's ledger into lots, disposals and income.
 * <p>
 * This class has no Spring or persistence dependencies so that it can be exhaustively unit-tested,
 * and so that manual entries, imports and corrections all share exactly one calculation path.
 * <p>
 * Accounting rules (documented for reconciliation against broker / RTA statements):
 * <ul>
 *   <li>Acquisition cost = gross + charges + taxes (brokerage, STT, stamp duty are capitalized).</li>
 *   <li>Disposal proceeds = gross - charges - taxes.</li>
 *   <li>Lots are matched FIFO by acquisition date, then by entry order.</li>
 *   <li>Splits change quantity only; bonus shares create a zero-cost lot dated on allotment.</li>
 *   <li>Transfers, mergers and demergers carry cost and acquisition dates; they never realize P&L.</li>
 *   <li>Dividends / IDCW are income, never part of cost basis. IDCW reinvestment creates a lot whose
 *       cost equals the amount reinvested (gross - tax withheld).</li>
 *   <li>Cost is allocated pro rata on partial lot consumption; the last slice receives the remainder
 *       so that totals reconcile exactly with no rounding drift.</li>
 * </ul>
 */
public final class PositionLedgerEngine {

    private static final BigDecimal FULL_REDEMPTION_TOLERANCE = new BigDecimal("0.001");

    private final CostBasisMethod method;

    public PositionLedgerEngine(CostBasisMethod method) {
        if (method != CostBasisMethod.FIFO) {
            throw new IllegalArgumentException("Unsupported cost basis method: " + method);
        }
        this.method = method;
    }

    public PositionLedgerEngine() {
        this(CostBasisMethod.FIFO);
    }

    public CostBasisMethod method() { return method; }

    /** Processing order: trade date, then same-day priority, then entry id. */
    public static final Comparator<LedgerEntry> ORDER = Comparator
            .comparing(LedgerEntry::tradeDate)
            .thenComparingInt(PositionLedgerEngine::priority)
            .thenComparingLong(LedgerEntry::transactionId);

    static int priority(LedgerEntry e) {
        if (e.type().effect() == com.familywealth.transaction.domain.TransactionEffect.LINKED_MOVE) {
            if (e.leg() == Leg.IN) return 1;
            // Corporate-action OUT legs apply to holdings at the start of the ex-date;
            // a transfer OUT can include shares bought the same day.
            return e.type() == TransactionType.TRANSFER_OUT ? 4 : 1;
        }
        return e.type().sameDayPriority();
    }

    public PositionState replay(List<LedgerEntry> entries) {
        return replay(entries, Map.of());
    }

    /**
     * @param inboundCarries lots carried by linked OUT legs in other positions, keyed by OUT transaction id
     */
    public PositionState replay(List<LedgerEntry> entries, Map<Long, List<CarriedLot>> inboundCarries) {
        Replay r = new Replay(inboundCarries);
        entries.stream().sorted(ORDER).forEach(r::apply);
        return r.result();
    }

    // ------------------------------------------------------------------------------------------

    private static final class Replay {
        private final Map<Long, List<CarriedLot>> inbound;
        private final List<Lot> lots = new ArrayList<>();
        private final List<Disposal> disposals = new ArrayList<>();
        private final Map<Long, List<CarriedLot>> carriedOut = new HashMap<>();
        private BigDecimal income = BigDecimal.ZERO;
        private BigDecimal incomeBase = BigDecimal.ZERO;
        private BigDecimal taxesWithheldBase = BigDecimal.ZERO;
        private BigDecimal expensedBase = BigDecimal.ZERO;
        private BigDecimal investedBase = BigDecimal.ZERO;
        private int count;
        private LocalDate firstAcquired;
        private LocalDate lastTxn;

        Replay(Map<Long, List<CarriedLot>> inbound) {
            this.inbound = inbound;
        }

        void apply(LedgerEntry e) {
            count++;
            lastTxn = e.tradeDate();
            switch (e.type().effect()) {
                case ACQUIRE -> acquire(e);
                case INCOME_REINVEST -> reinvest(e);
                case DISPOSE -> dispose(e, requirePositive(e, e.quantity(), "quantity"));
                case DISPOSE_ALL -> disposeAll(e);
                case INCOME -> recordIncome(e);
                case EXPENSE -> expensedBase = expensedBase.add(toBase(e.grossAmount().add(e.charges()).add(e.taxes()), e));
                case SPLIT -> split(e);
                case BONUS -> bonus(e);
                case LINKED_MOVE -> linkedMove(e);
                case ADJUSTMENT -> adjust(e);
                case CASH -> throw new LedgerReplayException(e.transactionId(), "CASH_IN_POSITION",
                        "Account-level cash transaction " + e.type() + " cannot be part of an instrument position");
            }
        }

        // ---- acquisitions -------------------------------------------------------------------

        private void acquire(LedgerEntry e) {
            BigDecimal qty = requirePositive(e, e.quantity(), "quantity");
            BigDecimal cost = money(e.grossAmount().add(e.charges()).add(e.taxes()));
            if (cost.signum() < 0) fail(e, "NEGATIVE_COST", "Acquisition cost cannot be negative");
            BigDecimal costBase = toBase(cost, e);
            addLot(e, e.tradeDate(), LotOrigin.PURCHASE, qty, cost, costBase);
            investedBase = investedBase.add(costBase);
        }

        private void reinvest(LedgerEntry e) {
            BigDecimal qty = requirePositive(e, e.quantity(), "quantity");
            recordIncome(e);
            BigDecimal reinvested = money(e.grossAmount().subtract(e.taxes()));
            if (reinvested.signum() <= 0) fail(e, "INVALID_AMOUNT", "Reinvested amount must be positive");
            addLot(e, e.tradeDate(), LotOrigin.REINVESTMENT, qty, reinvested, toBase(reinvested, e));
        }

        private void recordIncome(LedgerEntry e) {
            if (e.grossAmount().signum() <= 0) fail(e, "INVALID_AMOUNT", "Income amount must be positive");
            income = income.add(money(e.grossAmount()));
            incomeBase = incomeBase.add(toBase(e.grossAmount(), e));
            taxesWithheldBase = taxesWithheldBase.add(toBase(e.taxes(), e));
            // Charges deducted from income (e.g. bank charges) are expensed.
            expensedBase = expensedBase.add(toBase(e.charges(), e));
        }

        // ---- disposals ----------------------------------------------------------------------

        private void dispose(LedgerEntry e, BigDecimal qty) {
            BigDecimal proceeds = money(e.grossAmount().subtract(e.charges()).subtract(e.taxes()));
            consume(e, qty, proceeds, toBase(proceeds, e), true);
        }

        private void disposeAll(LedgerEntry e) {
            BigDecimal held = held();
            if (held.signum() <= 0) fail(e, "INSUFFICIENT_HOLDINGS", "Nothing to redeem on " + e.tradeDate());
            if (e.quantity() != null && e.quantity().subtract(held).abs().compareTo(FULL_REDEMPTION_TOLERANCE) > 0) {
                fail(e, "QUANTITY_MISMATCH", "Full redemption of " + e.quantity().stripTrailingZeros().toPlainString()
                        + " units does not match units held (" + held.stripTrailingZeros().toPlainString() + ") on " + e.tradeDate());
            }
            dispose(e, held);
        }

        /**
         * Consumes open lots FIFO. When {@code realize} is true a Disposal (realized P&L) is recorded
         * per lot slice; otherwise the slices are returned as carried lots (transfers, mergers).
         */
        private List<CarriedLot> consume(LedgerEntry e, BigDecimal qty, BigDecimal proceeds, BigDecimal proceedsBase,
                                         boolean realize) {
            BigDecimal available = held();
            if (qty.compareTo(available) > 0) {
                fail(e, "INSUFFICIENT_HOLDINGS", "Cannot remove " + qty.stripTrailingZeros().toPlainString()
                        + " units on " + e.tradeDate() + ": only " + available.stripTrailingZeros().toPlainString() + " held");
            }
            List<CarriedLot> carried = new ArrayList<>();
            BigDecimal toGo = qty;
            BigDecimal proceedsLeft = proceeds;
            BigDecimal proceedsBaseLeft = proceedsBase;
            for (Lot lot : fifoOpenLots()) {
                if (toGo.signum() == 0) break;
                BigDecimal take = lot.remainingQuantity().min(toGo);
                boolean wholeLot = take.compareTo(lot.remainingQuantity()) == 0;
                BigDecimal cost = wholeLot ? lot.remainingCost() : prorateMoney(lot.remainingCost(), take, lot.remainingQuantity());
                BigDecimal costBase = wholeLot ? lot.remainingCostBase() : prorateMoney(lot.remainingCostBase(), take, lot.remainingQuantity());
                toGo = toGo.subtract(take);
                lot.reduce(take, cost, costBase);
                if (realize) {
                    boolean lastSlice = toGo.signum() == 0;
                    BigDecimal p = lastSlice ? proceedsLeft : prorateMoney(proceeds, take, qty);
                    BigDecimal pb = lastSlice ? proceedsBaseLeft : prorateMoney(proceedsBase, take, qty);
                    proceedsLeft = proceedsLeft.subtract(p);
                    proceedsBaseLeft = proceedsBaseLeft.subtract(pb);
                    disposals.add(new Disposal(lot.sequence(), e.transactionId(), lot.acquiredOn(), e.tradeDate(),
                            take, cost, p, costBase, pb));
                } else {
                    carried.add(new CarriedLot(lot.acquiredOn(), take, cost, costBase, lot.sourceTransactionId()));
                }
            }
            return carried;
        }

        // ---- corporate actions --------------------------------------------------------------

        private void split(LedgerEntry e) {
            BigDecimal from = requirePositive(e, e.ratioFrom(), "ratioFrom");
            BigDecimal to = requirePositive(e, e.ratioTo(), "ratioTo");
            for (Lot lot : lots) {
                if (lot.isOpen()) lot.setQuantity(prorateQty(lot.remainingQuantity(), to, from));
            }
        }

        private void bonus(LedgerEntry e) {
            BigDecimal qty = e.quantity();
            if (qty == null) {
                BigDecimal from = requirePositive(e, e.ratioFrom(), "ratioFrom");
                BigDecimal to = requirePositive(e, e.ratioTo(), "ratioTo");
                // Fractional entitlements are settled in cash by the company, so only whole shares are credited.
                qty = held().multiply(to).divide(from, 0, RoundingMode.FLOOR);
            }
            if (qty.signum() <= 0) fail(e, "INVALID_QUANTITY", "Bonus quantity must be positive (no holding on record date?)");
            addLot(e, e.tradeDate(), LotOrigin.BONUS, FinancialMath.qty(qty), money(BigDecimal.ZERO), money(BigDecimal.ZERO));
        }

        private void linkedMove(LedgerEntry e) {
            if (e.leg() == null) fail(e, "MISSING_LEG", e.type() + " requires a leg (IN or OUT)");
            if (e.leg() == Leg.OUT) {
                switch (e.type()) {
                    case TRANSFER_OUT, MERGER -> {
                        BigDecimal qty = e.quantity() == null ? held() : requirePositive(e, e.quantity(), "quantity");
                        if (qty.signum() <= 0) fail(e, "INSUFFICIENT_HOLDINGS", "Nothing held to move on " + e.tradeDate());
                        carriedOut.put(e.transactionId(), consume(e, qty, BigDecimal.ZERO, BigDecimal.ZERO, false));
                    }
                    case DEMERGER -> carriedOut.put(e.transactionId(), carveCost(e));
                    default -> fail(e, "INVALID_LEG", e.type() + " cannot be an OUT leg");
                }
                return;
            }
            // IN leg
            if (e.linkedTransactionId() == null) {
                if (e.type() != TransactionType.TRANSFER_IN) {
                    fail(e, "MISSING_LINK", e.type() + " IN leg must be linked to its OUT leg");
                }
                // Transfer from outside the tracked family (e.g. off-market from another demat): cost supplied.
                BigDecimal qty = requirePositive(e, e.quantity(), "quantity");
                BigDecimal cost = money(e.grossAmount().add(e.charges()).add(e.taxes()));
                BigDecimal costBase = toBase(cost, e);
                addLot(e, e.tradeDate(), LotOrigin.TRANSFER_IN, qty, cost, costBase);
                investedBase = investedBase.add(costBase);
                return;
            }
            List<CarriedLot> carried = inbound.get(e.linkedTransactionId());
            if (carried == null || carried.isEmpty()) {
                fail(e, "LINK_NOT_RESOLVED", "No lots were carried by linked transaction " + e.linkedTransactionId());
            }
            switch (e.type()) {
                case TRANSFER_IN -> {
                    BigDecimal carriedQty = carried.stream().map(CarriedLot::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
                    if (e.quantity() != null && e.quantity().compareTo(carriedQty) != 0) {
                        fail(e, "QUANTITY_MISMATCH", "Transfer-in quantity does not match transferred-out quantity " + carriedQty.toPlainString());
                    }
                    for (CarriedLot c : carried) {
                        addLot(e, c.acquiredOn(), LotOrigin.TRANSFER_IN, c.quantity(), c.cost(), c.costBase());
                    }
                }
                case MERGER, DEMERGER -> {
                    BigDecimal newQty = requirePositive(e, e.quantity(), "quantity");
                    LotOrigin origin = e.type() == TransactionType.MERGER ? LotOrigin.MERGER_IN : LotOrigin.DEMERGER_IN;
                    BigDecimal weightTotal = carried.stream().map(CarriedLot::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
                    BigDecimal allocated = BigDecimal.ZERO;
                    for (int i = 0; i < carried.size(); i++) {
                        CarriedLot c = carried.get(i);
                        BigDecimal q = i == carried.size() - 1 ? newQty.subtract(allocated) : prorateQty(newQty, c.quantity(), weightTotal);
                        allocated = allocated.add(q);
                        addLot(e, c.acquiredOn(), origin, q, c.cost(), c.costBase());
                    }
                }
                default -> fail(e, "INVALID_LEG", e.type() + " cannot be an IN leg");
            }
        }

        /** Demerger OUT leg: moves a fraction of every open lot's cost to the resulting company. */
        private List<CarriedLot> carveCost(LedgerEntry e) {
            BigDecimal pct = e.costApportionPct();
            if (pct == null || pct.signum() <= 0 || pct.compareTo(BigDecimal.ONE) >= 0) {
                fail(e, "INVALID_APPORTIONMENT", "Demerger cost apportionment must be between 0 and 1 (exclusive)");
            }
            List<CarriedLot> carried = new ArrayList<>();
            for (Lot lot : fifoOpenLots()) {
                BigDecimal cost = money(lot.remainingCost().multiply(pct, FinancialMath.MC));
                BigDecimal costBase = money(lot.remainingCostBase().multiply(pct, FinancialMath.MC));
                lot.reduceCostOnly(cost, costBase);
                carried.add(new CarriedLot(lot.acquiredOn(), lot.remainingQuantity(), cost, costBase, lot.sourceTransactionId()));
            }
            if (carried.isEmpty()) fail(e, "INSUFFICIENT_HOLDINGS", "No holding on demerger record date " + e.tradeDate());
            return carried;
        }

        private void adjust(LedgerEntry e) {
            BigDecimal qty = e.quantity();
            if (qty == null || qty.signum() == 0) fail(e, "INVALID_QUANTITY", "Adjustment quantity must be non-zero");
            if (qty.signum() > 0) {
                BigDecimal cost = money(e.grossAmount().add(e.charges()).add(e.taxes()));
                addLot(e, e.tradeDate(), LotOrigin.ADJUSTMENT, qty, cost, toBase(cost, e));
            } else {
                // Units removed: any value received is gross amount; the difference vs cost is realized.
                BigDecimal proceeds = money(e.grossAmount());
                consume(e, qty.negate(), proceeds, toBase(proceeds, e), true);
            }
        }

        // ---- helpers ------------------------------------------------------------------------

        private void addLot(LedgerEntry e, LocalDate acquiredOn, LotOrigin origin, BigDecimal qty, BigDecimal cost, BigDecimal costBase) {
            lots.add(new Lot(lots.size() + 1, e.transactionId(), acquiredOn, origin, FinancialMath.qty(qty), cost, costBase));
            if (firstAcquired == null || acquiredOn.isBefore(firstAcquired)) firstAcquired = acquiredOn;
        }

        private List<Lot> fifoOpenLots() {
            return lots.stream().filter(Lot::isOpen)
                    .sorted(Comparator.comparing(Lot::acquiredOn).thenComparingInt(Lot::sequence))
                    .toList();
        }

        private BigDecimal held() {
            return lots.stream().map(Lot::remainingQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        private static BigDecimal toBase(BigDecimal amount, LedgerEntry e) {
            return money(amount.multiply(e.fxRate(), FinancialMath.MC));
        }

        private static BigDecimal requirePositive(LedgerEntry e, BigDecimal v, String field) {
            if (v == null || v.signum() <= 0) fail(e, "INVALID_" + field.toUpperCase(), field + " must be positive for " + e.type());
            return v;
        }

        private static void fail(LedgerEntry e, String code, String message) {
            throw new LedgerReplayException(e.transactionId(), code, "Transaction " + e.transactionId() + ": " + message);
        }

        PositionState result() {
            return new PositionState(lots, disposals, carriedOut, income, incomeBase, taxesWithheldBase,
                    expensedBase, investedBase, count, firstAcquired, lastTxn);
        }
    }
}
