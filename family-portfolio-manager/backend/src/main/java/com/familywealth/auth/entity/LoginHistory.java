package com.familywealth.auth.entity;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "login_history")
public class LoginHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id")
    private Long userId;
    private String email;
    private boolean success;
    private String reason;
    @Column(name = "ip_address")
    private String ipAddress;
    @Column(name = "user_agent")
    private String userAgent;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected LoginHistory() {}

    public LoginHistory(Long userId, String email, boolean success, String reason, String ip, String userAgent) {
        this.userId = userId;
        this.email = email;
        this.success = success;
        this.reason = reason;
        this.ipAddress = ip;
        this.userAgent = userAgent == null ? null : userAgent.substring(0, Math.min(300, userAgent.length()));
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getEmail() { return email; }
    public boolean isSuccess() { return success; }
    public String getReason() { return reason; }
    public String getIpAddress() { return ipAddress; }
    public Instant getCreatedAt() { return createdAt; }
}
