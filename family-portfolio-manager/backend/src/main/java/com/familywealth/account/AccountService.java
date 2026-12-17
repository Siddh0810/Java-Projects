package com.familywealth.account;

import com.familywealth.account.AccountDtos.*;
import com.familywealth.audit.AuditService;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ForbiddenException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.family.service.FamilyMemberService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class AccountService {
    private final InvestmentAccountRepository repo;
    private final AccessControlService access;
    private final FamilyMemberService members;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public AccountService(InvestmentAccountRepository repo, AccessControlService access, FamilyMemberService members,
                          AuditService audit, JdbcTemplate jdbc) {
        this.repo = repo;
        this.access = access;
        this.members = members;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** Accounts where at least one owner is visible to the caller. */
    @Transactional(readOnly = true)
    public List<AccountView> list(Long memberId) {
        Set<Long> visible = access.visibleMemberIds();
        return repo.findByDeletedAtIsNullOrderByNameAsc().stream()
                .filter(a -> a.getOwners().stream().anyMatch(o -> visible.contains(o.getFamilyMemberId())))
                .filter(a -> memberId == null || a.isOwnedBy(memberId))
                .map(AccountService::view).toList();
    }

    @Transactional(readOnly = true)
    public AccountView get(Long id) {
        InvestmentAccount a = load(id);
        assertVisible(a);
        return view(a);
    }

    @Transactional
    public AccountView create(AccountRequest req) {
        access.assertAdmin();
        InvestmentAccount a = new InvestmentAccount();
        apply(a, req);
        repo.save(a);
        audit.record("ACCOUNT", a.getId(), "CREATE", null, req, null);
        return view(a);
    }

    @Transactional
    public AccountView update(Long id, AccountRequest req) {
        access.assertAdmin();
        InvestmentAccount a = load(id);
        assertVisible(a);   // another household's account is out of reach even for an administrator
        var before = view(a);
        Set<Long> newOwners = req.owners().stream().map(OwnerDto::familyMemberId).collect(Collectors.toSet());
        // An owner with ledger history in this account cannot be removed (it would orphan their transactions).
        for (var o : a.getOwners()) {
            if (!newOwners.contains(o.getFamilyMemberId()) && countActive(id, o.getFamilyMemberId()) > 0) {
                throw new BusinessRuleException("OWNER_HAS_TRANSACTIONS",
                        "Family member " + o.getFamilyMemberId() + " has transactions in this account and cannot be removed as owner");
            }
        }
        apply(a, req);
        audit.record("ACCOUNT", id, "UPDATE", before, req, null);
        return view(a);
    }

    @Transactional
    public void delete(Long id) {
        access.assertAdmin();
        InvestmentAccount a = load(id);
        assertVisible(a);   // another household's account is out of reach even for an administrator
        if (countActive(id, null) > 0) {
            throw new BusinessRuleException("ACCOUNT_HAS_TRANSACTIONS", "This account has active transactions and cannot be deleted. Close it instead.");
        }
        a.setDeletedAt(Instant.now());
        audit.record("ACCOUNT", id, "DELETE", view(a), null, null);
    }

    public InvestmentAccount load(Long id) {
        return repo.findById(id).filter(a -> a.getDeletedAt() == null).orElseThrow(() -> new NotFoundException("Account", id));
    }

    private void assertVisible(InvestmentAccount a) {
        Set<Long> visible = access.visibleMemberIds();
        if (a.getOwners().stream().noneMatch(o -> visible.contains(o.getFamilyMemberId()))) {
            throw new ForbiddenException("You do not have access to this account");
        }
    }

    private int countActive(Long accountId, Long memberId) {
        Integer n = memberId == null
                ? jdbc.queryForObject("select count(*) from ledger_transactions where account_id = ? and status = 'ACTIVE'", Integer.class, accountId)
                : jdbc.queryForObject("select count(*) from ledger_transactions where account_id = ? and family_member_id = ? and status = 'ACTIVE'",
                Integer.class, accountId, memberId);
        return n == null ? 0 : n;
    }

    private void apply(InvestmentAccount a, AccountRequest r) {
        if (r.closedOn() != null && r.openedOn() != null && r.closedOn().isBefore(r.openedOn())) {
            throw new BusinessRuleException("INVALID_DATES", "Closing date cannot be before opening date");
        }
        if (r.owners().stream().map(OwnerDto::familyMemberId).distinct().count() != r.owners().size()) {
            throw new BusinessRuleException("DUPLICATE_OWNER", "Each family member can be listed only once as an owner");
        }
        long primaries = r.owners().stream().filter(o -> o.role() == AccountOwnership.OwnershipRole.PRIMARY).count();
        if (primaries != 1) throw new BusinessRuleException("PRIMARY_OWNER_REQUIRED", "Exactly one primary owner is required");
        r.owners().forEach(o -> members.load(o.familyMemberId()));
        a.setName(r.name().trim());
        a.setAccountType(r.accountType());
        a.setInstitution(r.institution());
        a.setAccountRefMasked(r.accountRefMasked());
        a.setFolioNumber(r.folioNumber());
        a.setBaseCurrency(r.baseCurrency() == null ? "INR" : r.baseCurrency());
        if (r.holdingMode() != null) a.setHoldingMode(r.holdingMode());
        if (r.costBasisMethod() != null) a.setCostBasisMethod(r.costBasisMethod());
        a.setOpenedOn(r.openedOn());
        a.setClosedOn(r.closedOn());
        a.setNotes(r.notes());
        a.getOwners().clear();
        r.owners().forEach(o -> a.getOwners().add(new AccountOwnership(o.familyMemberId(), o.role())));
    }

    static AccountView view(InvestmentAccount a) {
        return new AccountView(a.getId(), a.getName(), a.getAccountType(), a.getInstitution(), a.getAccountRefMasked(),
                a.getFolioNumber(), a.getBaseCurrency(), a.getHoldingMode(), a.getCostBasisMethod(), a.getOpenedOn(),
                a.getClosedOn(), a.getNotes(),
                a.getOwners().stream().map(o -> new OwnerDto(o.getFamilyMemberId(), o.getOwnershipRole())).toList());
    }
}
