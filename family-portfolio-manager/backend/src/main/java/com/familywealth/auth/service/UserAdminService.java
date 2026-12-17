package com.familywealth.auth.service;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.dto.AuthDtos.UserView;
import com.familywealth.auth.dto.UserAdminDtos.*;
import com.familywealth.auth.entity.Role;
import com.familywealth.auth.entity.User;
import com.familywealth.auth.repository.RefreshTokenRepository;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.family.entity.FamilyMemberPermission;
import com.familywealth.family.repository.FamilyMemberPermissionRepository;
import com.familywealth.family.service.FamilyMemberService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;

@Service
public class UserAdminService {
    private final UserRepository users;
    private final FamilyMemberPermissionRepository permissions;
    private final RefreshTokenRepository refreshTokens;
    private final FamilyMemberService members;
    private final PasswordEncoder encoder;
    private final AuditService audit;

    public UserAdminService(UserRepository users, FamilyMemberPermissionRepository permissions, RefreshTokenRepository refreshTokens,
                            FamilyMemberService members, PasswordEncoder encoder, AuditService audit) {
        this.users = users;
        this.permissions = permissions;
        this.refreshTokens = refreshTokens;
        this.members = members;
        this.encoder = encoder;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<UserView> list() {
        return users.findByHouseholdIdOrderByIdAsc(CurrentUser.get().householdId()).stream().map(AuthService::view).toList();
    }

    /** A user of the caller's household; another household's user is "not found". */
    private User own(Long id) {
        return users.findById(id).filter(u -> u.getHouseholdId().equals(CurrentUser.get().householdId()))
                .orElseThrow(() -> new NotFoundException("User", id));
    }

    /** Only a platform administrator may grant or remove the platform role; family admins keep it as it was. */
    private java.util.Set<Role> allowedRoles(java.util.Set<Role> requested, java.util.Set<Role> current) {
        EnumSet<Role> roles = EnumSet.copyOf(requested);
        if (!CurrentUser.get().isPlatformAdmin()) {
            if (current.contains(Role.PLATFORM_ADMIN)) roles.add(Role.PLATFORM_ADMIN); else roles.remove(Role.PLATFORM_ADMIN);
        }
        return roles;
    }

    @Transactional
    public UserView create(CreateUserRequest req) {
        if (users.existsByEmailIgnoreCase(req.email())) throw new ConflictException("EMAIL_IN_USE", "Email already registered");
        if (req.linkedMemberId() != null) members.load(req.linkedMemberId());
        User u = new User();
        u.setEmail(req.email().trim().toLowerCase());
        u.setFullName(req.fullName().trim());
        u.setPasswordHash(encoder.encode(req.temporaryPassword()));
        u.setRoles(allowedRoles(req.roles(), EnumSet.noneOf(Role.class)));
        u.setLinkedMemberId(req.linkedMemberId());
        u.setHouseholdId(CurrentUser.get().householdId());
        users.save(u);
        audit.record("USER", u.getId(), "CREATE", null, AuthService.view(u), null);
        return AuthService.view(u);
    }

    @Transactional
    public UserView update(Long id, UpdateUserRequest req) {
        User u = own(id);
        if (u.hasRole(Role.PLATFORM_ADMIN) && !CurrentUser.get().isPlatformAdmin()) {
            // Otherwise a second family administrator could disable or demote the person who runs the whole app.
            throw new com.familywealth.common.exception.ForbiddenException("Only the platform administrator can change the platform administrator's account");
        }
        var before = AuthService.view(u);
        boolean removingOwnAdmin = id.equals(CurrentUser.get().userId()) && (!req.roles().contains(Role.ADMIN) || !req.enabled()
                || (u.hasRole(Role.PLATFORM_ADMIN) && !req.roles().contains(Role.PLATFORM_ADMIN)));
        if (removingOwnAdmin) {
            throw new BusinessRuleException("SELF_LOCKOUT", "You cannot remove your own administrator access or disable yourself");
        }
        if (req.linkedMemberId() != null) members.load(req.linkedMemberId());
        u.setRoles(allowedRoles(req.roles(), u.getRoles()));
        u.setEnabled(req.enabled());
        u.setLinkedMemberId(req.linkedMemberId());
        // Roles are re-read from the database on every request, so changes apply immediately.
        if (!req.enabled()) refreshTokens.revokeAllForUser(id);
        audit.record("USER", id, "UPDATE", before, AuthService.view(u), null);
        return AuthService.view(u);
    }

    @Transactional(readOnly = true)
    public List<MemberPermission> permissions(Long userId) {
        own(userId);
        return permissions.findByUserId(userId).stream()
                .map(p -> new MemberPermission(p.getFamilyMemberId(), p.isCanView(), p.isCanEdit())).toList();
    }

    @Transactional
    public List<MemberPermission> setPermissions(Long userId, PermissionsRequest req) {
        User u = own(userId);
        var before = permissions(userId);
        permissions.deleteByUserId(userId);
        permissions.flush();
        for (MemberPermission p : req.permissions()) {
            members.load(p.familyMemberId());
            if (p.canEdit() && u.hasRole(Role.READ_ONLY) && !u.hasRole(Role.ADMIN)) {
                throw new BusinessRuleException("READ_ONLY_USER", "Read-only users cannot be granted edit permission");
            }
            if (p.canView() || p.canEdit()) {
                permissions.save(new FamilyMemberPermission(userId, p.familyMemberId(), true, p.canEdit()));
            }
        }
        audit.record("USER_PERMISSIONS", userId, "UPDATE", before, req.permissions(), null);
        return permissions(userId);
    }
}
