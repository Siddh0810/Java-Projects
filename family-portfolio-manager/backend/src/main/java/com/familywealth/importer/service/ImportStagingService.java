package com.familywealth.importer.service;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.ApiException;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ForbiddenException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.config.AppProperties;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.holdings.engine.LedgerEntry;
import com.familywealth.holdings.engine.LedgerReplayException;
import com.familywealth.holdings.engine.PositionState;
import com.familywealth.holdings.service.HoldingsCalculationService;
import com.familywealth.holdings.service.PositionKey;
import com.familywealth.importer.dto.ImportDtos.ReconfigureRequest;
import com.familywealth.importer.dto.ImportDtos.UploadRequest;
import com.familywealth.importer.entity.*;
import com.familywealth.importer.parse.*;
import com.familywealth.importer.parse.NormalizedRow.RowIssue;
import com.familywealth.importer.repository.*;
import com.familywealth.importer.report.ReportAdapter;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.storage.FileStorage;
import com.familywealth.transaction.domain.TransactionType;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import com.familywealth.transaction.service.TransactionValidator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.*;

/**
 * Upload → parse → normalize → validate → duplicate check → position simulation. Nothing here
 * touches the ledger: the user reviews the staged rows and only {@link ImportCommitService}
 * posts them, through the same TransactionProcessingService as manual entry.
 */
@Service
public class ImportStagingService {
    /** Synthetic ids for staged rows in a simulation; above any real ledger id so same-day order matches posting order. */
    static final long SIMULATION_ID_BASE = 4_000_000_000_000_000_000L;
    private static final BigDecimal SIMILAR_AMOUNT_TOLERANCE = new BigDecimal("0.005");

    private final ImportJobRepository jobs;
    private final ImportFileRepository files;
    private final ImportRecordRepository records;
    private final ImportErrorRepository errors;
    private final ImportWarningRepository warnings;
    private final ImportDuplicateCandidateRepository duplicates;
    private final ImportMappingRepository mappings;
    private final ImportReconciliationResultRepository reconciliation;
    private final FileStorage storage;
    private final ImportFileVault vault;
    private final AccessControlService access;
    private final FamilyMemberRepository members;
    private final InvestmentAccountRepository accounts;
    private final InstrumentRepository instruments;
    private final LedgerTransactionRepository ledger;
    private final TransactionValidator validator;
    private final Validator beanValidator;
    private final HoldingsCalculationService holdings;
    private final AuditService audit;
    private final ObjectMapper json;
    private final AppProperties.Imports limits;
    private final List<ReportAdapter> reportAdapters;

    public ImportStagingService(ImportJobRepository jobs, ImportFileRepository files, ImportRecordRepository records,
                                ImportErrorRepository errors, ImportWarningRepository warnings,
                                ImportDuplicateCandidateRepository duplicates, ImportMappingRepository mappings,
                                ImportReconciliationResultRepository reconciliation, FileStorage storage, ImportFileVault vault, AccessControlService access,
                                FamilyMemberRepository members, InvestmentAccountRepository accounts, InstrumentRepository instruments,
                                LedgerTransactionRepository ledger, TransactionValidator validator, Validator beanValidator,
                                HoldingsCalculationService holdings, AuditService audit, ObjectMapper json, AppProperties props,
                                List<ReportAdapter> reportAdapters) {
        this.jobs = jobs;
        this.files = files;
        this.records = records;
        this.errors = errors;
        this.warnings = warnings;
        this.duplicates = duplicates;
        this.mappings = mappings;
        this.reconciliation = reconciliation;
        this.storage = storage;
        this.vault = vault;
        this.access = access;
        this.members = members;
        this.accounts = accounts;
        this.instruments = instruments;
        this.ledger = ledger;
        this.validator = validator;
        this.beanValidator = beanValidator;
        this.holdings = holdings;
        this.audit = audit;
        this.json = json;
        this.reportAdapters = reportAdapters;
        this.limits = props.imports() != null ? props.imports() : new AppProperties.Imports(10 * 1024 * 1024, 20_000);
    }

    // =========================================================================== upload

