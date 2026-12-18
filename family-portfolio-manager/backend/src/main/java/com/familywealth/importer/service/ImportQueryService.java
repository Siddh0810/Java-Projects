package com.familywealth.importer.service;

import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.response.PageResponse;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.importer.dto.ImportDtos.*;
import com.familywealth.importer.entity.*;
import com.familywealth.importer.parse.*;
import com.familywealth.importer.repository.*;
import com.familywealth.storage.FileStorage;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/** Read side of imports: job summaries, staged rows with their issues, reconciliation results. */
@Service
@Transactional(readOnly = true)
public class ImportQueryService {
    private final ImportStagingService staging;
    private final ImportJobRepository jobs;
    private final ImportFileRepository files;
    private final ImportRecordRepository records;
    private final ImportErrorRepository errors;
    private final ImportWarningRepository warnings;
    private final ImportDuplicateCandidateRepository duplicates;
    private final ImportReconciliationResultRepository reconciliation;
    private final LedgerTransactionRepository ledger;
    private final FamilyMemberRepository members;
    private final InvestmentAccountRepository accounts;
    private final AccessControlService access;
    private final FileStorage storage;
    private final ImportFileVault vault;

    public ImportQueryService(ImportStagingService staging, ImportJobRepository jobs, ImportFileRepository files, ImportRecordRepository records,
                              ImportErrorRepository errors, ImportWarningRepository warnings, ImportDuplicateCandidateRepository duplicates,
                              ImportReconciliationResultRepository reconciliation, LedgerTransactionRepository ledger,
                              FamilyMemberRepository members, InvestmentAccountRepository accounts, AccessControlService access, FileStorage storage,
                              ImportFileVault vault) {
        this.staging = staging;
        this.jobs = jobs;
        this.files = files;
        this.records = records;
        this.errors = errors;
        this.warnings = warnings;
        this.duplicates = duplicates;
        this.reconciliation = reconciliation;
        this.ledger = ledger;
        this.members = members;
        this.accounts = accounts;
        this.access = access;
        this.storage = storage;
        this.vault = vault;
    }

    public PageResponse<JobView> list(int page, int size) {
        var me = CurrentUser.get();
        PageRequest pr = com.familywealth.common.response.Paging.of(page, size, 100);
        Page<ImportJob> p = me.isAdmin() ? jobs.findByHousehold(me.householdId(), pr) : jobs.findByCreatedByOrderByIdDesc(me.userId(), pr);
        return PageResponse.of(p, j -> view(j, false));
    }

    public JobView get(Long id) {
        return view(staging.loadVisible(id), true);
    }

    public JobView view(ImportJob j, boolean detail) {
        Optional<ImportFile> file = files.findFirstByImportJobId(j.getId());
        List<ImportRecord> rows = detail ? records.findByImportJobIdOrderByRowNumberAsc(j.getId()) : List.of();
        Map<ImportRecord.Status, Long> counts = rows.stream().collect(Collectors.groupingBy(ImportRecord::getStatus, () -> new EnumMap<>(ImportRecord.Status.class), Collectors.counting()));
        int pending = (int) rows.stream().filter(r -> r.getStatus() == ImportRecord.Status.POSSIBLE_DUPLICATE && r.getUserDecision() == null).count();
        List<String> headers = Optional.ofNullable(staging.read(j.getHeaders(), new TypeReference<List<String>>() {})).orElse(List.of());
        Map<ImportField, String> mapping = staging.columnMapping(j);
        if (mapping == null && !headers.isEmpty()) mapping = TableExtractor.suggestMapping(headers, j.getPreset().fields());
        List<FieldInfo> fields = j.getPreset().fields().stream()
                .map(f -> new FieldInfo(f, f.templateHeader(), j.getPreset().requiredColumns().contains(f))).toList();
        ImportOptions o = staging.options(j);
        List<String> sheets = List.of();
        boolean excel = j.getFileFormat() == ImportPreset.FileFormat.XLSX || j.getFileFormat() == ImportPreset.FileFormat.XLS;
        if (detail && file.isPresent() && excel && j.getStatus() != ImportJob.Status.CANCELLED) {
            try {
                sheets = ExcelGridReader.sheetNames(vault.read(file.get()));
            } catch (RuntimeException e) {
                sheets = List.of();
            }
        }
        boolean canCommit = j.getStatus() == ImportJob.Status.READY && pending == 0 && j.getValidRecords() > 0 && !CurrentUser.get().isReadOnly();
        boolean canReverse = (j.getStatus() == ImportJob.Status.COMPLETED || j.getStatus() == ImportJob.Status.COMPLETED_WITH_ERRORS) && !CurrentUser.get().isReadOnly();
        return new JobView(j.getId(), j.getSourceCode(), j.getJobKind(), j.getPreset(), j.getFileFormat(), j.getStatus(),
                file.map(ImportFile::getOriginalFilename).orElse(null), file.map(ImportFile::getSizeBytes).orElse(null),
                j.getDefaultMemberId(), j.getDefaultAccountId(), j.getTotalRecords(), j.getValidRecords(), j.getImportedRecords(),
                j.getDuplicateRecords(), j.getFailedRecords(), j.getWarningCount(), counts, pending, j.getErrorSummary(),
                Optional.ofNullable(staging.read(j.getNotices(), new TypeReference<List<String>>() {})).orElse(List.of()),
                headers, mapping, fields, o.dateFormat(), o.defaultExchange(), o.sheetName(), sheets, j.getStatementDate(),
                j.getCreatedBy(), j.getCreatedAt(), j.getConfirmedAt(), j.getCompletedAt(), canCommit, canReverse);
    }

