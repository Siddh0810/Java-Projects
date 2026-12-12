package com.familywealth.marketdata;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "fx_rates")
public class FxRate {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "from_currency", nullable = false, columnDefinition = "bpchar(3)")
    private String fromCurrency;
    @Column(name = "to_currency", nullable = false, columnDefinition = "bpchar(3)")
    private String toCurrency;
    @Column(name = "rate_date", nullable = false)
    private LocalDate rateDate;
    @Column(nullable = false)
    private BigDecimal rate;
    @Column(nullable = false)
    private String provider;
    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt = Instant.now();

    protected FxRate() {}

    public FxRate(String from, String to, LocalDate date, BigDecimal rate, String provider) {
        this.fromCurrency = from;
        this.toCurrency = to;
        this.rateDate = date;
        this.rate = rate;
        this.provider = provider;
    }

    public String getFromCurrency() { return fromCurrency; }
    public String getToCurrency() { return toCurrency; }
    public LocalDate getRateDate() { return rateDate; }
    public BigDecimal getRate() { return rate; }
    public void setRate(BigDecimal rate) { this.rate = rate; this.fetchedAt = Instant.now(); }
    public String getProvider() { return provider; }
}
