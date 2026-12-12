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
        return users.findAll().stream().map(AuthService::view).toList();
    }

    @Transactional
    public UserView create(CreateUserRequest req) {
        if (users.existsByEmailIgnoreCase(req.email())) throw new ConflictException("EMAIL_IN_USE", "Email already registered");
        if (req.linkedMemberId() != null) members.load(req.linkedMemberId());
        User u = new User();
        u.setEmail(req.email().trim().toLowerCase());
        u.setFullName(req.fullName().trim());
        u.setPasswordHash(encoder.encode(req.temporaryPassword()));
        u.setRoles(EnumSet.copyOf(req.roles()));
        u.setLinkedMemberId(req.linkedMemberId());
        users.save(u);
        audit.record("USER", u.getId(), "CREATE", null, AuthService.view(u), null);
        return AuthService.view(u);
    }

    @Transactional
    public UserView update(Long id, UpdateUserRequest req) {
        User u = users.findById(id).orElseThrow(() -> new NotFoundException("User", id));
        var before = AuthService.view(u);
        boolean removingOwnAdmin = id.equals(CurrentUser.get().userId()) && (!req.roles().contains(Role.ADMIN) || !req.enabled());
        if (removingOwnAdmin) {
            throw new BusinessRuleException("SELF_LOCKOUT", "You cannot remove your own administrator access or disable yourself");
        }
        if (req.linkedMemberId() != null) members.load(req.linkedMemberId());
        u.setRoles(EnumSet.copyOf(req.roles()));
        u.setEnabled(req.enabled());
        u.setLinkedMemberId(req.linkedMemberId());
        // Roles are re-read from the database on every request, so changes apply immediately.
        if (!req.enabled()) refreshTokens.revokeAllForUser(id);
        audit.record("USER", id, "UPDATE", before, AuthService.view(u), null);
        return AuthService.view(u);
    }

    @Transactional(readOnly = true)
    public List<MemberPermission> permissions(Long userId) {
        users.findById(userId).orElseThrow(() -> new NotFoundException("User", userId));
        return permissions.findByUserId(userId).stream()
                .map(p -> new MemberPermission(p.getFamilyMemberId(), p.isCanView(), p.isCanEdit())).toList();
    }

    @Transactional
    public List<MemberPermission> setPermissions(Long userId, PermissionsRequest req) {
        User u = users.findById(userId).orElseThrow(() -> new NotFoundException("User", userId));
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
