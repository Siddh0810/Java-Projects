package com.familywealth.networth;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** A dated value of an asset, or the outstanding balance of a liability. */
@Entity
@Table(name = "net_worth_values")
public class NetWorthValue {
    public enum Source { MANUAL, STATEMENT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false)
    private Long itemId;
    @Column(name = "as_of", nullable = false)
    private LocalDate asOf;
    @Column(nullable = false)
    private BigDecimal amount;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Source source;
    private String note;
    @Column(name = "created_by")
    private Long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected NetWorthValue() {}

    public NetWorthValue(Long itemId, LocalDate asOf, BigDecimal amount, Source source, String note, Long createdBy) {
        this.itemId = itemId;
        this.asOf = asOf;
        this.amount = amount;
        this.source = source;
        this.note = note;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() { createdAt = Instant.now(); }

    public Long getId() { return id; }
    public Long getItemId() { return itemId; }
    public LocalDate getAsOf() { return asOf; }
    public BigDecimal getAmount() { return amount; }
    public Source getSource() { return source; }
    public String getNote() { return note; }
    public Instant getCreatedAt() { return createdAt; }
}
