package com.familywealth.auth.security;

import com.familywealth.auth.entity.Role;

import java.util.Set;

/**
 * Authenticated user identity placed in the SecurityContext. {@code householdId} is the family the user belongs
 * to; every financial record they can reach belongs to it.
 */
public record AppPrincipal(Long userId, String email, String fullName, Set<Role> roles, Long linkedMemberId, Long householdId) {
    /** Administrator of their own household (not of the installation). */
    public boolean isAdmin() { return roles.contains(Role.ADMIN); }
    /** Runs the installation: market data, invites, health. Grants no access to any household's finances. */
    public boolean isPlatformAdmin() { return roles.contains(Role.PLATFORM_ADMIN); }
    public boolean isReadOnly() { return roles.contains(Role.READ_ONLY) && !isAdmin(); }
}
