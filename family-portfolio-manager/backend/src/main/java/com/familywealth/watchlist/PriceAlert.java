package com.familywealth.watchlist;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "price_alerts")
public class PriceAlert extends Auditable {
    public enum Kind { PRICE_ABOVE, PRICE_BELOW, DAY_MOVE_UP, DAY_MOVE_DOWN, DAY_MOVE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "item_id", nullable = false, updatable = false)
    private Long itemId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;
    @Column(nullable = false)
    private BigDecimal threshold;
    @Column(nullable = false)
    private boolean active = true;
    private String note;
    @Column(name = "last_triggered_at")
    private Instant lastTriggeredAt;
    @Column(name = "last_triggered_price")
    private BigDecimal lastTriggeredPrice;
    @Column(name = "last_triggered_price_date")
    private LocalDate lastTriggeredPriceDate;
    @Column(name = "trigger_count", nullable = false)
    private int triggerCount;

    protected PriceAlert() {}

    public PriceAlert(Long itemId, Kind kind, BigDecimal threshold, String note) {
        this.itemId = itemId;
        this.kind = kind;
        this.threshold = threshold;
        this.note = note;
    }

    public void triggered(BigDecimal price, LocalDate priceDate) {
        lastTriggeredAt = Instant.now();
        lastTriggeredPrice = price;
        lastTriggeredPriceDate = priceDate;
        triggerCount++;
        if (kind == Kind.PRICE_ABOVE || kind == Kind.PRICE_BELOW) active = false;   // one-shot until re-armed
    }

    public Long getId() { return id; }
    public Long getItemId() { return itemId; }
    public Kind getKind() { return kind; }
    public void setKind(Kind v) { kind = v; }
    public BigDecimal getThreshold() { return threshold; }
    public void setThreshold(BigDecimal v) { threshold = v; }
    public boolean isActive() { return active; }
    public void setActive(boolean v) { active = v; }
    public String getNote() { return note; }
    public void setNote(String v) { note = v; }
    public Instant getLastTriggeredAt() { return lastTriggeredAt; }
    public BigDecimal getLastTriggeredPrice() { return lastTriggeredPrice; }
    public LocalDate getLastTriggeredPriceDate() { return lastTriggeredPriceDate; }
    public int getTriggerCount() { return triggerCount; }
}
