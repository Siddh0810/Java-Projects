package com.familywealth.watchlist;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "watchlists")
public class Watchlist extends Auditable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;
    @Column(nullable = false)
    private String name;
    private String notes;
    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Watchlist() {}

    public Watchlist(Long userId, String name, String notes) {
        this.userId = userId;
        this.name = name;
        this.notes = notes;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getName() { return name; }
    public void setName(String v) { name = v; }
    public String getNotes() { return notes; }
    public void setNotes(String v) { notes = v; }
    public Instant getDeletedAt() { return deletedAt; }
    public void delete() { deletedAt = Instant.now(); }
}
