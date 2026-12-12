package com.familywealth.watchlist;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "watchlist_items")
public class WatchlistItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "watchlist_id", nullable = false, updatable = false)
    private Long watchlistId;
    @Column(name = "instrument_id", nullable = false, updatable = false)
    private Long instrumentId;
    private String notes;
    @Column(name = "added_on", nullable = false)
    private LocalDate addedOn;
    @Column(name = "added_price")
    private BigDecimal addedPrice;
    @Column(name = "added_price_date")
    private LocalDate addedPriceDate;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected WatchlistItem() {}

    public WatchlistItem(Long watchlistId, Long instrumentId, String notes, LocalDate addedOn, BigDecimal addedPrice, LocalDate addedPriceDate) {
        this.watchlistId = watchlistId;
        this.instrumentId = instrumentId;
        this.notes = notes;
        this.addedOn = addedOn;
        this.addedPrice = addedPrice;
        this.addedPriceDate = addedPriceDate;
    }

    public Long getId() { return id; }
    public Long getWatchlistId() { return watchlistId; }
    public Long getInstrumentId() { return instrumentId; }
    public String getNotes() { return notes; }
    public void setNotes(String v) { notes = v; }
    public LocalDate getAddedOn() { return addedOn; }
    public BigDecimal getAddedPrice() { return addedPrice; }
    public LocalDate getAddedPriceDate() { return addedPriceDate; }
    /** Sets the reference price once, when the first price arrives after adding. */
    public void setAddedPrice(BigDecimal price, LocalDate date) { addedPrice = price; addedPriceDate = date; }
}
