package com.familywealth.family.entity;

import jakarta.persistence.*;

import java.time.Instant;

/** Grants a user view (and optionally edit) access to one family member's financial records. */
@Entity
@Table(name = "family_member_permissions")
public class FamilyMemberPermission {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "family_member_id", nullable = false)
    private Long familyMemberId;
    @Column(name = "can_view", nullable = false)
    private boolean canView = true;
    @Column(name = "can_edit", nullable = false)
    private boolean canEdit;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected FamilyMemberPermission() {}

    public FamilyMemberPermission(Long userId, Long familyMemberId, boolean canView, boolean canEdit) {
        this.userId = userId;
        this.familyMemberId = familyMemberId;
        this.canView = canView;
        this.canEdit = canEdit;
    }

    public Long getUserId() { return userId; }
    public Long getFamilyMemberId() { return familyMemberId; }
    public boolean isCanView() { return canView; }
    public boolean isCanEdit() { return canEdit; }
}
