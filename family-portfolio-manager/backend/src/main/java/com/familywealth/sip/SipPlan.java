package com.familywealth.sip;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "sip_plans")
public class SipPlan extends Auditable {
    public enum Frequency { MONTHLY, QUARTERLY, WEEKLY }
    public enum Status { ACTIVE, PAUSED, STOPPED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "family_member_id", nullable = false)
    private Long familyMemberId;
    @Column(name = "account_id", nullable = false)
    private Long accountId;
    @Column(name = "instrument_id", nullable = false)
    private Long instrumentId;
    @Column(nullable = false)
    private BigDecimal amount;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Frequency frequency;
    @Column(name = "day_of_month")
    private Integer dayOfMonth;
    @Column(name = "day_of_week")
    private Integer dayOfWeek;
    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;
    @Column(name = "end_date")
    private LocalDate endDate;
    @Column(name = "step_up_pct")
    private BigDecimal stepUpPct;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;
    private String notes;
    @Column(name = "created_by")
    private Long createdBy;
    @Column(name = "deleted_at")
    private Instant deletedAt;

    public Long getId() { return id; }
    public Long getFamilyMemberId() { return familyMemberId; }
    public void setFamilyMemberId(Long v) { this.familyMemberId = v; }
    public Long getAccountId() { return accountId; }
    public void setAccountId(Long v) { this.accountId = v; }
    public Long getInstrumentId() { return instrumentId; }
    public void setInstrumentId(Long v) { this.instrumentId = v; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal v) { this.amount = v; }
    public Frequency getFrequency() { return frequency; }
    public void setFrequency(Frequency v) { this.frequency = v; }
    public Integer getDayOfMonth() { return dayOfMonth; }
    public void setDayOfMonth(Integer v) { this.dayOfMonth = v; }
    public Integer getDayOfWeek() { return dayOfWeek; }
    public void setDayOfWeek(Integer v) { this.dayOfWeek = v; }
    public LocalDate getStartDate() { return startDate; }
    public void setStartDate(LocalDate v) { this.startDate = v; }
    public LocalDate getEndDate() { return endDate; }
    public void setEndDate(LocalDate v) { this.endDate = v; }
    public BigDecimal getStepUpPct() { return stepUpPct; }
    public void setStepUpPct(BigDecimal v) { this.stepUpPct = v; }
    public Status getStatus() { return status; }
    public void setStatus(Status v) { this.status = v; }
    public String getNotes() { return notes; }
    public void setNotes(String v) { this.notes = v; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long v) { this.createdBy = v; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant v) { this.deletedAt = v; }
}
