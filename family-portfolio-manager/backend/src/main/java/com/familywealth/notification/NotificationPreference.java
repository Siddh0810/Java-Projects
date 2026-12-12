package com.familywealth.notification;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "notification_preferences")
public class NotificationPreference {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private NotificationType type;
    @Column(name = "in_app", nullable = false)
    private boolean inApp;
    @Column(nullable = false)
    private boolean email;
    private BigDecimal threshold;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected NotificationPreference() {}

    public NotificationPreference(Long userId, NotificationType type) {
        this.userId = userId;
        this.type = type;
        this.inApp = type.defaultInApp;
        this.email = type.defaultEmail;
        this.threshold = type.defaultThreshold;
    }

    public void set(boolean inApp, boolean email, BigDecimal threshold) {
        this.inApp = inApp;
        this.email = email;
        this.threshold = threshold;
        this.updatedAt = Instant.now();
    }

    public Long getUserId() { return userId; }
    public NotificationType getType() { return type; }
    public boolean isInApp() { return inApp; }
    public boolean isEmail() { return email; }
    public BigDecimal getThreshold() { return threshold; }
}
