package com.familywealth.holdings.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "acquisition_lots")
public class AcquisitionLotEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "holding_id", nullable = false)
    private Long holdingId;
    @Column(name = "source_transaction_id", nullable = false)
    private Long sourceTransactionId;
    @Column(name = "lot_sequence", nullable = false)
    private int lotSequence;
    @Column(name = "acquired_on", nullable = false)
    private LocalDate acquiredOn;
    @Column(name = "original_quantity")
    private BigDecimal originalQuantity;
    @Column(name = "remaining_quantity")
    private BigDecimal remainingQuantity;
    @Column(name = "original_cost")
    private BigDecimal originalCost;
    @Column(name = "remaining_cost")
    private BigDecimal remainingCost;
    @Column(name = "remaining_cost_base")
    private BigDecimal remainingCostBase;
    private String origin;

    protected AcquisitionLotEntity() {}

    public AcquisitionLotEntity(Long holdingId, Long sourceTransactionId, int lotSequence, LocalDate acquiredOn,
                                BigDecimal originalQuantity, BigDecimal remainingQuantity, BigDecimal originalCost,
                                BigDecimal remainingCost, BigDecimal remainingCostBase, String origin) {
        this.holdingId = holdingId;
        this.sourceTransactionId = sourceTransactionId;
        this.lotSequence = lotSequence;
        this.acquiredOn = acquiredOn;
        this.originalQuantity = originalQuantity;
        this.remainingQuantity = remainingQuantity;
        this.originalCost = originalCost;
        this.remainingCost = remainingCost;
        this.remainingCostBase = remainingCostBase;
        this.origin = origin;
    }

    public Long getId() { return id; }
    public Long getHoldingId() { return holdingId; }
    public Long getSourceTransactionId() { return sourceTransactionId; }
    public int getLotSequence() { return lotSequence; }
    public LocalDate getAcquiredOn() { return acquiredOn; }
    public BigDecimal getOriginalQuantity() { return originalQuantity; }
    public BigDecimal getRemainingQuantity() { return remainingQuantity; }
    public BigDecimal getOriginalCost() { return originalCost; }
    public BigDecimal getRemainingCost() { return remainingCost; }
    public BigDecimal getRemainingCostBase() { return remainingCostBase; }
    public String getOrigin() { return origin; }
}
