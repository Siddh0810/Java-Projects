package com.familywealth.marketdata;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** Normalized, provider-independent price/NAV record. */
@Entity
@Table(name = "market_prices")
public class MarketPrice {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "instrument_id", nullable = false)
    private Long instrumentId;
    @Column(name = "price_date", nullable = false)
    private LocalDate priceDate;
    @Column(nullable = false)
    private BigDecimal price;
    @Column(nullable = false, columnDefinition = "bpchar(3)")
    private String currency;
    @Column(name = "price_type", nullable = false)
    private String priceType;
    @Enumerated(EnumType.STRING)
    @Column(name = "quality_status", nullable = false)
    private DataQuality quality;
    @Column(nullable = false)
    private String provider;
    @Column(name = "market_timestamp")
    private Instant marketTimestamp;
    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt = Instant.now();
    @Column(name = "entered_by")
    private Long enteredBy;

    protected MarketPrice() {}

    public MarketPrice(Long instrumentId, LocalDate priceDate, BigDecimal price, String currency, String priceType,
                       DataQuality quality, String provider, Instant marketTimestamp, Long enteredBy) {
        this.instrumentId = instrumentId;
        this.priceDate = priceDate;
        this.price = price;
        this.currency = currency;
        this.priceType = priceType;
        this.quality = quality;
        this.provider = provider;
        this.marketTimestamp = marketTimestamp;
        this.enteredBy = enteredBy;
    }

    public Long getId() { return id; }
    public Long getInstrumentId() { return instrumentId; }
    public LocalDate getPriceDate() { return priceDate; }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; }
    public String getCurrency() { return currency; }
    public String getPriceType() { return priceType; }
    public DataQuality getQuality() { return quality; }
    public String getProvider() { return provider; }
    public Instant getMarketTimestamp() { return marketTimestamp; }
    public Instant getFetchedAt() { return fetchedAt; }
    /** A provider re-delivered this date's price (possibly revised): keep one row, record the latest value. */
    public void refresh(BigDecimal price, String priceType, DataQuality quality, Instant marketTimestamp) {
        this.price = price;
        this.priceType = priceType;
        this.quality = quality;
        this.marketTimestamp = marketTimestamp;
        this.fetchedAt = Instant.now();
    }

    public void touch(Long user) { this.fetchedAt = Instant.now(); this.enteredBy = user; }
}
