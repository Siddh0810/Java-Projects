package com.familywealth.household;

import jakarta.persistence.*;

import java.time.Instant;

/** A one-time link that lets a new family create its own household. Only a hash of the token is stored. */
@Entity
@Table(name = "household_invites")
public class HouseholdInvite {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "token_hash", nullable = false, updatable = false)
    private String tokenHash;
    private String note;
    @Column(name = "created_by", updatable = false)
    private Long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "used_at")
    private Instant usedAt;
    @Column(name = "household_id")
    private Long householdId;
    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected HouseholdInvite() {}

    public HouseholdInvite(String tokenHash, String note, Long createdBy, Instant expiresAt) {
        this.tokenHash = tokenHash;
        this.note = note;
        this.createdBy = createdBy;
        this.expiresAt = expiresAt;
    }

    public boolean usable(Instant now) { return usedAt == null && revokedAt == null && now.isBefore(expiresAt); }
    public void use(Long household) { usedAt = Instant.now(); householdId = household; }
    public void revoke() { if (usedAt == null) revokedAt = Instant.now(); }

    public Long getId() { return id; }
    public String getNote() { return note; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getUsedAt() { return usedAt; }
    public Long getHouseholdId() { return householdId; }
    public Instant getRevokedAt() { return revokedAt; }
}
