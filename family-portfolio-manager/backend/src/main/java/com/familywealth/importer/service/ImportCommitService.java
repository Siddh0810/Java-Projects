package com.familywealth.importer.service;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.ApiException;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.holdings.service.HoldingsCalculationService;
import com.familywealth.holdings.service.PositionKey;
import com.familywealth.importer.entity.ImportError;
import com.familywealth.importer.entity.ImportJob;
import com.familywealth.importer.entity.ImportRecord;
import com.familywealth.importer.parse.ImportPreset;
import com.familywealth.importer.parse.NormalizedRow;
import com.familywealth.importer.repository.ImportErrorRepository;
import com.familywealth.importer.repository.ImportJobRepository;
import com.familywealth.importer.repository.ImportRecordRepository;
import com.familywealth.transaction.domain.TransactionSource;
import com.familywealth.transaction.dto.TransactionDtos.PostingResult;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import com.familywealth.transaction.service.PostingContext;
import com.familywealth.transaction.service.TransactionProcessingService;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;

/**
 * Posts a reviewed import to the ledger, and undoes it.
 * <p>
 * A commit is all-or-nothing: every importable row is posted through
 * {@link TransactionProcessingService#post} (the same path as manual entry) inside one database
 * transaction. If any row is rejected, nothing is imported, that row is marked invalid with the
 * reason, and the import stays open for review.
 */
