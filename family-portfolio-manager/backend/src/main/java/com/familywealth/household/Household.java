package com.familywealth.household;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.time.Instant;

/** One family's private space. Members, users, groups and import mappings belong to exactly one household. */
@Entity
@Table(name = "households")
public class Household extends Auditable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private String name;
    @Column(name = "terms_accepted_at")
    private Instant termsAcceptedAt;
    /** Everyone in this family must use two-step sign-in. */
    @Column(name = "require_two_factor", nullable = false)
    private boolean requireTwoFactor;

    public boolean isRequireTwoFactor() { return requireTwoFactor; }
    public void setRequireTwoFactor(boolean r) { requireTwoFactor = r; }

    protected Household() {}

    public Household(String name, Instant termsAcceptedAt) {
        this.name = name;
        this.termsAcceptedAt = termsAcceptedAt;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Instant getTermsAcceptedAt() { return termsAcceptedAt; }
}
