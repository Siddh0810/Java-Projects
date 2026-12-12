package com.familywealth.holdings.engine;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Mutable acquisition lot used during replay. Exposed read-only through PositionState. */
public final class Lot {
    private final int sequence;
    private final long sourceTransactionId;
    private final LocalDate acquiredOn;
    private final LotOrigin origin;
    private final BigDecimal originalQuantity;
    private final BigDecimal originalCost;
    private BigDecimal remainingQuantity;
    private BigDecimal remainingCost;
    private BigDecimal remainingCostBase;

    Lot(int sequence, long sourceTransactionId, LocalDate acquiredOn, LotOrigin origin,
        BigDecimal quantity, BigDecimal cost, BigDecimal costBase) {
        this.sequence = sequence;
        this.sourceTransactionId = sourceTransactionId;
        this.acquiredOn = acquiredOn;
        this.origin = origin;
        this.originalQuantity = quantity;
        this.originalCost = cost;
        this.remainingQuantity = quantity;
        this.remainingCost = cost;
        this.remainingCostBase = costBase;
    }

    public int sequence() { return sequence; }
    public long sourceTransactionId() { return sourceTransactionId; }
    public LocalDate acquiredOn() { return acquiredOn; }
    public LotOrigin origin() { return origin; }
    public BigDecimal originalQuantity() { return originalQuantity; }
    public BigDecimal originalCost() { return originalCost; }
    public BigDecimal remainingQuantity() { return remainingQuantity; }
    public BigDecimal remainingCost() { return remainingCost; }
    public BigDecimal remainingCostBase() { return remainingCostBase; }
    public boolean isOpen() { return remainingQuantity.signum() > 0; }

    void reduce(BigDecimal qty, BigDecimal cost, BigDecimal costBase) {
        this.remainingQuantity = remainingQuantity.subtract(qty);
        this.remainingCost = remainingCost.subtract(cost);
        this.remainingCostBase = remainingCostBase.subtract(costBase);
    }

    void reduceCostOnly(BigDecimal cost, BigDecimal costBase) {
        this.remainingCost = remainingCost.subtract(cost);
        this.remainingCostBase = remainingCostBase.subtract(costBase);
    }

    void setQuantity(BigDecimal qty) { this.remainingQuantity = qty; }
}
