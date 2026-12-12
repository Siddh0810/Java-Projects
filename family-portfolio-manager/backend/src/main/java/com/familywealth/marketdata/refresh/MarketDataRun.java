package com.familywealth.marketdata.refresh;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** One refresh or back-fill run: what was asked, what happened, and every problem in plain words. */
@Entity
@Table(name = "market_data_runs")
public class MarketDataRun {
    public enum Type { PRICES, FX, BACKFILL }
    public enum Trigger { SCHEDULED, MANUAL }
    public enum Status { RUNNING, SUCCEEDED, PARTIAL, FAILED, ABANDONED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Enumerated(EnumType.STRING)
    @Column(name = "run_type", nullable = false)
    private Type type;
    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false)
    private Trigger trigger;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.RUNNING;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt = Instant.now();
    @Column(name = "finished_at")
    private Instant finishedAt;
    @Column(name = "heartbeat_at")
    private Instant heartbeatAt = Instant.now();
    private int requested;
    private int updated;
    private int unchanged;
    private int failed;
    private int unsupported;
    @JdbcTypeCode(SqlTypes.JSON)
    private String messages;
    @Column(name = "started_by")
    private Long startedBy;

    protected MarketDataRun() {}

    public MarketDataRun(Type type, Trigger trigger, Long startedBy) {
        this.type = type;
        this.trigger = trigger;
        this.startedBy = startedBy;
    }

    public void finish(Status status, int requested, int updated, int unchanged, int failed, int unsupported, String messages) {
        this.status = status;
        this.requested = requested;
        this.updated = updated;
        this.unchanged = unchanged;
        this.failed = failed;
        this.unsupported = unsupported;
        this.messages = messages;
        this.finishedAt = Instant.now();
    }

    /** Interim counts while a long run is still RUNNING (shown as progress). */
    public void progress(int requested, int updated, int unchanged, int failed, int unsupported) {
        this.requested = requested;
        this.updated = updated;
        this.unchanged = unchanged;
        this.failed = failed;
        this.unsupported = unsupported;
        this.heartbeatAt = Instant.now();
    }

    public void abandon() {
        this.status = Status.ABANDONED;
        this.finishedAt = Instant.now();
    }

    public Long getId() { return id; }
    public Type getType() { return type; }
    public Trigger getTrigger() { return trigger; }
    public Status getStatus() { return status; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public int getRequested() { return requested; }
    public int getUpdated() { return updated; }
    public int getUnchanged() { return unchanged; }
    public int getFailed() { return failed; }
    public int getUnsupported() { return unsupported; }
    public String getMessages() { return messages; }
    public Long getStartedBy() { return startedBy; }
    public Instant getHeartbeatAt() { return heartbeatAt; }
}
