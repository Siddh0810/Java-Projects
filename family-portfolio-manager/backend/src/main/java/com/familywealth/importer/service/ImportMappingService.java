package com.familywealth.importer.service;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ForbiddenException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.importer.dto.ImportDtos.ValueMappingRequest;
import com.familywealth.importer.dto.ImportDtos.ValueMappingView;
import com.familywealth.importer.entity.ImportJob;
import com.familywealth.importer.entity.ImportMapping;
import com.familywealth.importer.entity.ImportReconciliationResult;
import com.familywealth.importer.parse.TypeParser;
import com.familywealth.importer.repository.ImportMappingRepository;
import com.familywealth.importer.repository.ImportReconciliationResultRepository;
import com.familywealth.instrument.InstrumentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Remembered value mappings ("RELIANCE-EQ" → instrument #12) and reconciliation acknowledgements. */
@Service
public class ImportMappingService {
    private final ImportMappingRepository mappings;
    private final ImportReconciliationResultRepository reconciliation;
    private final ImportStagingService staging;
    private final AccessControlService access;
    private final FamilyMemberRepository members;
    private final InvestmentAccountRepository accounts;
    private final InstrumentRepository instruments;
    private final AuditService audit;

    public ImportMappingService(ImportMappingRepository mappings, ImportReconciliationResultRepository reconciliation, ImportStagingService staging,
                                AccessControlService access, FamilyMemberRepository members, InvestmentAccountRepository accounts,
                                InstrumentRepository instruments, AuditService audit) {
        this.mappings = mappings;
        this.reconciliation = reconciliation;
        this.staging = staging;
        this.access = access;
        this.members = members;
        this.accounts = accounts;
        this.instruments = instruments;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<ValueMappingView> list() {
        Set<Long> visible = access.visibleMemberIds();
        return mappings.findByHouseholdIdOrderBySourceCodeAscMappingTypeAscSourceValueAsc(access.householdId()).stream()
                .filter(m -> switch (m.getMappingType()) {
                    case MEMBER -> visible.contains(m.getTargetId());
                    case ACCOUNT -> accounts.findById(m.getTargetId()).map(a -> a.getOwners().stream().anyMatch(o -> visible.contains(o.getFamilyMemberId()))).orElse(false);
                    default -> true;
                })
                .map(m -> ValueMappingView.of(m, label(m))).toList();
    }

    /** Creates or updates a mapping; the job (if given) supplies the default source code. */
    @Transactional
    public ValueMappingView save(Long jobId, ValueMappingRequest req) {
        if (CurrentUser.get().isReadOnly()) throw new ForbiddenException("Read-only users cannot change import mappings");
        String source = req.sourceCode();
        if (source == null && jobId != null) source = staging.loadEditable(jobId).getSourceCode();
        if (source == null) throw new BusinessRuleException("SOURCE_REQUIRED", "Specify which import source the mapping applies to");
        Long targetId = null;
        String targetValue = null;
        switch (req.type()) {
            case MEMBER -> {
                targetId = required(req.targetId());
                access.assertCanView(targetId);
            }
            case ACCOUNT -> {
                targetId = required(req.targetId());
                InvestmentAccount a = accounts.findById(targetId).filter(x -> x.getDeletedAt() == null).orElseThrow(() -> new NotFoundException("Account", req.targetId()));
                Set<Long> visible = access.visibleMemberIds();
                if (a.getOwners().stream().noneMatch(o -> visible.contains(o.getFamilyMemberId()))) throw new ForbiddenException("You do not have access to this account");
            }
            case INSTRUMENT -> {
                targetId = required(req.targetId());
                if (instruments.findVisible(targetId, com.familywealth.auth.security.CurrentUser.get().householdId()).isEmpty()) throw new NotFoundException("Instrument", targetId);
            }
            case TRANSACTION_TYPE -> {
                if (req.targetType() == null) throw new BusinessRuleException("TARGET_REQUIRED", "Choose the ledger transaction type");
                if (TypeParser.isLinked(req.targetType())) {
                    throw new BusinessRuleException("LINKED_TYPE_NOT_IMPORTABLE", req.targetType() + " must be recorded on the Transfers / Corporate actions screen");
                }
                targetValue = req.targetType().name();
            }
        }
        String value = DbReferenceResolver.normalizeValue(req.type(), req.sourceValue());
        String finalSource = source;
        Long finalTargetId = targetId;
        String finalTargetValue = targetValue;
        Long household = access.householdId();
        ImportMapping m = mappings.findByHouseholdIdAndSourceCodeAndMappingTypeAndSourceValue(household, source, req.type(), value)
                .map(existing -> { existing.retarget(finalTargetId, finalTargetValue); return existing; })
                .orElseGet(() -> {
                    ImportMapping created = new ImportMapping(finalSource, req.type(), value, finalTargetId, finalTargetValue, CurrentUser.idOrNull());
                    created.setHouseholdId(household);
                    return created;
                });
        mappings.save(m);
        audit.record("IMPORT_MAPPING", m.getId(), "SAVE", null, Map.of("type", m.getMappingType(), "value", m.getSourceValue(),
                "targetId", String.valueOf(m.getTargetId()), "targetValue", String.valueOf(m.getTargetValue())), null);
        return ValueMappingView.of(m, label(m));
    }

    @Transactional
    public void delete(Long id) {
        if (CurrentUser.get().isReadOnly()) throw new ForbiddenException("Read-only users cannot change import mappings");
        ImportMapping m = mappings.findByIdAndHouseholdId(id, access.householdId()).orElseThrow(() -> new NotFoundException("Import mapping", id));
        if (!CurrentUser.get().isAdmin() && !java.util.Objects.equals(m.getCreatedBy(), CurrentUser.idOrNull())) {
            throw new ForbiddenException("Only an administrator or the person who created this mapping can delete it");
        }
        mappings.delete(m);
        audit.record("IMPORT_MAPPING", id, "DELETE", Map.of("value", m.getSourceValue()), null, null);
    }

    @Transactional
    public void acknowledge(Long jobId, Long resultId, String note) {
        ImportJob job = staging.loadVisible(jobId);
        ImportReconciliationResult r = reconciliation.findById(resultId).filter(x -> x.getImportJobId().equals(job.getId()))
                .orElseThrow(() -> new NotFoundException("Reconciliation result", resultId));
        if (r.getFamilyMemberId() != null) access.assertCanView(r.getFamilyMemberId());
        r.acknowledge(note, CurrentUser.idOrNull());
        audit.record("IMPORT_RECONCILIATION", resultId, "ACKNOWLEDGE", null, Map.of("status", r.getStatus()), note);
    }

    private static Long required(Long id) {
        if (id == null) throw new BusinessRuleException("TARGET_REQUIRED", "Choose what this value maps to");
        return id;
    }

    private String label(ImportMapping m) {
        if (m.getMappingType() == ImportMapping.Type.TRANSACTION_TYPE) return m.getTargetValue();
        if (m.getTargetId() == null) return null;
        return switch (m.getMappingType()) {
            case MEMBER -> members.findById(m.getTargetId()).map(x -> x.getFullName()).orElse("#" + m.getTargetId());
            case ACCOUNT -> accounts.findById(m.getTargetId()).map(InvestmentAccount::getName).orElse("#" + m.getTargetId());
            case INSTRUMENT -> instruments.findById(m.getTargetId())
                    .map(i -> i.getSymbol() != null ? i.getSymbol() + " – " + i.getName() : i.getName()).orElse("#" + m.getTargetId());
            default -> null;
        };
    }
}
