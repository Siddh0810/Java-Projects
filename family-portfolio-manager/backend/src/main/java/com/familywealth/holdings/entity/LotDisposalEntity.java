package com.familywealth.holdings.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "lot_disposals")
public class LotDisposalEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "holding_id", nullable = false)
    private Long holdingId;
    @Column(name = "lot_id", nullable = false)
    private Long lotId;
    @Column(name = "disposal_transaction_id", nullable = false)
    private Long disposalTransactionId;
    @Column(name = "acquired_on")
    private LocalDate acquiredOn;
    @Column(name = "disposed_on")
    private LocalDate disposedOn;
    private BigDecimal quantity;
    private BigDecimal cost;
    private BigDecimal proceeds;
    @Column(name = "realized_pnl")
    private BigDecimal realizedPnl;
    @Column(name = "cost_base")
    private BigDecimal costBase;
    @Column(name = "proceeds_base")
    private BigDecimal proceedsBase;
    @Column(name = "realized_pnl_base")
    private BigDecimal realizedPnlBase;
    @Column(name = "holding_period_days")
    private int holdingPeriodDays;

    protected LotDisposalEntity() {}

    public LotDisposalEntity(Long holdingId, Long lotId, Long disposalTransactionId, LocalDate acquiredOn, LocalDate disposedOn,
                             BigDecimal quantity, BigDecimal cost, BigDecimal proceeds, BigDecimal realizedPnl,
                             BigDecimal costBase, BigDecimal proceedsBase, BigDecimal realizedPnlBase, int holdingPeriodDays) {
        this.holdingId = holdingId;
        this.lotId = lotId;
        this.disposalTransactionId = disposalTransactionId;
        this.acquiredOn = acquiredOn;
        this.disposedOn = disposedOn;
        this.quantity = quantity;
        this.cost = cost;
        this.proceeds = proceeds;
        this.realizedPnl = realizedPnl;
        this.costBase = costBase;
        this.proceedsBase = proceedsBase;
        this.realizedPnlBase = realizedPnlBase;
        this.holdingPeriodDays = holdingPeriodDays;
    }

    public Long getId() { return id; }
    public Long getHoldingId() { return holdingId; }
    public Long getLotId() { return lotId; }
    public Long getDisposalTransactionId() { return disposalTransactionId; }
    public LocalDate getAcquiredOn() { return acquiredOn; }
    public LocalDate getDisposedOn() { return disposedOn; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getCost() { return cost; }
    public BigDecimal getProceeds() { return proceeds; }
    public BigDecimal getRealizedPnl() { return realizedPnl; }
    public BigDecimal getCostBase() { return costBase; }
    public BigDecimal getProceedsBase() { return proceedsBase; }
    public BigDecimal getRealizedPnlBase() { return realizedPnlBase; }
    public int getHoldingPeriodDays() { return holdingPeriodDays; }
}
