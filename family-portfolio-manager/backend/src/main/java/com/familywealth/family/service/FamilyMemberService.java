package com.familywealth.family.service;

import com.familywealth.audit.AuditService;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.family.dto.FamilyDtos.*;
import com.familywealth.family.entity.FamilyGroup;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyGroupRepository;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.auth.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class FamilyMemberService {
    private final FamilyMemberRepository repo;
    private final FamilyGroupRepository groups;
    private final AccessControlService access;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public FamilyMemberService(FamilyMemberRepository repo, FamilyGroupRepository groups, AccessControlService access,
                               AuditService audit, JdbcTemplate jdbc) {
        this.repo = repo;
        this.groups = groups;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<FamilyMemberView> list() {
        Set<Long> visible = access.visibleMemberIds();
        Set<Long> editable = access.editableMemberIds();
        return repo.findByIdInAndDeletedAtIsNullOrderByIdAsc(visible).stream().map(m -> view(m, editable)).toList();
    }

    @Transactional(readOnly = true)
    public FamilyMemberView get(Long id) {
        FamilyMember m = load(id);          // another household's member is "not found"
        access.assertCanView(id);
        return view(m, access.editableMemberIds());
    }

    @Transactional
    public FamilyMemberView create(FamilyMemberRequest req) {
        access.assertAdmin();
        FamilyMember m = new FamilyMember();
        apply(m, req);
        m.setHouseholdId(access.householdId());
        repo.save(m);
        audit.record("FAMILY_MEMBER", m.getId(), "CREATE", null, req, null);
        return view(m, access.editableMemberIds());
    }

    @Transactional
    public FamilyMemberView update(Long id, FamilyMemberRequest req) {
        access.assertAdmin();
        FamilyMember m = load(id);
        var before = view(m, Set.of());
        apply(m, req);
        audit.record("FAMILY_MEMBER", id, "UPDATE", before, req, null);
        return view(m, access.editableMemberIds());
    }

    /**
     * Soft delete. Members with ledger history cannot be removed, because financial history must be
     * preserved; their transactions would first have to be reversed or transferred.
     */
    @Transactional
    public void delete(Long id) {
        access.assertAdmin();
        FamilyMember m = load(id);
        Integer active = jdbc.queryForObject(
                "select count(*) from ledger_transactions where family_member_id = ? and status = 'ACTIVE'", Integer.class, id);
        if (active != null && active > 0) {
            throw new BusinessRuleException("MEMBER_HAS_TRANSACTIONS",
                    m.getFullName() + " has " + active + " active transactions. Reverse or transfer them before removing this member.");
        }
        m.setDeletedAt(Instant.now());
        audit.record("FAMILY_MEMBER", id, "DELETE", view(m, Set.of()), null, null);
    }

    // ---- groups ----

    @Transactional(readOnly = true)
    public List<FamilyGroupView> listGroups() {
        Set<Long> visible = access.visibleMemberIds();
        // A group is shown only if the caller can see every member in it.
        return groups.findByHouseholdIdOrderByNameAsc(access.householdId()).stream().filter(g -> visible.containsAll(g.getMemberIds()))
                .map(g -> new FamilyGroupView(g.getId(), g.getName(), g.getDescription(), g.getMemberIds())).toList();
    }

    @Transactional
    public FamilyGroupView saveGroup(Long id, FamilyGroupRequest req) {
        access.assertAdmin();
        for (Long memberId : req.memberIds()) load(memberId);
        FamilyGroup g = id == null ? new FamilyGroup() : ownGroup(id);
        if (id == null) g.setHouseholdId(access.householdId());
        g.setName(req.name().trim());
        g.setDescription(req.description());
        g.setMemberIds(new HashSet<>(req.memberIds()));
        if (id == null) g.setCreatedBy(CurrentUser.idOrNull());
        groups.save(g);
        audit.record("FAMILY_GROUP", g.getId(), id == null ? "CREATE" : "UPDATE", null, req, null);
        return new FamilyGroupView(g.getId(), g.getName(), g.getDescription(), g.getMemberIds());
    }

    @Transactional
    public void deleteGroup(Long id) {
        access.assertAdmin();
        ownGroup(id);
        groups.deleteById(id);
        audit.record("FAMILY_GROUP", id, "DELETE", null, null, null);
    }

    @Transactional(readOnly = true)
    public Set<Long> groupMemberIds(Long groupId) {
        return access.resolveScope(ownGroup(groupId).getMemberIds());
    }

    /** A group of the caller's household; another household's group is "not found". */
    private FamilyGroup ownGroup(Long id) {
        return groups.findById(id).filter(g -> g.getHouseholdId().equals(access.householdId()))
                .orElseThrow(() -> new NotFoundException("Family group", id));
    }

    /**
     * A member of the signed-in user's household (another household's member is "not found"). Without a signed-in
     * user (system work) any live member is returned.
     */
    public FamilyMember load(Long id) {
        Long household = CurrentUser.find().map(com.familywealth.auth.security.AppPrincipal::householdId).orElse(null);
        return repo.findById(id).filter(m -> !m.isDeleted()).filter(m -> household == null || household.equals(m.getHouseholdId()))
                .orElseThrow(() -> new NotFoundException("Family member", id));
    }

    private static void apply(FamilyMember m, FamilyMemberRequest r) {
        m.setFullName(r.fullName().trim());
        m.setRelationship(r.relationship());
        m.setDateOfBirth(r.dateOfBirth());
        m.setEmail(blankToNull(r.email()));
        m.setPhone(blankToNull(r.phone()));
        m.setPanLast4(blankToNull(r.panLast4()));
        m.setNotes(blankToNull(r.notes()));
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static FamilyMemberView view(FamilyMember m, Set<Long> editable) {
        return new FamilyMemberView(m.getId(), m.getFullName(), m.getRelationship(), m.getDateOfBirth(), m.getEmail(),
                m.getPhone(), m.getPanLast4(), m.getNotes(), editable.contains(m.getId()));
    }
}