@Service
public class ImportCommitService {
    private final ImportStagingService staging;
    private final ImportJobRepository jobs;
    private final ImportRecordRepository records;
    private final ImportErrorRepository errors;
    private final LedgerTransactionRepository ledger;
    private final TransactionProcessingService processing;
    private final HoldingsCalculationService holdings;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public ImportCommitService(ImportStagingService staging, ImportJobRepository jobs, ImportRecordRepository records,
                               ImportErrorRepository errors, LedgerTransactionRepository ledger, TransactionProcessingService processing,
                               HoldingsCalculationService holdings, AuditService audit, PlatformTransactionManager txManager) {
        this.staging = staging;
        this.jobs = jobs;
        this.records = records;
        this.errors = errors;
        this.ledger = ledger;
        this.processing = processing;
        this.holdings = holdings;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** Thrown inside the commit transaction to roll it back while remembering which row failed. */
    private static final class RowFailure extends RuntimeException {
        final Long recordId;
        final int rowNumber;
        final String code;

        RowFailure(ImportRecord r, String code, String message) {
            super(message);
            this.recordId = r.getId();
            this.rowNumber = r.getRowNumber();
            this.code = code;
        }
    }

    public ImportJob commit(Long jobId) {
        try {
            ImportJob done = tx.execute(status -> doCommit(jobId));
            notifyDone(done);
            return done;
        } catch (RowFailure f) {
            tx.executeWithoutResult(status -> {
                ImportRecord r = records.findById(f.recordId).orElseThrow();
                r.setStatus(ImportRecord.Status.INVALID);
                r.setUserDecision(null);
                errors.save(new ImportError(r.getId(), null, f.code, f.getMessage()));
                ImportJob job = jobs.findById(jobId).orElseThrow();
                job.setFailedRecords(job.getFailedRecords() + 1);
                job.setValidRecords(Math.max(0, job.getValidRecords() - 1));
                job.setErrorSummary("Line " + f.rowNumber + " was rejected: " + f.getMessage());
            });
            throw new BusinessRuleException("IMPORT_ROW_REJECTED", "Nothing was imported. Line " + f.rowNumber + " was rejected: "
                    + f.getMessage() + " It is now marked invalid; review the remaining rows and confirm again.");
        }
    }

    /** "Import finished" for the person who confirmed it (a notification problem never undoes the import). */
    private void notifyDone(ImportJob job) {
        Long user = com.familywealth.auth.security.CurrentUser.idOrNull();
        if (job == null || user == null || notifications == null) return;
        try {
            notifications.notify(user, com.familywealth.notification.NotificationType.IMPORT_COMPLETED,
                    "Import confirmed: " + job.getImportedRecords() + " transaction(s) posted",
                    "Import #" + job.getId() + ": " + job.getImportedRecords() + " posted, " + job.getDuplicateRecords() + " duplicate(s) skipped, "
                            + job.getFailedRecords() + " invalid. Holdings and daily values are updated from these transactions.",
                    "/imports/" + job.getId(), "import:" + job.getId());
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(ImportCommitService.class).warn("Import-finished notification failed for job {}", job.getId(), e);
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNotifications(com.familywealth.notification.NotificationService notifications) { this.notifications = notifications; }

    private com.familywealth.notification.NotificationService notifications;

    private ImportJob doCommit(Long jobId) {
        staging.loadEditable(jobId);
        ImportJob job = jobs.findForUpdate(jobId).orElseThrow();
        if (job.getJobKind() != ImportPreset.Kind.TRANSACTIONS) {
            throw new BusinessRuleException("NOT_A_TRANSACTION_IMPORT", "Holdings statements are for reconciliation only and are never posted to the ledger");
        }
        if (job.getStatus() != ImportJob.Status.READY) {
            throw new BusinessRuleException("JOB_NOT_READY", "This import is " + job.getStatus() + " and cannot be confirmed");
        }
        List<ImportRecord> all = records.findByImportJobIdOrderByRowNumberAsc(jobId);
        long pending = all.stream().filter(r -> r.getStatus() == ImportRecord.Status.POSSIBLE_DUPLICATE && r.getUserDecision() == null).count();
        if (pending > 0) {
            throw new BusinessRuleException("DUPLICATE_DECISIONS_PENDING", pending + " possible duplicate row(s) need a decision (import or skip) first");
        }
        Map<Long, NormalizedRow> rows = new HashMap<>();
        List<ImportRecord> toPost = new ArrayList<>();
        for (ImportRecord r : all) {
            if (!r.importable()) continue;
            rows.put(r.getId(), staging.read(r.getNormalizedData(), new TypeReference<NormalizedRow>() {}));
            toPost.add(r);
        }
        if (toPost.isEmpty()) throw new BusinessRuleException("NOTHING_TO_IMPORT", "There are no importable rows");
        // Post in date order so each position is built forward; same-day rows keep file order.
        // Same order as the ledger replays (and the preview simulated): date, then same-day priority
        // (corporate actions, acquisitions, then disposals), then file order. Posting a same-day sale
        // before its purchase would otherwise be rejected even though the day as a whole is valid.
        toPost.sort(Comparator.comparing(ImportRecord::getTradeDate)
                .thenComparingInt(r -> rows.get(r.getId()).type() == null ? 9 : rows.get(r.getId()).type().sameDayPriority())
                .thenComparingInt(ImportRecord::getRowNumber));

        Set<PositionKey> keys = new HashSet<>();
        for (ImportRecord r : toPost) {
            if (r.getInstrumentId() != null) keys.add(new PositionKey(r.getFamilyMemberId(), r.getAccountId(), r.getInstrumentId()));
        }
        holdings.lock(keys);

        TransactionSource source = switch (job.getPreset()) {
            case ZERODHA_TRADEBOOK, NUVAMA_PNL, GROWW_PNL -> TransactionSource.IMPORT_BROKER;
            default -> job.getFileFormat() == ImportPreset.FileFormat.CSV ? TransactionSource.IMPORT_CSV : TransactionSource.IMPORT_EXCEL;
        };
        for (ImportRecord r : toPost) {
            NormalizedRow n = rows.get(r.getId());
            if (n.externalReference() != null && !ledger.findActiveByAccountAndExternalRef(n.accountId(), n.externalReference()).isEmpty()) {
                throw new RowFailure(r, "ALREADY_IMPORTED", "Reference '" + n.externalReference() + "' was added to the ledger after this file was checked.");
            }
            PostingResult result;
            try {
                result = processing.post(n.toRequest(), new PostingContext(source, "import-record-" + r.getId(), r.getId()));
            } catch (ApiException e) {
                // The ledger id in "Transaction N: ..." belongs to a row this rollback removes; it means nothing to the user.
                throw new RowFailure(r, e.getCode(), e.getMessage().replaceFirst("^Transaction \\d+: ", ""));
            }
            r.setStatus(ImportRecord.Status.IMPORTED);
            r.setLedgerTransactionId(result.transaction().id());
        }
        int invalid = (int) all.stream().filter(r -> r.getStatus() == ImportRecord.Status.INVALID).count();
        job.setImportedRecords(toPost.size());
        job.setStatus(invalid > 0 ? ImportJob.Status.COMPLETED_WITH_ERRORS : ImportJob.Status.COMPLETED);
        job.setErrorSummary(invalid > 0 ? invalid + " row(s) had errors and were not imported" : null);
        job.setConfirmedBy(CurrentUser.idOrNull());
        job.setConfirmedAt(Instant.now());
        job.setCompletedAt(Instant.now());
        audit.record("IMPORT_JOB", jobId, "COMMIT", null,
                Map.of("imported", toPost.size(), "invalid", invalid, "source", source.name()), null);
        return job;
    }

    /**
     * Undoes a completed import by reversing (never deleting) every transaction it created that is
     * still active, newest first, through the processing service. If a later manual transaction
     * depends on an imported one (e.g. a sale of imported shares), the undo is rejected as a whole.
     */
    public ImportJob reverse(Long jobId, String reason) {
        return tx.execute(status -> {
            staging.loadEditable(jobId);
            ImportJob job = jobs.findForUpdate(jobId).orElseThrow();
            if (job.getStatus() != ImportJob.Status.COMPLETED && job.getStatus() != ImportJob.Status.COMPLETED_WITH_ERRORS) {
                throw new BusinessRuleException("JOB_NOT_COMPLETED", "Only a completed import can be undone");
            }
            List<LedgerTransaction> active = new ArrayList<>(ledger.findActiveByImportJob(jobId));
            active.sort(Comparator.comparing(LedgerTransaction::getTradeDate).thenComparing(LedgerTransaction::getId).reversed());
            String note = "Import #" + jobId + " undone: " + reason;
            for (LedgerTransaction t : active) {
                processing.reverse(t.getId(), note);
            }
            for (ImportRecord r : records.findByImportJobIdOrderByRowNumberAsc(jobId)) {
                if (r.getStatus() == ImportRecord.Status.IMPORTED) r.setStatus(ImportRecord.Status.REVERSED);
            }
            job.setStatus(ImportJob.Status.REVERSED);
            job.setErrorSummary(note.length() > 500 ? note.substring(0, 500) : note);
            audit.record("IMPORT_JOB", jobId, "REVERSE", null, Map.of("reversedTransactions", active.size()), reason);
            return job;
        });
    }
}