    public PageResponse<RecordView> records(Long jobId, Set<ImportRecord.Status> statuses, int page, int size) {
        staging.loadVisible(jobId);
        PageRequest pr = com.familywealth.common.response.Paging.of(page, size, 200);
        Page<ImportRecord> p = statuses == null || statuses.isEmpty()
                ? records.findByImportJobIdOrderByRowNumberAsc(jobId, pr)
                : records.findByImportJobIdAndStatusInOrderByRowNumberAsc(jobId, statuses, pr);
        List<Long> ids = p.getContent().stream().map(ImportRecord::getId).toList();
        Map<Long, List<IssueView>> errs = errors.findByImportRecordIdIn(ids).stream().collect(Collectors.groupingBy(ImportIssue::getImportRecordId,
                Collectors.mapping(i -> new IssueView(i.getFieldName(), i.getCode(), i.getMessage()), Collectors.toList())));
        Map<Long, List<IssueView>> warns = warnings.findByImportRecordIdIn(ids).stream().collect(Collectors.groupingBy(ImportIssue::getImportRecordId,
                Collectors.mapping(i -> new IssueView(i.getFieldName(), i.getCode(), i.getMessage()), Collectors.toList())));
        List<ImportDuplicateCandidate> cands = duplicates.findByImportRecordIdIn(ids);
        Set<Long> visible = access.visibleMemberIds();
        Map<Long, LedgerTransaction> txns = ledger.findAllById(cands.stream().map(ImportDuplicateCandidate::getLedgerTransactionId).toList())
                .stream().filter(t -> visible.contains(t.getFamilyMemberId()))
                .collect(Collectors.toMap(LedgerTransaction::getId, t -> t));
        Map<Long, List<DuplicateView>> dups = new HashMap<>();
        for (ImportDuplicateCandidate c : cands) {
            LedgerTransaction t = txns.get(c.getLedgerTransactionId());
            dups.computeIfAbsent(c.getImportRecordId(), k -> new ArrayList<>()).add(t == null
                    ? new DuplicateView(c.getLedgerTransactionId(), c.getMatchType(), c.getSimilarityScore(), null, null, null, null, null, null)
                    : new DuplicateView(t.getId(), c.getMatchType(), c.getSimilarityScore(), t.getTradeDate(), t.getType(), t.getQuantity(),
                    t.getGrossAmount(), t.getExternalReference(), t.getSource().name()));
        }
        return PageResponse.of(p, r -> new RecordView(r.getId(), r.getRowNumber(), r.getStatus(), r.getUserDecision(),
                staging.read(r.getRawData(), new TypeReference<LinkedHashMap<String, String>>() {}),
                staging.read(r.getNormalizedData(), new TypeReference<NormalizedRow>() {}),
                errs.getOrDefault(r.getId(), List.of()), warns.getOrDefault(r.getId(), List.of()),
                dups.getOrDefault(r.getId(), List.of()), r.getLedgerTransactionId()));
    }

    public List<ReconciliationView> reconciliation(Long jobId) {
        staging.loadVisible(jobId);
        Map<Long, String> memberNames = members.findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc(CurrentUser.get().householdId()).stream()
                .collect(Collectors.toMap(m -> m.getId(), m -> m.getFullName()));
        Set<Long> visible = access.visibleMemberIds();
        Map<Long, String> accountNames = accounts.findAll().stream()
                .filter(a -> a.getOwners().stream().anyMatch(o -> visible.contains(o.getFamilyMemberId())))
                .collect(Collectors.toMap(a -> a.getId(), a -> a.getName()));
        return reconciliation.findByImportJobIdOrderByIdAsc(jobId).stream()
                .filter(r -> r.getFamilyMemberId() == null || visible.contains(r.getFamilyMemberId()))
                .map(r -> new ReconciliationView(r.getId(), r.getFamilyMemberId(), memberNames.get(r.getFamilyMemberId()), r.getAccountId(),
                        accountNames.get(r.getAccountId()), r.getInstrumentId(), r.getInstrumentLabel(), r.getRowNumber(), r.getStatementQuantity(),
                        r.getLedgerQuantity(), r.getDifference(), r.getStatementAvgCost(), r.getLedgerAvgCost(), r.getStatementValue(),
                        r.getStatus(), r.getResolutionNote(), r.getResolvedAt()))
                .toList();
    }
}
