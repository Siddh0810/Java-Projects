package com.familywealth.holdings.engine;

import com.familywealth.common.money.FinancialMath;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Result of replaying a position's full ledger. Everything here is derived; nothing is stored
 * that cannot be rebuilt by replaying the same transactions.
 *
 * @param lots              every lot ever created for the position (closed lots have zero remaining)
 * @param disposals         realized lot consumptions (sales, redemptions, switches, negative adjustments)
 * @param carriedOut        lots moved out by linked OUT legs, keyed by the OUT transaction id
 * @param incomeBase        gross dividend / IDCW income in base currency (before tax withheld)
 * @param taxesWithheldBase TDS / withholding tax on income in base currency
 * @param expensedChargesBase standalone charges/fees/taxes that were expensed rather than capitalized
 * @param totalInvestedBase sum of external acquisition costs (purchases), base currency
 */
public record PositionState(
        List<Lot> lots,
        List<Disposal> disposals,
        Map<Long, List<CarriedLot>> carriedOut,
        BigDecimal income,
        BigDecimal incomeBase,
        BigDecimal taxesWithheldBase,
        BigDecimal expensedChargesBase,
        BigDecimal totalInvestedBase,
        int transactionCount,
        LocalDate firstAcquiredOn,
        LocalDate lastTransactionOn) {

    public PositionState {
        lots = Collections.unmodifiableList(lots);
        disposals = Collections.unmodifiableList(disposals);
        carriedOut = Collections.unmodifiableMap(carriedOut);
    }

    public BigDecimal quantity() {
        return lots.stream().map(Lot::remainingQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal costBasis() {
        return lots.stream().map(Lot::remainingCost).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal costBasisBase() {
        return lots.stream().map(Lot::remainingCostBase).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Average cost per unit of the open position (cost basis / quantity), or null when flat. */
    public BigDecimal averageCost() {
        BigDecimal q = quantity();
        return q.signum() == 0 ? null : FinancialMath.divide(costBasis(), q, FinancialMath.PRICE_SCALE);
    }

    public BigDecimal realizedPnl() {
        return disposals.stream().map(Disposal::realizedPnl).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal realizedPnlBase() {
        return disposals.stream().map(Disposal::realizedPnlBase).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public List<Lot> openLots() {
        return lots.stream().filter(Lot::isOpen).toList();
    }
}