    @Transactional
    public ImportJob upload(MultipartFile file, UploadRequest req) {
        if (access.editableMemberIds().isEmpty() && req.preset().kind() == ImportPreset.Kind.TRANSACTIONS) {
            throw new ForbiddenException("Read-only users cannot import transactions");
        }
        if (file == null || file.isEmpty()) throw new BusinessRuleException("EMPTY_FILE", "Choose a file to upload");
        if (file.getSize() > limits.maxFileBytes()) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Files up to " + (limits.maxFileBytes() / (1024 * 1024)) + " MB are accepted");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BusinessRuleException("UNREADABLE_FILE", "The upload could not be read");
        }
        ImportPreset.FileFormat format = detectFormat(bytes);
        if (format == ImportPreset.FileFormat.PDF && req.preset() != ImportPreset.CAS_PDF) {
            throw new BusinessRuleException("PDF_NOT_SUPPORTED", "PDF files are read only as a CAMS / KFintech CAS. For other statements, "
                    + "download the CSV/Excel version from your broker or registrar, or use the import template.");
        }
        if (req.preset() == ImportPreset.CAS_PDF) {
            vault.requireEncryption("A CAS");
            if (format != ImportPreset.FileFormat.PDF) throw new BusinessRuleException("PDF_REQUIRED", "Choose the CAS PDF that CAMS or KFintech emailed you.");
            if (req.defaultMemberId() == null || req.defaultAccountId() == null) {
                throw new BusinessRuleException("CAS_DEFAULTS", "Choose whose statement this is and the mutual fund account to record it in.");
            }
            bytes = com.familywealth.importer.report.CasPdfAdapter.unlock(bytes, req.pdfPassword());     // the password is not kept
        }
        validateDefaults(req.preset(), req.defaultMemberId(), req.defaultAccountId());

        ImportJob job = new ImportJob();
        job.setPreset(req.preset());
        job.setJobKind(req.preset().kind());
        job.setFileFormat(format);
        job.setSourceCode(req.preset().sourceCode(format));
        job.setStatus(ImportJob.Status.READY);
        job.setDefaultMemberId(req.defaultMemberId());
        job.setDefaultAccountId(req.defaultAccountId());
        job.setStatementDate(req.statementDate());
        job.setOptions(write(new ImportOptions(blankToNull(req.dateFormat()), upper(req.defaultExchange()), blankToNull(req.sheetName()))));
        job.setCreatedBy(CurrentUser.idOrNull());
        jobs.saveAndFlush(job);

