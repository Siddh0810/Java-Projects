package com.familywealth.auth.security;

import com.familywealth.auth.entity.Role;

import java.util.Set;

/** Authenticated user identity placed in the SecurityContext. */
public record AppPrincipal(Long userId, String email, String fullName, Set<Role> roles, Long linkedMemberId) {
    public boolean isAdmin() { return roles.contains(Role.ADMIN); }
    public boolean isReadOnly() { return roles.contains(Role.READ_ONLY) && !isAdmin(); }
}
