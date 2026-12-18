package com.familywealth.importer.dto;

import com.familywealth.importer.entity.ImportDuplicateCandidate;
import com.familywealth.importer.entity.ImportJob;
import com.familywealth.importer.entity.ImportMapping;
import com.familywealth.importer.entity.ImportReconciliationResult;
import com.familywealth.importer.entity.ImportRecord;
import com.familywealth.importer.parse.ImportField;
import com.familywealth.importer.parse.ImportPreset;
import com.familywealth.importer.parse.NormalizedRow;
import com.familywealth.transaction.domain.TransactionType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public final class ImportDtos {
    private ImportDtos() {}

    public record UploadRequest(
            @NotNull ImportPreset preset,
            Long defaultMemberId,
            Long defaultAccountId,
            @Size(max = 40) @Pattern(regexp = "^[dMyu/.\\- ]*$", message = "Use letters d, M, y and separators, e.g. dd/MM/yyyy") String dateFormat,
            @Size(max = 10) String defaultExchange,
            @Size(max = 100) String sheetName,
            LocalDate statementDate,
            /** Opens a password-protected PDF statement once; never stored or logged. */
            @Size(max = 100) String pdfPassword) {
        @Override public String toString() { return "UploadRequest[preset=" + preset + ", pdfPassword=" + (pdfPassword == null ? "none" : "***") + "]"; }
    }

    /** Change how an uploaded file is read and validate it again. Null fields keep their current value. */
    public record ReconfigureRequest(
            Map<ImportField, String> columns,
            Long defaultMemberId,
            Long defaultAccountId,
            @Size(max = 40) @Pattern(regexp = "^[dMyu/.\\- ]*$", message = "Use letters d, M, y and separators, e.g. dd/MM/yyyy") String dateFormat,
            @Size(max = 10) String defaultExchange,
            @Size(max = 100) String sheetName,
            LocalDate statementDate) {}

    public record DecisionRequest(@NotNull ImportRecord.Decision decision) {}

    public record BulkDecisionRequest(@NotNull ImportRecord.Decision decision, @NotNull List<Long> recordIds) {}

    public record ReverseImportRequest(@NotBlank @Size(max = 400) String reason) {}

    public record AcknowledgeRequest(@NotBlank @Size(max = 500) String note) {}

    public record ValueMappingRequest(
            @NotNull ImportMapping.Type type,
            @NotBlank @Size(max = 250) String sourceValue,
            Long targetId,
            TransactionType targetType,
            /** Source the mapping applies to; defaults to the job's source. */
            @Size(max = 40) String sourceCode) {}

    public record ValueMappingView(Long id, String sourceCode, ImportMapping.Type type, String sourceValue, Long targetId,
                                   String targetValue, String targetLabel, Instant createdAt) {
        public static ValueMappingView of(ImportMapping m, String label) {
            return new ValueMappingView(m.getId(), m.getSourceCode(), m.getMappingType(), m.getSourceValue(), m.getTargetId(),
                    m.getTargetValue(), label, m.getCreatedAt());
        }
    }

    public record FieldInfo(ImportField field, String templateHeader, boolean required) {}

    public record JobView(
            Long id, String sourceCode, ImportPreset.Kind kind, ImportPreset preset, ImportPreset.FileFormat fileFormat,
            ImportJob.Status status, String fileName, Long fileSize, Long defaultMemberId, Long defaultAccountId,
            int totalRecords, int validRecords, int importedRecords, int duplicateRecords, int failedRecords, int warningCount,
            Map<ImportRecord.Status, Long> statusCounts, int pendingDecisions, String errorSummary, List<String> notices,
            List<String> headers, Map<ImportField, String> columnMapping, List<FieldInfo> fields,
            String dateFormat, String defaultExchange, String sheetName, List<String> sheetNames, LocalDate statementDate,
            Long createdBy, Instant createdAt, Instant confirmedAt, Instant completedAt, boolean canCommit, boolean canReverse) {}

    public record IssueView(String field, String code, String message) {}

    public record DuplicateView(Long ledgerTransactionId, ImportDuplicateCandidate.MatchType matchType, BigDecimal score,
                                LocalDate tradeDate, TransactionType type, BigDecimal quantity, BigDecimal grossAmount,
                                String externalReference, String source) {}

    public record RecordView(Long id, int rowNumber, ImportRecord.Status status, ImportRecord.Decision decision,
                             Map<String, String> raw, NormalizedRow normalized, List<IssueView> errors, List<IssueView> warnings,
                             List<DuplicateView> duplicates, Long ledgerTransactionId) {}

    public record ReconciliationView(Long id, Long familyMemberId, String memberName, Long accountId, String accountName,
                                     Long instrumentId, String instrumentLabel, Integer rowNumber,
                                     BigDecimal statementQuantity, BigDecimal ledgerQuantity, BigDecimal difference,
                                     BigDecimal statementAvgCost, BigDecimal ledgerAvgCost, BigDecimal statementValue,
                                     ImportReconciliationResult.Status status, String resolutionNote, Instant acknowledgedAt) {}

    public record SourceView(String code, String description, boolean enabled) {}
}
