package com.familywealth.topup;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDate;

/** "Tell me when this index fund is down at least drop_pct % by midday." One rule per user and fund. */
@Entity
@Table(name = "topup_rules")
public class TopupRule extends Auditable {
    public enum ReferenceKind { INDEX, ETF }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;
    @Column(name = "instrument_id", nullable = false)
    private Long instrumentId;
    @Enumerated(EnumType.STRING)
    @Column(name = "reference_kind", nullable = false)
    private ReferenceKind referenceKind;
    @Enumerated(EnumType.STRING)
    @Column(name = "index_code")
    private TrackedIndex indexCode;
    @Column(name = "reference_instrument_id")
    private Long referenceInstrumentId;
    @Column(name = "drop_pct", nullable = false)
    private BigDecimal dropPct;
    @Column(nullable = false)
    private boolean active = true;
    @Column(name = "last_alerted_on")
    private LocalDate lastAlertedOn;

    protected TopupRule() {}

    public TopupRule(Long userId) { this.userId = userId; }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public Long getInstrumentId() { return instrumentId; }
    public void setInstrumentId(Long v) { instrumentId = v; }
    public ReferenceKind getReferenceKind() { return referenceKind; }
    public TrackedIndex getIndexCode() { return indexCode; }
    public Long getReferenceInstrumentId() { return referenceInstrumentId; }
    public void followIndex(TrackedIndex index) { referenceKind = ReferenceKind.INDEX; indexCode = index; referenceInstrumentId = null; }
    public void followEtf(Long etfId) { referenceKind = ReferenceKind.ETF; referenceInstrumentId = etfId; indexCode = null; }
    public BigDecimal getDropPct() { return dropPct; }
    public void setDropPct(BigDecimal v) { dropPct = v; }
    public boolean isActive() { return active; }
    public void setActive(boolean v) { active = v; }
    public LocalDate getLastAlertedOn() { return lastAlertedOn; }
    public void setLastAlertedOn(LocalDate d) { lastAlertedOn = d; }
}
