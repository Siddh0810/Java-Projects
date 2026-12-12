package com.familywealth.sip;

import jakarta.persistence.*;

import java.time.LocalDate;

@Entity
@Table(name = "sip_pauses")
public class SipPause {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "sip_plan_id", nullable = false)
    private Long sipPlanId;
    @Column(name = "from_date", nullable = false)
    private LocalDate fromDate;
    @Column(name = "until_date")
    private LocalDate untilDate;

    protected SipPause() {}

    public SipPause(Long planId, LocalDate from) {
        this.sipPlanId = planId;
        this.fromDate = from;
    }

    public Long getId() { return id; }
    public Long getSipPlanId() { return sipPlanId; }
    public LocalDate getFromDate() { return fromDate; }
    public LocalDate getUntilDate() { return untilDate; }
    public void end(LocalDate until) { this.untilDate = until; }
}
