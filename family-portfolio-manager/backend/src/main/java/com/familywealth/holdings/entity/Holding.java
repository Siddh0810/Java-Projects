package com.familywealth.holdings.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** Derived projection of the ledger for one position. Rebuilt, never edited directly. */
@Entity
@Table(name = "holdings")
public class Holding {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "family_member_id", nullable = false)
    private Long familyMemberId;
    @Column(name = "account_id", nullable = false)
    private Long accountId;
    @Column(name = "instrument_id", nullable = false)
    private Long instrumentId;
    private BigDecimal quantity;
    @Column(name = "cost_basis")
    private BigDecimal costBasis;
    @Column(name = "cost_basis_base")
    private BigDecimal costBasisBase;
    @Column(name = "average_cost")
    private BigDecimal averageCost;
    @Column(name = "realized_pnl")
    private BigDecimal realizedPnl;
    @Column(name = "realized_pnl_base")
    private BigDecimal realizedPnlBase;
    private BigDecimal income;
    @Column(name = "income_base")
    private BigDecimal incomeBase;
    @Column(name = "taxes_withheld_base")
    private BigDecimal taxesWithheldBase;
    @Column(name = "expensed_charges_base")
    private BigDecimal expensedChargesBase;
    @Column(name = "total_invested_base")
    private BigDecimal totalInvestedBase;
    @Column(name = "first_acquired_on")
    private LocalDate firstAcquiredOn;
    @Column(name = "last_transaction_on")
    private LocalDate lastTransactionOn;
    @Column(name = "transaction_count")
    private int transactionCount;
    @Column(name = "rebuilt_at")
    private Instant rebuiltAt;

    protected Holding() {}

    public Holding(Long memberId, Long accountId, Long instrumentId) {
        this.familyMemberId = memberId;
        this.accountId = accountId;
        this.instrumentId = instrumentId;
    }

    public Long getId() { return id; }
    public Long getFamilyMemberId() { return familyMemberId; }
    public Long getAccountId() { return accountId; }
    public Long getInstrumentId() { return instrumentId; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getCostBasis() { return costBasis; }
    public BigDecimal getCostBasisBase() { return costBasisBase; }
    public BigDecimal getAverageCost() { return averageCost; }
    public BigDecimal getRealizedPnl() { return realizedPnl; }
    public BigDecimal getRealizedPnlBase() { return realizedPnlBase; }
    public BigDecimal getIncome() { return income; }
    public BigDecimal getIncomeBase() { return incomeBase; }
    public BigDecimal getTaxesWithheldBase() { return taxesWithheldBase; }
    public BigDecimal getExpensedChargesBase() { return expensedChargesBase; }
    public BigDecimal getTotalInvestedBase() { return totalInvestedBase; }
    public LocalDate getFirstAcquiredOn() { return firstAcquiredOn; }
    public LocalDate getLastTransactionOn() { return lastTransactionOn; }
    public int getTransactionCount() { return transactionCount; }
    public Instant getRebuiltAt() { return rebuiltAt; }

    public void applyProjection(BigDecimal quantity, BigDecimal costBasis, BigDecimal costBasisBase, BigDecimal averageCost,
                                BigDecimal realizedPnl, BigDecimal realizedPnlBase, BigDecimal income, BigDecimal incomeBase,
                                BigDecimal taxesWithheldBase, BigDecimal expensedChargesBase, BigDecimal totalInvestedBase,
                                LocalDate firstAcquiredOn, LocalDate lastTransactionOn, int transactionCount) {
        this.quantity = quantity;
        this.costBasis = costBasis;
        this.costBasisBase = costBasisBase;
        this.averageCost = averageCost;
        this.realizedPnl = realizedPnl;
        this.realizedPnlBase = realizedPnlBase;
        this.income = income;
        this.incomeBase = incomeBase;
        this.taxesWithheldBase = taxesWithheldBase;
        this.expensedChargesBase = expensedChargesBase;
        this.totalInvestedBase = totalInvestedBase;
        this.firstAcquiredOn = firstAcquiredOn;
        this.lastTransactionOn = lastTransactionOn;
        this.transactionCount = transactionCount;
        this.rebuiltAt = Instant.now();
    }
}
