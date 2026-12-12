package com.familywealth.notification;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "notifications")
public class Notification {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;
    @Column(nullable = false)
    private String type;
    @Column(nullable = false)
    private String title;
    private String body;
    private String link;
    @Column(name = "dedupe_key")
    private String dedupeKey;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "read_at")
    private Instant readAt;
    @Column(nullable = false)
    private boolean hidden;
    @Column(name = "emailed_at")
    private Instant emailedAt;

    protected Notification() {}

    public Notification(Long userId, String type, String title, String body, String link, String dedupeKey) {
        this.userId = userId;
        this.type = type;
        this.title = title;
        this.body = body;
        this.link = link;
        this.dedupeKey = dedupeKey;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getType() { return type; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public String getLink() { return link; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReadAt() { return readAt; }
    public void markRead() { if (readAt == null) readAt = Instant.now(); }
    public boolean isHidden() { return hidden; }
    public void hide() { hidden = true; }
    public Instant getEmailedAt() { return emailedAt; }
    public void emailed() { emailedAt = Instant.now(); }
}
