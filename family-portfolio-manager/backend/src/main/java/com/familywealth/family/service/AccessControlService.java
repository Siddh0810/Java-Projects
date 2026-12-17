package com.familywealth.family.service;

import com.familywealth.auth.security.AppPrincipal;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.ForbiddenException;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.entity.FamilyMemberPermission;
import com.familywealth.family.repository.FamilyMemberPermissionRepository;
import com.familywealth.family.repository.FamilyMemberRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Family-member-level authorization, applied in services (not only in controllers) so every
 * read and write path is covered.
 * <ul>
 *   <li>ADMIN: view and edit everything.</li>
 *   <li>FAMILY_MEMBER: views their linked member plus members granted with can_view; edits only
 *       members granted with can_edit.</li>
 *   <li>READ_ONLY: views granted/linked members; never edits.</li>
 * </ul>
 */
@Service
public class AccessControlService {
    private final FamilyMemberPermissionRepository permissions;
    private final FamilyMemberRepository members;

    public AccessControlService(FamilyMemberPermissionRepository permissions, FamilyMemberRepository members) {
        this.permissions = permissions;
        this.members = members;
    }

    @Transactional(readOnly = true)
    public Set<Long> visibleMemberIds() {
        AppPrincipal p = CurrentUser.get();
        return visibleMemberIdsFor(p.userId(), p.isAdmin(), p.linkedMemberId(), p.householdId());
    }

    /**
     * The members a given user may see: an administrator sees every member of their own household; others see the
     * members they were granted plus their own linked member, and never anything outside their household. Also used
     * by background work (notifications) that runs with no signed-in user.
     */
    @Transactional(readOnly = true)
    public Set<Long> visibleMemberIdsFor(Long userId, boolean admin, Long linkedMemberId, Long householdId) {
        if (householdId == null) return Set.of();
        if (admin) {
            return members.findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc(householdId).stream().map(FamilyMember::getId).collect(Collectors.toSet());
        }
        Set<Long> ids = permissions.findByUserId(userId).stream()
                .filter(FamilyMemberPermission::isCanView)
                .map(FamilyMemberPermission::getFamilyMemberId)
                .collect(Collectors.toCollection(HashSet::new));
        if (linkedMemberId != null) ids.add(linkedMemberId);
        if (ids.isEmpty()) return Set.of();
        // defence in depth: a grant can never reach a member of another household
        return members.findByIdInAndHouseholdIdAndDeletedAtIsNull(ids, householdId).stream().map(FamilyMember::getId).collect(Collectors.toSet());
    }

    @Transactional(readOnly = true)
    public Set<Long> editableMemberIds() {
        AppPrincipal p = CurrentUser.get();
        if (p.isAdmin()) return visibleMemberIds();
        if (p.isReadOnly()) return Set.of();
        Set<Long> granted = permissions.findByUserId(p.userId()).stream()
                .filter(FamilyMemberPermission::isCanEdit)
                .map(FamilyMemberPermission::getFamilyMemberId)
                .collect(Collectors.toSet());
        if (granted.isEmpty()) return Set.of();
        return members.findByIdInAndHouseholdIdAndDeletedAtIsNull(granted, p.householdId()).stream().map(FamilyMember::getId).collect(Collectors.toSet());
    }

    /** The signed-in user's household. */
    public Long householdId() {
        return CurrentUser.get().householdId();
    }

    public void assertCanView(Long memberId) {
        if (!visibleMemberIds().contains(memberId)) {
            throw new ForbiddenException("You do not have access to this family member's records");
        }
    }

    public void assertCanEdit(Long memberId) {
        if (!editableMemberIds().contains(memberId)) {
            throw new ForbiddenException("You do not have permission to modify this family member's records");
        }
    }

    public void assertAdmin() {
        if (!CurrentUser.get().isAdmin()) throw new ForbiddenException("Family administrator access required");
    }

    public void assertPlatformAdmin() {
        if (!CurrentUser.get().isPlatformAdmin()) throw new ForbiddenException("Platform administrator access required");
    }

    /**
     * Resolves a requested member scope. Null/empty means "everything I can see". Requesting any
     * member outside the caller's visibility is rejected rather than silently filtered, so a
     * consolidated figure is never presented as complete when it is not.
     */
    public Set<Long> resolveScope(Collection<Long> requested) {
        Set<Long> visible = visibleMemberIds();
        if (requested == null || requested.isEmpty()) return visible;
        for (Long id : requested) {
            if (!visible.contains(id)) throw new ForbiddenException("You do not have access to family member " + id);
        }
        return new HashSet<>(requested);
    }
}
