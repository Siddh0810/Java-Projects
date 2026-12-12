package com.familywealth.importer.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;

/** One data row of an uploaded file, kept with its raw cells for traceability. */
@Entity
@Table(name = "import_records")
public class ImportRecord {

    public enum Status {
        VALID,
        /** Importable, but the user should read the warnings. */
        WARNING,
        INVALID,
        /** Same external reference already in the ledger (or earlier in this file): never imported. */
        DUPLICATE,
        /** Looks like an existing ledger entry; the user must choose import or skip. */
        POSSIBLE_DUPLICATE,
        SKIPPED,
        IMPORTED,
        /** Imported, then reversed by undoing the import. */
        REVERSED,
        /** Holdings statement row (reconciliation only). */
        STATEMENT_ROW
    }

    public enum Decision { IMPORT, SKIP }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "import_job_id", nullable = false)
    private Long importJobId;
    @Column(name = "row_number", nullable = false)
    private int rowNumber;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_data", nullable = false)
    private String rawData;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "normalized_data")
    private String normalizedData;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;
    @Enumerated(EnumType.STRING)
    @Column(name = "user_decision")
    private Decision userDecision;
    @Column(name = "ledger_transaction_id")
    private Long ledgerTransactionId;
    @Column(name = "family_member_id")
    private Long familyMemberId;
    @Column(name = "account_id")
    private Long accountId;
    @Column(name = "instrument_id")
    private Long instrumentId;
    @Column(name = "trade_date")
    private LocalDate tradeDate;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() { createdAt = updatedAt = Instant.now(); }

    @PreUpdate
    void onUpdate() { updatedAt = Instant.now(); }

    public boolean importable() {
        return status == Status.VALID || status == Status.WARNING
                || (status == Status.POSSIBLE_DUPLICATE && userDecision == Decision.IMPORT);
    }

    public Long getId() { return id; }
    public Long getImportJobId() { return importJobId; }
    public void setImportJobId(Long importJobId) { this.importJobId = importJobId; }
    public int getRowNumber() { return rowNumber; }
    public void setRowNumber(int rowNumber) { this.rowNumber = rowNumber; }
    public String getRawData() { return rawData; }
    public void setRawData(String rawData) { this.rawData = rawData; }
    public String getNormalizedData() { return normalizedData; }
    public void setNormalizedData(String normalizedData) { this.normalizedData = normalizedData; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Decision getUserDecision() { return userDecision; }
    public void setUserDecision(Decision userDecision) { this.userDecision = userDecision; }
    public Long getLedgerTransactionId() { return ledgerTransactionId; }
    public void setLedgerTransactionId(Long ledgerTransactionId) { this.ledgerTransactionId = ledgerTransactionId; }
    public Long getFamilyMemberId() { return familyMemberId; }
    public void setFamilyMemberId(Long familyMemberId) { this.familyMemberId = familyMemberId; }
    public Long getAccountId() { return accountId; }
    public void setAccountId(Long accountId) { this.accountId = accountId; }
    public Long getInstrumentId() { return instrumentId; }
    public void setInstrumentId(Long instrumentId) { this.instrumentId = instrumentId; }
    public LocalDate getTradeDate() { return tradeDate; }
    public void setTradeDate(LocalDate tradeDate) { this.tradeDate = tradeDate; }
}
