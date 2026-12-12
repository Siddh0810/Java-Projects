package com.familywealth.account;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.util.Objects;

/** Legal ownership of an account by a family member. */
@Embeddable
public class AccountOwnership {
    public enum OwnershipRole { PRIMARY, JOINT, NOMINEE, GUARDIAN }

    @Column(name = "family_member_id", nullable = false)
    private Long familyMemberId;
    @Enumerated(EnumType.STRING)
    @Column(name = "ownership_role", nullable = false)
    private OwnershipRole ownershipRole;

    protected AccountOwnership() {}

    public AccountOwnership(Long familyMemberId, OwnershipRole role) {
        this.familyMemberId = familyMemberId;
        this.ownershipRole = role;
    }

    public Long getFamilyMemberId() { return familyMemberId; }
    public OwnershipRole getOwnershipRole() { return ownershipRole; }

    @Override
    public boolean equals(Object o) {
        return o instanceof AccountOwnership other && Objects.equals(familyMemberId, other.familyMemberId);
    }

    @Override
    public int hashCode() { return Objects.hash(familyMemberId); }
}
