package com.familywealth.auth.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "token_hash", nullable = false, columnDefinition = "bpchar(64)")
    private String tokenHash;
    /** All tokens produced by rotating one login share a family; reuse of a revoked token revokes the family. */
    @Column(name = "family_id", nullable = false)
    private UUID familyId;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "revoked_at")
    private Instant revokedAt;
    @Column(name = "replaced_by_hash", columnDefinition = "bpchar(64)")
    private String replacedByHash;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "user_agent")
    private String userAgent;
    @Column(name = "ip_address")
    private String ipAddress;
    /** When the user signed in; carried over every rotation so the whole session has a maximum age. */
    @Column(name = "session_started_at", nullable = false, updatable = false)
    private Instant sessionStartedAt;

    protected RefreshToken() {}

    public RefreshToken(Long userId, String tokenHash, UUID familyId, Instant expiresAt, String userAgent, String ipAddress,
                        Instant sessionStartedAt) {
        this.sessionStartedAt = sessionStartedAt;
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.familyId = familyId;
        this.expiresAt = expiresAt;
        this.userAgent = userAgent == null ? null : userAgent.substring(0, Math.min(300, userAgent.length()));
        this.ipAddress = ipAddress;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getTokenHash() { return tokenHash; }
    public UUID getFamilyId() { return familyId; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getSessionStartedAt() { return sessionStartedAt; }
    public void revoke(String replacedBy) { this.revokedAt = Instant.now(); this.replacedByHash = replacedBy; }
    public boolean isActive() { return revokedAt == null && expiresAt.isAfter(Instant.now()); }
}
