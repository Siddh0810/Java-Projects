package com.familywealth.transaction.entity;

import com.familywealth.common.entity.Auditable;
import com.familywealth.transaction.domain.*;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One row of the central ledger. Financial fields are never edited in place: corrections create a
 * new row (supersedesId) and mark this one SUPERSEDED; deletions mark it REVERSED.
 */
@Entity
@Table(name = "ledger_transactions")
public class LedgerTransaction extends Auditable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "family_member_id", nullable = false)
    private Long familyMemberId;
    @Column(name = "account_id", nullable = false)
    private Long accountId;
    @Column(name = "instrument_id")
    private Long instrumentId;
    @Enumerated(EnumType.STRING)
    @Column(name = "asset_type")
    private AssetType assetType;
    @Enumerated(EnumType.STRING)
    @Column(name = "txn_type", nullable = false)
    private TransactionType type;
    @Enumerated(EnumType.STRING)
    private Leg leg;
    @Column(name = "trade_date", nullable = false)
    private LocalDate tradeDate;
    @Column(name = "settlement_date")
    private LocalDate settlementDate;
    private BigDecimal quantity;
    private BigDecimal price;
    @Column(name = "gross_amount", nullable = false)
    private BigDecimal grossAmount = BigDecimal.ZERO;
    @Column(nullable = false)
    private BigDecimal charges = BigDecimal.ZERO;
    @Column(nullable = false)
    private BigDecimal taxes = BigDecimal.ZERO;
    @Column(name = "net_amount", nullable = false)
    private BigDecimal netAmount = BigDecimal.ZERO;
    @Column(nullable = false, columnDefinition = "bpchar(3)")
    private String currency = "INR";
    @Column(name = "fx_rate", nullable = false)
    private BigDecimal fxRate = BigDecimal.ONE;
    @Column(name = "ratio_from")
    private BigDecimal ratioFrom;
    @Column(name = "ratio_to")
    private BigDecimal ratioTo;
    @Column(name = "cost_apportion_pct")
    private BigDecimal costApportionPct;
    @Column(name = "linked_transaction_id")
    private Long linkedTransactionId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionSource source = TransactionSource.MANUAL;
    @Column(name = "external_reference")
    private String externalReference;
    @Column(name = "idempotency_key")
    private String idempotencyKey;
    @Column(name = "import_record_id")
    private Long importRecordId;
    private String notes;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionStatus status = TransactionStatus.ACTIVE;
    @Column(name = "supersedes_id")
    private Long supersedesId;
    @Column(name = "status_reason")
    private String statusReason;
    @Column(name = "created_by")
    private Long createdBy;
    @Column(name = "updated_by")
    private Long updatedBy;

    public Long getId() { return id; }
    public Long getFamilyMemberId() { return familyMemberId; }
    public void setFamilyMemberId(Long v) { this.familyMemberId = v; }
    public Long getAccountId() { return accountId; }
    public void setAccountId(Long v) { this.accountId = v; }
    public Long getInstrumentId() { return instrumentId; }
    public void setInstrumentId(Long v) { this.instrumentId = v; }
    public AssetType getAssetType() { return assetType; }
    public void setAssetType(AssetType v) { this.assetType = v; }
    public TransactionType getType() { return type; }
    public void setType(TransactionType v) { this.type = v; }
    public Leg getLeg() { return leg; }
    public void setLeg(Leg v) { this.leg = v; }
    public LocalDate getTradeDate() { return tradeDate; }
    public void setTradeDate(LocalDate v) { this.tradeDate = v; }
    public LocalDate getSettlementDate() { return settlementDate; }
    public void setSettlementDate(LocalDate v) { this.settlementDate = v; }
    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal v) { this.quantity = v; }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal v) { this.price = v; }
    public BigDecimal getGrossAmount() { return grossAmount; }
    public void setGrossAmount(BigDecimal v) { this.grossAmount = v; }
    public BigDecimal getCharges() { return charges; }
    public void setCharges(BigDecimal v) { this.charges = v; }
    public BigDecimal getTaxes() { return taxes; }
    public void setTaxes(BigDecimal v) { this.taxes = v; }
    public BigDecimal getNetAmount() { return netAmount; }
    public void setNetAmount(BigDecimal v) { this.netAmount = v; }
    public String getCurrency() { return currency; }
    public void setCurrency(String v) { this.currency = v; }
    public BigDecimal getFxRate() { return fxRate; }
    public void setFxRate(BigDecimal v) { this.fxRate = v; }
    public BigDecimal getRatioFrom() { return ratioFrom; }
    public void setRatioFrom(BigDecimal v) { this.ratioFrom = v; }
    public BigDecimal getRatioTo() { return ratioTo; }
    public void setRatioTo(BigDecimal v) { this.ratioTo = v; }
    public BigDecimal getCostApportionPct() { return costApportionPct; }
    public void setCostApportionPct(BigDecimal v) { this.costApportionPct = v; }
    public Long getLinkedTransactionId() { return linkedTransactionId; }
    public void setLinkedTransactionId(Long v) { this.linkedTransactionId = v; }
    public TransactionSource getSource() { return source; }
    public void setSource(TransactionSource v) { this.source = v; }
    public String getExternalReference() { return externalReference; }
    public void setExternalReference(String v) { this.externalReference = v; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String v) { this.idempotencyKey = v; }
    public Long getImportRecordId() { return importRecordId; }
    public void setImportRecordId(Long v) { this.importRecordId = v; }
    public String getNotes() { return notes; }
    public void setNotes(String v) { this.notes = v; }
    public TransactionStatus getStatus() { return status; }
    public void setStatus(TransactionStatus v) { this.status = v; }
    public Long getSupersedesId() { return supersedesId; }
    public void setSupersedesId(Long v) { this.supersedesId = v; }
    public String getStatusReason() { return statusReason; }
    public void setStatusReason(String v) { this.statusReason = v; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long v) { this.createdBy = v; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long v) { this.updatedBy = v; }

    public boolean isActive() { return status == TransactionStatus.ACTIVE; }
}
