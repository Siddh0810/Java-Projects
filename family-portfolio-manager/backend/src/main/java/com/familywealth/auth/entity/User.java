package com.familywealth.auth.entity;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

@Entity
@Table(name = "users")
public class User extends Auditable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "household_id", nullable = false)
    private Long householdId;
    @Column(nullable = false)
    private String email;
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;
    @Column(name = "full_name", nullable = false)
    private String fullName;
    private boolean enabled = true;
    @Column(name = "linked_member_id")
    private Long linkedMemberId;
    @Column(name = "failed_logins")
    private int failedLogins;
    @Column(name = "locked_until")
    private Instant lockedUntil;
    @Column(name = "password_changed_at", nullable = false)
    private Instant passwordChangedAt = Instant.now();
    /** Authenticator secret, encrypted; set during setup, in use once {@link #totpEnabledAt} is set. */
    @Column(name = "totp_secret")
    private byte[] totpSecret;
    @Column(name = "totp_enabled_at")
    private Instant totpEnabledAt;
    /** The last code step accepted: a code is never accepted twice. */
    @Column(name = "totp_last_step")
    private Long totpLastStep;

    public byte[] getTotpSecret() { return totpSecret; }
    public void setTotpSecret(byte[] s) { totpSecret = s; }
    public Instant getTotpEnabledAt() { return totpEnabledAt; }
    public void setTotpEnabledAt(Instant t) { totpEnabledAt = t; }
    public boolean isTwoFactorEnabled() { return totpEnabledAt != null; }
    public Long getTotpLastStep() { return totpLastStep; }
    /** When the first-time tour was finished or skipped (null: show it). */
    @Column(name = "tour_completed_at")
    private Instant tourCompletedAt;
    public Instant getTourCompletedAt() { return tourCompletedAt; }
    public void setTourCompletedAt(Instant t) { tourCompletedAt = t; }
    public void setTotpLastStep(Long s) { totpLastStep = s; }

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role_code")
    @Enumerated(EnumType.STRING)
    private Set<Role> roles = EnumSet.noneOf(Role.class);

    public Long getId() { return id; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Long getLinkedMemberId() { return linkedMemberId; }
    public void setLinkedMemberId(Long linkedMemberId) { this.linkedMemberId = linkedMemberId; }
    public int getFailedLogins() { return failedLogins; }
    public void setFailedLogins(int failedLogins) { this.failedLogins = failedLogins; }
    public Instant getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(Instant lockedUntil) { this.lockedUntil = lockedUntil; }
    public Instant getPasswordChangedAt() { return passwordChangedAt; }
    public void setPasswordChangedAt(Instant passwordChangedAt) { this.passwordChangedAt = passwordChangedAt; }
    public Set<Role> getRoles() { return roles; }
    public void setRoles(Set<Role> roles) { this.roles = roles; }
    public boolean hasRole(Role r) { return roles.contains(r); }
    public Long getHouseholdId() { return householdId; }
    public void setHouseholdId(Long householdId) { this.householdId = householdId; }
}
