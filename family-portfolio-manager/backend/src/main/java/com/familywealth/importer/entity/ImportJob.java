package com.familywealth.importer.entity;

import com.familywealth.common.entity.Auditable;
import com.familywealth.importer.parse.ImportPreset;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "import_jobs")
public class ImportJob extends Auditable {

    public enum Status {
        /** Columns could not be matched automatically; the user must confirm the mapping. */
        NEEDS_MAPPING,
        /** Parsed and validated; waiting for the user to review and confirm. */
        READY,
        COMPLETED,
        COMPLETED_WITH_ERRORS,
        /** Holdings statement compared with the ledger. */
        RECONCILED,
        CANCELLED,
        /** The file could not be read at all. */
        FAILED,
        /** Every imported transaction was later reversed. */
        REVERSED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "source_code", nullable = false)
    private String sourceCode;
    @Enumerated(EnumType.STRING)
    @Column(name = "job_kind", nullable = false)
    private ImportPreset.Kind jobKind;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ImportPreset preset;
    @Enumerated(EnumType.STRING)
    @Column(name = "file_format")
    private ImportPreset.FileFormat fileFormat;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;
    @Column(name = "default_member_id")
    private Long defaultMemberId;
    @Column(name = "default_account_id")
    private Long defaultAccountId;
    @Column(name = "total_records")
    private int totalRecords;
    @Column(name = "valid_records")
    private int validRecords;
    @Column(name = "imported_records")
    private int importedRecords;
    @Column(name = "duplicate_records")
    private int duplicateRecords;
    @Column(name = "failed_records")
    private int failedRecords;
    @Column(name = "warning_count")
    private int warningCount;
    @Column(name = "error_summary")
    private String errorSummary;
    @JdbcTypeCode(SqlTypes.JSON)
    private String options;
    @JdbcTypeCode(SqlTypes.JSON)
    private String headers;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "column_mapping")
    private String columnMapping;
    @JdbcTypeCode(SqlTypes.JSON)
    private String notices;
    @Column(name = "statement_date")
    private LocalDate statementDate;
    @Column(name = "confirmed_by")
    private Long confirmedBy;
    @Column(name = "confirmed_at")
    private Instant confirmedAt;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Column(name = "created_by")
    private Long createdBy;

    public Long getId() { return id; }
    public String getSourceCode() { return sourceCode; }
    public void setSourceCode(String sourceCode) { this.sourceCode = sourceCode; }
    public ImportPreset.Kind getJobKind() { return jobKind; }
    public void setJobKind(ImportPreset.Kind jobKind) { this.jobKind = jobKind; }
    public ImportPreset getPreset() { return preset; }
    public void setPreset(ImportPreset preset) { this.preset = preset; }
    public ImportPreset.FileFormat getFileFormat() { return fileFormat; }
    public void setFileFormat(ImportPreset.FileFormat fileFormat) { this.fileFormat = fileFormat; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Long getDefaultMemberId() { return defaultMemberId; }
    public void setDefaultMemberId(Long defaultMemberId) { this.defaultMemberId = defaultMemberId; }
    public Long getDefaultAccountId() { return defaultAccountId; }
    public void setDefaultAccountId(Long defaultAccountId) { this.defaultAccountId = defaultAccountId; }
    public int getTotalRecords() { return totalRecords; }
    public void setTotalRecords(int totalRecords) { this.totalRecords = totalRecords; }
    public int getValidRecords() { return validRecords; }
    public void setValidRecords(int validRecords) { this.validRecords = validRecords; }
    public int getImportedRecords() { return importedRecords; }
    public void setImportedRecords(int importedRecords) { this.importedRecords = importedRecords; }
    public int getDuplicateRecords() { return duplicateRecords; }
    public void setDuplicateRecords(int duplicateRecords) { this.duplicateRecords = duplicateRecords; }
    public int getFailedRecords() { return failedRecords; }
    public void setFailedRecords(int failedRecords) { this.failedRecords = failedRecords; }
    public int getWarningCount() { return warningCount; }
    public void setWarningCount(int warningCount) { this.warningCount = warningCount; }
    public String getErrorSummary() { return errorSummary; }
    public void setErrorSummary(String errorSummary) {
        this.errorSummary = errorSummary == null || errorSummary.length() <= 2000 ? errorSummary : errorSummary.substring(0, 2000);
    }
    public String getOptions() { return options; }
    public void setOptions(String options) { this.options = options; }
    public String getHeaders() { return headers; }
    public void setHeaders(String headers) { this.headers = headers; }
    public String getColumnMapping() { return columnMapping; }
    public void setColumnMapping(String columnMapping) { this.columnMapping = columnMapping; }
    public String getNotices() { return notices; }
    public void setNotices(String notices) { this.notices = notices; }
    public LocalDate getStatementDate() { return statementDate; }
    public void setStatementDate(LocalDate statementDate) { this.statementDate = statementDate; }
    public Long getConfirmedBy() { return confirmedBy; }
    public void setConfirmedBy(Long confirmedBy) { this.confirmedBy = confirmedBy; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(Instant confirmedAt) { this.confirmedAt = confirmedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
}
