package com.familywealth.importer.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Statement quantity vs ledger quantity for one position. Purely informational: a mismatch is
 * shown to the user and never changes the ledger.
 */
@Entity
@Table(name = "import_reconciliation_results")
public class ImportReconciliationResult {
    public enum Status { MATCHED, QUANTITY_MISMATCH, MISSING_IN_LEDGER, MISSING_IN_STATEMENT, UNRESOLVED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "import_job_id", nullable = false)
    private Long importJobId;
    @Column(name = "family_member_id")
    private Long familyMemberId;
    @Column(name = "account_id")
    private Long accountId;
    @Column(name = "instrument_id")
    private Long instrumentId;
    @Column(name = "row_number")
    private Integer rowNumber;
    @Column(name = "instrument_label")
    private String instrumentLabel;
    @Column(name = "statement_quantity")
    private BigDecimal statementQuantity;
    @Column(name = "ledger_quantity")
    private BigDecimal ledgerQuantity;
    private BigDecimal difference;
    @Column(name = "statement_value")
    private BigDecimal statementValue;
    @Column(name = "statement_avg_cost")
    private BigDecimal statementAvgCost;
    @Column(name = "ledger_avg_cost")
    private BigDecimal ledgerAvgCost;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;
    @Column(name = "resolution_note")
    private String resolutionNote;
    @Column(name = "resolved_by")
    private Long resolvedBy;
    @Column(name = "resolved_at")
    private Instant resolvedAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected ImportReconciliationResult() {}

    public ImportReconciliationResult(Long jobId, Long memberId, Long accountId, Long instrumentId, Integer rowNumber, String label,
                                      BigDecimal statementQty, BigDecimal ledgerQty, BigDecimal statementValue,
                                      BigDecimal statementAvgCost, BigDecimal ledgerAvgCost, Status status) {
        this.importJobId = jobId;
        this.familyMemberId = memberId;
        this.accountId = accountId;
        this.instrumentId = instrumentId;
        this.rowNumber = rowNumber;
        this.instrumentLabel = label == null || label.length() <= 250 ? label : label.substring(0, 250);
        this.statementQuantity = statementQty;
        this.ledgerQuantity = ledgerQty;
        this.difference = statementQty != null && ledgerQty != null ? statementQty.subtract(ledgerQty) : null;
        this.statementValue = statementValue;
        this.statementAvgCost = statementAvgCost;
        this.ledgerAvgCost = ledgerAvgCost;
        this.status = status;
    }

    public void acknowledge(String note, Long userId) {
        this.resolutionNote = note;
        this.resolvedBy = userId;
        this.resolvedAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getImportJobId() { return importJobId; }
    public Long getFamilyMemberId() { return familyMemberId; }
    public Long getAccountId() { return accountId; }
    public Long getInstrumentId() { return instrumentId; }
    public Integer getRowNumber() { return rowNumber; }
    public String getInstrumentLabel() { return instrumentLabel; }
    public BigDecimal getStatementQuantity() { return statementQuantity; }
    public BigDecimal getLedgerQuantity() { return ledgerQuantity; }
    public BigDecimal getDifference() { return difference; }
    public BigDecimal getStatementValue() { return statementValue; }
    public BigDecimal getStatementAvgCost() { return statementAvgCost; }
    public BigDecimal getLedgerAvgCost() { return ledgerAvgCost; }
    public Status getStatus() { return status; }
    public String getResolutionNote() { return resolutionNote; }
    public Instant getResolvedAt() { return resolvedAt; }
}
