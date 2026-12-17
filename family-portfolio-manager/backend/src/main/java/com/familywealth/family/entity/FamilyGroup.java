package com.familywealth.family.entity;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.util.HashSet;
import java.util.Set;

/** A saved custom set of family members for consolidated viewing (e.g. "Parents"). */
@Entity
@Table(name = "family_groups")
public class FamilyGroup extends Auditable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "household_id", nullable = false)
    private Long householdId;
    @Column(nullable = false)
    private String name;
    private String description;
    @Column(name = "created_by")
    private Long createdBy;
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "family_group_members", joinColumns = @JoinColumn(name = "group_id"))
    @Column(name = "member_id")
    private Set<Long> memberIds = new HashSet<>();

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public Set<Long> getMemberIds() { return memberIds; }
    public void setMemberIds(Set<Long> memberIds) { this.memberIds = memberIds; }
    public Long getHouseholdId() { return householdId; }
    public void setHouseholdId(Long householdId) { this.householdId = householdId; }
}
