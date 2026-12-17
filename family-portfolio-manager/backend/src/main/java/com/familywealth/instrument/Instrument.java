package com.familywealth.instrument;

import com.familywealth.common.entity.Auditable;
import com.familywealth.transaction.domain.AssetType;
import jakarta.persistence.*;

@Entity
@Table(name = "instruments")
public class Instrument extends Auditable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Enumerated(EnumType.STRING)
    @Column(name = "asset_type", nullable = false)
    private AssetType assetType;
    @Column(nullable = false)
    private String name;
    private String symbol;
    private String exchange;
    private String isin;
    @Column(name = "scheme_code")
    private String schemeCode;
    private String amc;
    @Column(name = "fund_category")
    private String fundCategory;
    @Column(name = "plan_type")
    private String planType;
    @Column(name = "option_type")
    private String optionType;
    private String sector;
    @Column(name = "market_cap_bucket")
    private String marketCapBucket;
    @Column(nullable = false, columnDefinition = "bpchar(3)")
    private String currency = "INR";
    private boolean active = true;
    @Column(name = "provider_symbol")
    private String providerSymbol;
    /** Set when the instrument is private to one family (no market identifier); null = shared by everyone. */
    @Column(name = "household_id")
    private Long householdId;

    public Long getHouseholdId() { return householdId; }
    public void setHouseholdId(Long householdId) { this.householdId = householdId; }

    /** A market identifier makes a security public information that every family may share. */
    public boolean hasMarketIdentifier() {
        return (symbol != null && !symbol.isBlank() && exchange != null && !exchange.isBlank())
                || (schemeCode != null && !schemeCode.isBlank()) || (isin != null && !isin.isBlank());
    }

    public Long getId() { return id; }
    public AssetType getAssetType() { return assetType; }
    public void setAssetType(AssetType assetType) { this.assetType = assetType; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSymbol() { return symbol; }
    public void setSymbol(String symbol) { this.symbol = symbol; }
    public String getExchange() { return exchange; }
    public void setExchange(String exchange) { this.exchange = exchange; }
    public String getIsin() { return isin; }
    public void setIsin(String isin) { this.isin = isin; }
    public String getSchemeCode() { return schemeCode; }
    public void setSchemeCode(String schemeCode) { this.schemeCode = schemeCode; }
    public String getAmc() { return amc; }
    public void setAmc(String amc) { this.amc = amc; }
    public String getFundCategory() { return fundCategory; }
    public void setFundCategory(String fundCategory) { this.fundCategory = fundCategory; }
    public String getPlanType() { return planType; }
    public void setPlanType(String planType) { this.planType = planType; }
    public String getOptionType() { return optionType; }
    public void setOptionType(String optionType) { this.optionType = optionType; }
    public String getSector() { return sector; }
    public void setSector(String sector) { this.sector = sector; }
    public String getMarketCapBucket() { return marketCapBucket; }
    public String getProviderSymbol() { return providerSymbol; }
    public void setProviderSymbol(String providerSymbol) { this.providerSymbol = providerSymbol; }
    public void setMarketCapBucket(String v) { this.marketCapBucket = v; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
