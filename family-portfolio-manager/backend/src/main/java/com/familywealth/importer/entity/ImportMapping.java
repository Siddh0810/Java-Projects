package com.familywealth.importer.entity;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * A remembered answer to "what does this value in my file mean?": an instrument, family member,
 * account or transaction type. Applied automatically to later imports from the same source.
 */
@Entity
@Table(name = "import_mappings")
public class ImportMapping {
    public enum Type { INSTRUMENT, MEMBER, ACCOUNT, TRANSACTION_TYPE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "household_id", nullable = false)
    private Long householdId;
    @Column(name = "source_code", nullable = false)
    private String sourceCode;
    @Enumerated(EnumType.STRING)
    @Column(name = "mapping_type", nullable = false)
    private Type mappingType;
    @Column(name = "source_value", nullable = false)
    private String sourceValue;
    @Column(name = "target_id")
    private Long targetId;
    @Column(name = "target_value")
    private String targetValue;
    @Column(name = "created_by")
    private Long createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected ImportMapping() {}

    public ImportMapping(String sourceCode, Type type, String sourceValue, Long targetId, String targetValue, Long createdBy) {
        this.sourceCode = sourceCode;
        this.mappingType = type;
        this.sourceValue = sourceValue;
        this.targetId = targetId;
        this.targetValue = targetValue;
        this.createdBy = createdBy;
    }

    public void retarget(Long targetId, String targetValue) {
        this.targetId = targetId;
        this.targetValue = targetValue;
    }

    public Long getId() { return id; }
    public String getSourceCode() { return sourceCode; }
    public Type getMappingType() { return mappingType; }
    public String getSourceValue() { return sourceValue; }
    public Long getTargetId() { return targetId; }
    public String getTargetValue() { return targetValue; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getCreatedBy() { return createdBy; }
    public Long getHouseholdId() { return householdId; }
    public void setHouseholdId(Long householdId) { this.householdId = householdId; }
}