        String key = vault.store(job.getId(), bytes);
        files.save(new ImportFile(job.getId(), safeName(file.getOriginalFilename()), contentType(format), bytes.length, sha256(bytes), key,
                CurrentUser.idOrNull()));
        stage(job, bytes, Map.of());
        audit.record("IMPORT_JOB", job.getId(), "UPLOAD", null,
                Map.of("preset", job.getPreset(), "file", safeName(file.getOriginalFilename()), "rows", job.getTotalRecords()), null);
        return job;
    }

    @Transactional
    public ImportJob reconfigure(Long jobId, ReconfigureRequest req) {
        ImportJob job = loadEditable(jobId);
        assertStageable(job);
        Long member = req.defaultMemberId() != null ? req.defaultMemberId() : job.getDefaultMemberId();
        Long account = req.defaultAccountId() != null ? req.defaultAccountId() : job.getDefaultAccountId();
        validateDefaults(job.getPreset(), member, account);
        job.setDefaultMemberId(member);
        job.setDefaultAccountId(account);
        if (req.statementDate() != null) job.setStatementDate(req.statementDate());
        ImportOptions o = options(job);
        job.setOptions(write(new ImportOptions(
                req.dateFormat() != null ? blankToNull(req.dateFormat()) : o.dateFormat(),
                req.defaultExchange() != null ? upper(req.defaultExchange()) : o.defaultExchange(),
                req.sheetName() != null ? blankToNull(req.sheetName()) : o.sheetName())));
        if (req.columns() != null) {
            Map<ImportField, String> cols = new EnumMap<>(ImportField.class);
            req.columns().forEach((f, h) -> { if (h != null && !h.isBlank()) cols.put(f, h); });
            if (new HashSet<>(cols.values()).size() != cols.size()) {
                throw new BusinessRuleException("COLUMN_USED_TWICE", "Each file column can be mapped to only one field");
            }
            job.setColumnMapping(write(cols));
        }
        restage(job);
        return job;
    }

    /** Re-reads the stored file with the current settings (e.g. after adding instruments or mappings). */
    @Transactional
    public ImportJob revalidate(Long jobId) {
        ImportJob job = loadEditable(jobId);
        assertStageable(job);
        restage(job);
        return job;
    }

    @Transactional
    public void decide(Long jobId, Collection<Long> recordIds, ImportRecord.Decision decision) {
        ImportJob job = loadEditable(jobId);
        if (job.getStatus() != ImportJob.Status.READY) throw new BusinessRuleException("JOB_NOT_EDITABLE", "This import is " + job.getStatus());
        for (Long id : recordIds) {
            ImportRecord r = records.findById(id).filter(x -> x.getImportJobId().equals(jobId))
                    .orElseThrow(() -> new NotFoundException("Import row", id));
            switch (r.getStatus()) {
                case POSSIBLE_DUPLICATE -> r.setUserDecision(decision);
                case VALID, WARNING -> { if (decision == ImportRecord.Decision.SKIP) { r.setUserDecision(decision); r.setStatus(ImportRecord.Status.SKIPPED); } }
                case SKIPPED -> {
                    if (decision == ImportRecord.Decision.IMPORT) {
                        r.setUserDecision(null);
                        r.setStatus(warnings.findByImportRecordIdIn(List.of(r.getId())).isEmpty() ? ImportRecord.Status.VALID : ImportRecord.Status.WARNING);
                    }
                }
                default -> throw new BusinessRuleException("ROW_NOT_DECIDABLE", "Row " + r.getRowNumber() + " is " + r.getStatus() + " and cannot be changed");
            }
            duplicates.findByImportRecordId(r.getId()).forEach(d -> d.resolve(decision.name(), CurrentUser.idOrNull()));
        }
        // Skipping or including a row changes later rows' position checks: validate again.
        restage(job);
    }

    @Transactional
    public ImportJob cancel(Long jobId) {
        ImportJob job = loadEditable(jobId);
        if (job.getStatus() == ImportJob.Status.COMPLETED || job.getStatus() == ImportJob.Status.COMPLETED_WITH_ERRORS
                || job.getStatus() == ImportJob.Status.REVERSED) {
            throw new BusinessRuleException("JOB_COMPLETED", "A completed import cannot be cancelled. Undo it instead.");
        }
        job.setStatus(ImportJob.Status.CANCELLED);
        audit.record("IMPORT_JOB", jobId, "CANCEL", null, Map.of("status", "CANCELLED"), null);
        return job;
    }

    // =========================================================================== staging

    private void restage(ImportJob job) {
        Map<Integer, ImportRecord.Decision> decisions = new HashMap<>();
        records.findByImportJobIdOrderByRowNumberAsc(job.getId()).forEach(r -> {
            if (r.getUserDecision() != null) decisions.put(r.getRowNumber(), r.getUserDecision());
        });
        ImportFile file = files.findFirstByImportJobId(job.getId()).orElseThrow(() -> new NotFoundException("Import file for job", job.getId()));
        stage(job, vault.read(file), decisions);
    }

    private void stage(ImportJob job, byte[] bytes, Map<Integer, ImportRecord.Decision> decisions) {
        duplicates.deleteByJobId(job.getId());
        errors.deleteByJobId(job.getId());
        warnings.deleteByJobId(job.getId());
        reconciliation.deleteByJobId(job.getId());
        records.deleteByJobId(job.getId());
        records.flush();

        List<String> notices = new ArrayList<>();
        ImportOptions options = options(job);
        TableExtractor.Table table = null;
        try {
            RawGrid grid;
            if (job.getPreset().isReport()) {
                if (job.getFileFormat() == ImportPreset.FileFormat.CSV && job.getPreset() != ImportPreset.CAS_PDF) {
                    throw new ImportParseException("EXCEL_REQUIRED", "Upload the Excel (.xlsx) version of this broker report, not a CSV or PDF.");
                }
                ReportAdapter.Result report = reportAdapters.stream().filter(a -> a.preset() == job.getPreset()).findFirst()
                        .orElseThrow(() -> new IllegalStateException("No adapter for " + job.getPreset()))
                        .read(bytes, limits.maxRows());
                notices.addAll(report.notices());
                grid = null;
                table = report.table();
            } else if (job.getFileFormat() == ImportPreset.FileFormat.CSV) {
                grid = CsvGridReader.read(bytes, limits.maxRows());
            } else {
                List<String> sheets = ExcelGridReader.sheetNames(bytes);
                grid = ExcelGridReader.read(bytes, options.sheetName(), limits.maxRows());
                if (sheets.size() > 1) {
                    String readName = options.sheetName() != null ? options.sheetName() : sheets.getFirst();
                    notices.add("Read sheet '" + readName + "'. The workbook also has: "
                            + String.join(", ", sheets.stream().filter(x -> !x.equals(readName)).toList()));
                }
            }
            if (grid != null) table = TableExtractor.extract(grid, job.getPreset().fields());
        } catch (ImportParseException e) {
            job.setStatus(ImportJob.Status.FAILED);
            job.setErrorSummary(e.getMessage());
            resetCounts(job);
            return;
        }
        if (table.rows().size() > limits.maxRows()) {
            job.setStatus(ImportJob.Status.FAILED);
            job.setErrorSummary("The file has " + table.rows().size() + " rows; the limit is " + limits.maxRows() + ". Split it into smaller files.");
            resetCounts(job);
            return;
        }
        job.setHeaders(write(table.headers()));
        if (table.headerLine() > 1) notices.add("Column headings found on line " + table.headerLine() + "; lines above it were ignored.");
        if (!table.skippedTotalLines().isEmpty()) notices.add("Total/summary line(s) " + table.skippedTotalLines() + " were not treated as transactions.");
        files.findFirstByImportJobId(job.getId()).ifPresent(f -> {
            List<Long> same = files.findOtherJobsWithSameContent(f.getSha256(), job.getId(),
                    List.of(ImportJob.Status.CANCELLED, ImportJob.Status.FAILED));
            if (!same.isEmpty()) notices.add("This exact file was uploaded before (import #" + same.getFirst() + "). Rows already in the ledger are flagged as duplicates.");
        });

        Map<ImportField, String> mapping = job.getPreset().isReport() ? ReportAdapter.identityMapping() : columnMapping(job);
        boolean confirmed = mapping != null;
        if (!confirmed) mapping = TableExtractor.suggestMapping(table.headers(), job.getPreset().fields());
        List<String> headerList = table.headers();
        mapping.values().removeIf(h -> !headerList.contains(h));

        List<ImportField> missing = missingColumns(job.getPreset(), mapping);
        if (!missing.isEmpty() || (job.getPreset() == ImportPreset.CUSTOM && !confirmed)) {
            // The suggestion is not saved: the view shows it, and the user confirms or corrects it.
            job.setStatus(ImportJob.Status.NEEDS_MAPPING);
            job.setErrorSummary(missing.isEmpty() ? "Confirm which column holds which field."
                    : "Map these required columns: " + missing.stream().map(ImportField::templateHeader).toList());
            job.setNotices(write(notices));
            resetCounts(job);
            job.setTotalRecords(table.rows().size());
            return;
        }
        job.setColumnMapping(write(mapping));
        if (job.getPreset() == ImportPreset.ZERODHA_TRADEBOOK) {
            notices.add("Trade books do not include brokerage, STT or other charges. Cost basis will exclude them unless you add them "
                    + "(edit the transactions, or import contract-note charges as CHARGES rows).");
        }

        boolean holdingsJob = job.getJobKind() == ImportPreset.Kind.HOLDINGS;
        Set<Long> allowed = holdingsJob ? access.visibleMemberIds() : access.editableMemberIds();
        DbReferenceResolver resolver = new DbReferenceResolver(job.getSourceCode(), job.getDefaultMemberId(), job.getDefaultAccountId(),
                options.defaultExchange(), allowed, !holdingsJob, CurrentUser.get().householdId(), members, accounts, instruments,
                mappings.findByHouseholdId(CurrentUser.get().householdId()));
        RowNormalizer normalizer = new RowNormalizer(job.getPreset(), mapping, options, resolver);

        List<Staged> staged = new ArrayList<>();
        for (TableExtractor.DataRow row : table.rows()) {
            NormalizedRow n = holdingsJob ? normalizer.holding(row.values()) : normalizer.transaction(row.values());
            Staged s = new Staged(row, n);
            if (!holdingsJob && n.valid()) validateRequest(s);
            staged.add(s);
        }
        if (holdingsJob) {
            persistRecords(job, staged, decisions);
            reconcile(job, staged);
            job.setStatus(ImportJob.Status.RECONCILED);
        } else {
            markDuplicates(staged);
            persistRecords(job, staged, decisions);
            simulatePositions(staged);
            persistIssues(staged);
            job.setStatus(ImportJob.Status.READY);
        }
        job.setErrorSummary(null);
        job.setNotices(write(notices));
        updateCounts(job, staged);
    }

    /** A row being staged, with everything learned about it so far. */
    static final class Staged {
        final TableExtractor.DataRow row;
        NormalizedRow n;
        final List<RowIssue> errors = new ArrayList<>();
        final List<RowIssue> warnings = new ArrayList<>();
        final List<ImportDuplicateCandidate> candidates = new ArrayList<>();
        LedgerTransaction preview;
        ImportRecord record;
        ImportRecord.Status status;

        Staged(TableExtractor.DataRow row, NormalizedRow n) {
            this.row = row;
            this.n = n;
            errors.addAll(n.errors());
            warnings.addAll(n.warnings());
        }

        boolean importable() {
            return record != null ? record.importable() : status == ImportRecord.Status.VALID || status == ImportRecord.Status.WARNING;
        }
    }

    /** Runs the same request validation as manual entry (bean constraints + TransactionValidator) without saving. */
    private void validateRequest(Staged s) {
        var req = s.n.toRequest();
        for (ConstraintViolation<?> v : beanValidator.validate(req)) {
            s.errors.add(new RowIssue(v.getPropertyPath().toString(), "INVALID_VALUE", v.getPropertyPath() + " " + v.getMessage()));
        }
        if (!s.errors.isEmpty()) return;
        try {
            InvestmentAccount account = accounts.findById(req.accountId()).orElseThrow();
            Instrument instrument = req.instrumentId() == null ? null : instruments.findVisible(req.instrumentId(), com.familywealth.auth.security.CurrentUser.get().householdId()).orElseThrow();
            s.preview = validator.toEntity(req, account, instrument);
        } catch (ApiException e) {
            s.errors.add(new RowIssue(null, e.getCode(), e.getMessage()));
        }
    }

    private void markDuplicates(List<Staged> staged) {
        Map<String, Integer> seenRefs = new HashMap<>();
        for (Staged s : staged) {
            if (!s.errors.isEmpty() || s.preview == null) continue;
            String ref = s.n.externalReference();
            if (ref != null) {
                Integer first = seenRefs.putIfAbsent(s.n.accountId() + "|" + ref, s.row.lineNumber());
                if (first != null) {
                    s.status = ImportRecord.Status.DUPLICATE;
                    s.errors.add(new RowIssue("external_reference", "DUPLICATE_IN_FILE", "Same reference '" + ref + "' as line " + first + " of this file"));
                    continue;
                }
                List<LedgerTransaction> exact = ledger.findActiveByAccountAndExternalRef(s.n.accountId(), ref);
                if (!exact.isEmpty()) {
                    s.status = ImportRecord.Status.DUPLICATE;
                    exact.forEach(t -> s.candidates.add(new ImportDuplicateCandidate(null, t.getId(), ImportDuplicateCandidate.MatchType.EXTERNAL_REF, BigDecimal.ONE)));
                    s.errors.add(new RowIssue("external_reference", "ALREADY_IMPORTED", "Reference '" + ref + "' is already in the ledger (transaction #" + exact.getFirst().getId() + ")"));
                    continue;
                }
            }
            if (s.preview.getInstrumentId() == null) continue;
            // A purchase dated before a recorded demerger of this holding is a broker-report placeholder for the
            // demerger shares (labelled or not): once the demerger is recorded, re-importing must not bring it back.
            if (s.preview.getType() == TransactionType.BUY && ledger.findActiveForPosition(s.n.familyMemberId(), s.n.accountId(), s.preview.getInstrumentId())
                    .stream().anyMatch(t -> t.getType() == TransactionType.DEMERGER && t.getLeg() == com.familywealth.transaction.domain.Leg.IN
                            && t.getTradeDate().isAfter(s.preview.getTradeDate()))) {
                s.status = ImportRecord.Status.DUPLICATE;
                s.errors.add(new RowIssue("type", "DEMERGER_ALREADY_RECORDED",
                        "These shares came from a demerger that is already recorded for this holding; the purchase dated before it is not needed"));
                continue;
            }
            for (LedgerTransaction t : ledger.findActiveSimilar(s.n.familyMemberId(), s.n.accountId(), s.preview.getInstrumentId(), s.preview.getType(), s.preview.getTradeDate())) {
                if (!sameNullable(t.getQuantity(), s.preview.getQuantity())) continue;
                if (ref != null && t.getExternalReference() != null && !ref.equals(t.getExternalReference())) continue; // different broker trades
                boolean amountClose = t.getGrossAmount() != null && s.preview.getGrossAmount() != null
                        && t.getGrossAmount().subtract(s.preview.getGrossAmount()).abs()
                        .compareTo(s.preview.getGrossAmount().abs().multiply(SIMILAR_AMOUNT_TOLERANCE).max(BigDecimal.ONE)) <= 0;
                s.candidates.add(new ImportDuplicateCandidate(null, t.getId(), ImportDuplicateCandidate.MatchType.SIMILAR,
                        amountClose ? new BigDecimal("0.9500") : new BigDecimal("0.7500")));
            }
            if (!s.candidates.isEmpty()) s.status = ImportRecord.Status.POSSIBLE_DUPLICATE;
        }
    }

    private static boolean sameNullable(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private void persistRecords(ImportJob job, List<Staged> staged, Map<Integer, ImportRecord.Decision> decisions) {
        boolean holdingsJob = job.getJobKind() == ImportPreset.Kind.HOLDINGS;
        for (Staged s : staged) {
            ImportRecord r = new ImportRecord();
            r.setImportJobId(job.getId());
            r.setRowNumber(s.row.lineNumber());
            r.setRawData(write(s.row.values()));
            r.setNormalizedData(write(withoutIssues(s.n)));
            r.setFamilyMemberId(s.n.familyMemberId());
            r.setAccountId(s.n.accountId());
            r.setInstrumentId(s.n.instrumentId());
            r.setTradeDate(s.n.tradeDate());
            if (holdingsJob) {
                s.status = s.errors.isEmpty() ? ImportRecord.Status.STATEMENT_ROW : ImportRecord.Status.INVALID;
            } else if (s.status == null) {
                s.status = !s.errors.isEmpty() ? ImportRecord.Status.INVALID : s.warnings.isEmpty() ? ImportRecord.Status.VALID : ImportRecord.Status.WARNING;
            }
            ImportRecord.Decision d = decisions.get(s.row.lineNumber());
            if (d != null && s.status == ImportRecord.Status.POSSIBLE_DUPLICATE) r.setUserDecision(d);
            if (d == ImportRecord.Decision.SKIP && (s.status == ImportRecord.Status.VALID || s.status == ImportRecord.Status.WARNING)) {
                r.setUserDecision(d);
                s.status = ImportRecord.Status.SKIPPED;
            }
            r.setStatus(s.status);
            s.record = r;
        }
        records.saveAll(staged.stream().map(s -> s.record).toList());
        if (holdingsJob) persistIssues(staged);
    }

    /**
     * Replays every affected position with the importable rows appended. A row that would sell more
     * than is held (or otherwise break the ledger) is marked invalid now, and the position is
     * replayed again without it so later rows are still checked.
     */
    private void simulatePositions(List<Staged> staged) {
        Map<PositionKey, List<Staged>> byPosition = new LinkedHashMap<>();
        for (Staged s : staged) {
            if (s.importable() && s.preview != null && s.preview.getInstrumentId() != null) {
                byPosition.computeIfAbsent(new PositionKey(s.n.familyMemberId(), s.n.accountId(), s.preview.getInstrumentId()), k -> new ArrayList<>()).add(s);
            }
        }
        for (var e : byPosition.entrySet()) {
            List<Staged> rows = new ArrayList<>(e.getValue());
            while (!rows.isEmpty()) {
                Map<Long, Staged> byId = new HashMap<>();
                List<LedgerEntry> entries = new ArrayList<>();
                for (Staged s : rows) {
                    long id = SIMULATION_ID_BASE + s.row.lineNumber();
                    byId.put(id, s);
                    entries.add(HoldingsCalculationService.toEntry(s.preview, id));
                }
                try {
                    holdings.simulate(e.getKey(), entries);
                    break;
                } catch (LedgerReplayException ex) {
                    Staged bad = byId.get(ex.transactionId());
                    if (bad == null) {
                        rows.forEach(s -> fail(s, ex.code(), "The existing ledger for this holding is inconsistent: " + ex.getMessage()));
                        break;
                    }
                    // The engine prefixes "Transaction <id>: "; the id here is a synthetic preview id, meaningless to the user.
                    fail(bad, ex.code(), ex.getMessage().replaceFirst("^Transaction \\d+: ", ""));
                    rows.remove(bad);
                } catch (ApiException ex) {
                    rows.forEach(s -> fail(s, ex.getCode(), ex.getMessage()));
                    break;
                }
            }
        }
    }

    private static void fail(Staged s, String code, String message) {
        s.errors.add(new RowIssue(null, code, message));
        s.status = ImportRecord.Status.INVALID;
        s.record.setStatus(ImportRecord.Status.INVALID);
        s.record.setUserDecision(null);
    }

    private void persistIssues(List<Staged> staged) {
        List<ImportError> errs = new ArrayList<>();
        List<ImportWarning> warns = new ArrayList<>();
        List<ImportDuplicateCandidate> dups = new ArrayList<>();
        for (Staged s : staged) {
            Long id = s.record.getId();
            s.errors.forEach(i -> errs.add(new ImportError(id, i.field(), i.code(), i.message())));
            s.warnings.forEach(i -> warns.add(new ImportWarning(id, i.field(), i.code(), i.message())));
            for (ImportDuplicateCandidate c : s.candidates) {
                ImportDuplicateCandidate copy = new ImportDuplicateCandidate(id, c.getLedgerTransactionId(), c.getMatchType(), c.getSimilarityScore());
                if (s.record.getUserDecision() != null) copy.resolve(s.record.getUserDecision().name(), CurrentUser.idOrNull());
                dups.add(copy);
            }
        }
        errors.saveAll(errs);
        warnings.saveAll(warns);
        duplicates.saveAll(dups);
    }

    // =========================================================================== reconciliation

    /**
     * Compares statement quantities with the ledger as of the statement date. Results are stored for
     * review; the ledger and holdings are never modified.
     */
    private void reconcile(ImportJob job, List<Staged> staged) {
        LocalDate asOf = job.getStatementDate() != null ? job.getStatementDate() : LocalDate.now();
        Map<PositionKey, List<Staged>> byPosition = new LinkedHashMap<>();
        List<ImportReconciliationResult> results = new ArrayList<>();
        for (Staged s : staged) {
            if (!s.errors.isEmpty()) {
                results.add(new ImportReconciliationResult(job.getId(), s.n.familyMemberId(), s.n.accountId(), null, s.row.lineNumber(),
                        s.n.instrumentLabel(), s.n.quantity(), null, s.n.marketValue(), s.n.averageCost(), null,
                        ImportReconciliationResult.Status.UNRESOLVED));
                continue;
            }
            byPosition.computeIfAbsent(new PositionKey(s.n.familyMemberId(), s.n.accountId(), s.n.instrumentId()), k -> new ArrayList<>()).add(s);
        }
        Set<String> coveredAccounts = new HashSet<>();
        for (var e : byPosition.entrySet()) {
            PositionKey key = e.getKey();
            coveredAccounts.add(key.memberId() + "|" + key.accountId());
            BigDecimal stmtQty = e.getValue().stream().map(s -> s.n.quantity()).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal stmtValue = sumOrNull(e.getValue().stream().map(s -> s.n.marketValue()).toList());
            BigDecimal stmtAvg = e.getValue().size() == 1 ? e.getValue().getFirst().n.averageCost() : null;
            PositionState state = holdings.stateBefore(key, asOf.plusDays(1));
            BigDecimal ledgerQty = state.quantity();
            ImportReconciliationResult.Status status = ledgerQty.signum() == 0 && stmtQty.signum() > 0
                    ? ImportReconciliationResult.Status.MISSING_IN_LEDGER
                    : ledgerQty.compareTo(stmtQty) == 0 ? ImportReconciliationResult.Status.MATCHED : ImportReconciliationResult.Status.QUANTITY_MISMATCH;
            results.add(new ImportReconciliationResult(job.getId(), key.memberId(), key.accountId(), key.instrumentId(),
                    e.getValue().getFirst().row.lineNumber(), e.getValue().getFirst().n.instrumentLabel(), stmtQty, ledgerQty, stmtValue, stmtAvg,
                    ledgerQty.signum() > 0 ? state.averageCost() : null, status));
        }
        // Positions the ledger holds in the same accounts that the statement does not mention.
        for (Object[] row : ledger.findAllActivePositionKeys()) {
            PositionKey key = new PositionKey((Long) row[0], (Long) row[1], (Long) row[2]);
            if (!coveredAccounts.contains(key.memberId() + "|" + key.accountId()) || byPosition.containsKey(key)) continue;
            PositionState state = holdings.stateBefore(key, asOf.plusDays(1));
            if (state.quantity().signum() <= 0) continue;
            String label = instruments.findById(key.instrumentId())
                    .map(i -> i.getSymbol() != null ? i.getSymbol() + " – " + i.getName() : i.getName()).orElse("#" + key.instrumentId());
            results.add(new ImportReconciliationResult(job.getId(), key.memberId(), key.accountId(), key.instrumentId(), null, label,
                    BigDecimal.ZERO, state.quantity(), null, null, state.averageCost(), ImportReconciliationResult.Status.MISSING_IN_STATEMENT));
        }
        reconciliation.saveAll(results);
    }

    private static BigDecimal sumOrNull(List<BigDecimal> values) {
        if (values.stream().anyMatch(Objects::isNull)) return null;
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(4, RoundingMode.HALF_EVEN);
    }

    // =========================================================================== helpers

    private void updateCounts(ImportJob job, List<Staged> staged) {
        Map<ImportRecord.Status, Long> counts = new EnumMap<>(ImportRecord.Status.class);
        staged.forEach(s -> counts.merge(s.record.getStatus(), 1L, Long::sum));
        job.setTotalRecords(staged.size());
        job.setValidRecords((int) staged.stream().filter(s -> s.record.importable()).count());
        job.setDuplicateRecords((int) (counts.getOrDefault(ImportRecord.Status.DUPLICATE, 0L) + counts.getOrDefault(ImportRecord.Status.POSSIBLE_DUPLICATE, 0L)));
        job.setFailedRecords(counts.getOrDefault(ImportRecord.Status.INVALID, 0L).intValue());
        job.setWarningCount(staged.stream().mapToInt(s -> s.warnings.size()).sum());
        job.setImportedRecords(0);
    }

    private static void resetCounts(ImportJob job) {
        job.setTotalRecords(0);
        job.setValidRecords(0);
        job.setDuplicateRecords(0);
        job.setFailedRecords(0);
        job.setWarningCount(0);
        job.setImportedRecords(0);
    }

    private static NormalizedRow withoutIssues(NormalizedRow n) {
        return new NormalizedRow(n.familyMemberId(), n.accountId(), n.instrumentId(), n.assetType(), n.type(), n.tradeDate(), n.settlementDate(),
                n.quantity(), n.price(), n.grossAmount(), n.charges(), n.taxes(), n.currency(), n.fxRate(), n.ratioFrom(), n.ratioTo(),
                n.externalReference(), n.notes(), n.averageCost(), n.marketValue(), n.memberLabel(), n.accountLabel(), n.instrumentLabel(),
                n.instrumentMappingKey(), List.of(), List.of());
    }

    static List<ImportField> missingColumns(ImportPreset preset, Map<ImportField, String> mapping) {
        List<ImportField> missing = new ArrayList<>(preset.requiredColumns().stream().filter(f -> !mapping.containsKey(f)).sorted().toList());
        if (preset.kind() == ImportPreset.Kind.HOLDINGS && !mapping.containsKey(ImportField.SYMBOL) && !mapping.containsKey(ImportField.ISIN)
                && !mapping.containsKey(ImportField.SCHEME_CODE) && !mapping.containsKey(ImportField.INSTRUMENT_NAME)) {
            missing.add(ImportField.SYMBOL);
        }
        return missing;
    }

    private void validateDefaults(ImportPreset preset, Long memberId, Long accountId) {
        if (memberId != null) {
            if (preset.kind() == ImportPreset.Kind.TRANSACTIONS) access.assertCanEdit(memberId);
            else access.assertCanView(memberId);
        }
        if (accountId != null) {
            InvestmentAccount a = accounts.findById(accountId).filter(x -> x.getDeletedAt() == null)
                    .orElseThrow(() -> new NotFoundException("Account", accountId));
            if (memberId != null && !a.isOwnedBy(memberId)) {
                throw new BusinessRuleException("MEMBER_NOT_ACCOUNT_OWNER", "The default member is not an owner of account '" + a.getName() + "'");
            }
            Set<Long> visible = access.visibleMemberIds();
            if (a.getOwners().stream().noneMatch(o -> visible.contains(o.getFamilyMemberId()))) {
                throw new ForbiddenException("You do not have access to this account");
            }
        }
    }

    ImportJob loadVisible(Long id) {
        ImportJob job = jobs.findById(id).orElseThrow(() -> new NotFoundException("Import", id));
        var me = CurrentUser.get();
        boolean mine = Objects.equals(job.getCreatedBy(), me.userId());
        if (!mine && !(me.isAdmin() && jobs.belongsToHousehold(id, me.householdId()))) throw new NotFoundException("Import", id);
        return job;
    }

    ImportJob loadEditable(Long id) {
        ImportJob job = loadVisible(id);
        if (CurrentUser.get().isReadOnly() && job.getJobKind() == ImportPreset.Kind.TRANSACTIONS) {
            throw new ForbiddenException("Read-only users cannot change imports");
        }
        return job;
    }

    private static void assertStageable(ImportJob job) {
        if (job.getStatus() != ImportJob.Status.READY && job.getStatus() != ImportJob.Status.NEEDS_MAPPING
                && job.getStatus() != ImportJob.Status.FAILED && job.getStatus() != ImportJob.Status.RECONCILED) {
            throw new BusinessRuleException("JOB_NOT_EDITABLE", "This import is " + job.getStatus() + " and can no longer be changed");
        }
    }

    static ImportPreset.FileFormat detectFormat(byte[] b) {
        if (b.length >= 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4) return ImportPreset.FileFormat.XLSX;
        if (b.length >= 8 && (b[0] & 0xFF) == 0xD0 && (b[1] & 0xFF) == 0xCF && (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0xE0) return ImportPreset.FileFormat.XLS;
        if (b.length >= 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') return ImportPreset.FileFormat.PDF;
        return ImportPreset.FileFormat.CSV;
    }

    private static String contentType(ImportPreset.FileFormat f) {
        return switch (f) {
            case CSV -> "text/csv";
            case XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case XLS -> "application/vnd.ms-excel";
            case PDF -> "application/pdf";
        };
    }

    static String safeName(String original) {
        if (original == null || original.isBlank()) return "upload";
        String name = Paths.get(original.replace('\\', '/')).getFileName().toString().replaceAll("[\\p{Cntrl}]", "");
        return name.length() > 200 ? name.substring(0, 200) : name;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static String upper(String s) { return s == null || s.isBlank() ? null : s.strip().toUpperCase(Locale.ROOT); }

    String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    <T> T read(String s, TypeReference<T> type) {
        if (s == null) return null;
        try {
            return json.readValue(s, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt stored import data", e);
        }
    }

    ImportOptions options(ImportJob job) {
        ImportOptions o = read(job.getOptions(), new TypeReference<>() {});
        return o == null ? ImportOptions.defaults() : o;
    }

    Map<ImportField, String> columnMapping(ImportJob job) {
        Map<ImportField, String> m = read(job.getColumnMapping(), new TypeReference<EnumMap<ImportField, String>>() {});
        return m == null ? null : new EnumMap<>(m);
    }

}
