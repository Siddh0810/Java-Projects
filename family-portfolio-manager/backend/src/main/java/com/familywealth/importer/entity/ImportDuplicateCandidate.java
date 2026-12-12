package com.familywealth.importer.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "import_duplicate_candidates")
public class ImportDuplicateCandidate {
    public enum MatchType { EXTERNAL_REF, SAME_FILE, SIMILAR }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "import_record_id", nullable = false)
    private Long importRecordId;
    @Column(name = "ledger_transaction_id", nullable = false)
    private Long ledgerTransactionId;
    @Enumerated(EnumType.STRING)
    @Column(name = "match_type", nullable = false)
    private MatchType matchType;
    @Column(name = "similarity_score", nullable = false)
    private BigDecimal similarityScore;
    private String resolution;
    @Column(name = "resolved_by")
    private Long resolvedBy;
    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected ImportDuplicateCandidate() {}

    public ImportDuplicateCandidate(Long recordId, Long ledgerTransactionId, MatchType type, BigDecimal score) {
        this.importRecordId = recordId;
        this.ledgerTransactionId = ledgerTransactionId;
        this.matchType = type;
        this.similarityScore = score;
    }

    public void resolve(String resolution, Long userId) {
        this.resolution = resolution;
        this.resolvedBy = userId;
        this.resolvedAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getImportRecordId() { return importRecordId; }
    public Long getLedgerTransactionId() { return ledgerTransactionId; }
    public MatchType getMatchType() { return matchType; }
    public BigDecimal getSimilarityScore() { return similarityScore; }
    public String getResolution() { return resolution; }
}
