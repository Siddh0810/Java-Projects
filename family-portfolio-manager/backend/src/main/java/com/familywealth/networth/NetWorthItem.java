package com.familywealth.networth;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "net_worth_items")
public class NetWorthItem extends Auditable {
    public enum Kind { ASSET, LIABILITY }

    public enum Category {
        // assets
        FIXED_DEPOSIT(Kind.ASSET, "Fixed deposits"), RECURRING_DEPOSIT(Kind.ASSET, "Recurring deposits"), BANK_BALANCE(Kind.ASSET, "Bank balances"),
        PHYSICAL_GOLD(Kind.ASSET, "Physical gold"), SOVEREIGN_GOLD_BOND(Kind.ASSET, "Sovereign gold bonds"), BOND(Kind.ASSET, "Bonds"),
        PPF(Kind.ASSET, "PPF"), EPF(Kind.ASSET, "EPF"), NPS(Kind.ASSET, "NPS"), REAL_ESTATE(Kind.ASSET, "Real estate"),
        INSURANCE(Kind.ASSET, "Insurance (surrender value)"), CRYPTO(Kind.ASSET, "Cryptocurrency"), CASH(Kind.ASSET, "Cash"),
        OTHER_ASSET(Kind.ASSET, "Other assets"),
        // liabilities
        HOME_LOAN(Kind.LIABILITY, "Home loans"), PERSONAL_LOAN(Kind.LIABILITY, "Personal loans"), VEHICLE_LOAN(Kind.LIABILITY, "Vehicle loans"),
        EDUCATION_LOAN(Kind.LIABILITY, "Education loans"), CREDIT_CARD(Kind.LIABILITY, "Credit cards"), OTHER_LIABILITY(Kind.LIABILITY, "Other liabilities");

        public final Kind kind;
        public final String label;

        Category(Kind kind, String label) { this.kind = kind; this.label = label; }
    }

    public enum Compounding { SIMPLE, MONTHLY, QUARTERLY, HALF_YEARLY, YEARLY }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "family_member_id", nullable = false)
    private Long familyMemberId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;
    @Column(nullable = false)
    private String name;
    private String institution;
    @Column(name = "ownership_pct", nullable = false)
    private BigDecimal ownershipPct = BigDecimal.valueOf(100);
    private BigDecimal principal;
    @Column(name = "interest_rate_pct")
    private BigDecimal interestRatePct;
    @Column(name = "start_date")
    private LocalDate startDate;
    @Column(name = "maturity_date")
    private LocalDate maturityDate;
    @Enumerated(EnumType.STRING)
    private Compounding compounding;
    private BigDecimal emi;
    @Column(name = "closed_on")
    private LocalDate closedOn;
    private String notes;
    @Column(name = "created_by")
    private Long createdBy;
    @Column(name = "deleted_at")
    private Instant deletedAt;

    public Long getId() { return id; }
    public Long getFamilyMemberId() { return familyMemberId; }
    public void setFamilyMemberId(Long v) { familyMemberId = v; }
    public Kind getKind() { return kind; }
    public Category getCategory() { return category; }
    public void setCategory(Category c) { category = c; kind = c.kind; }
    public String getName() { return name; }
    public void setName(String v) { name = v; }
    public String getInstitution() { return institution; }
    public void setInstitution(String v) { institution = v; }
    public BigDecimal getOwnershipPct() { return ownershipPct; }
    public void setOwnershipPct(BigDecimal v) { ownershipPct = v; }
    public BigDecimal getPrincipal() { return principal; }
    public void setPrincipal(BigDecimal v) { principal = v; }
    public BigDecimal getInterestRatePct() { return interestRatePct; }
    public void setInterestRatePct(BigDecimal v) { interestRatePct = v; }
    public LocalDate getStartDate() { return startDate; }
    public void setStartDate(LocalDate v) { startDate = v; }
    public LocalDate getMaturityDate() { return maturityDate; }
    public void setMaturityDate(LocalDate v) { maturityDate = v; }
    public Compounding getCompounding() { return compounding; }
    public void setCompounding(Compounding v) { compounding = v; }
    public BigDecimal getEmi() { return emi; }
    public void setEmi(BigDecimal v) { emi = v; }
    public LocalDate getClosedOn() { return closedOn; }
    public void setClosedOn(LocalDate v) { closedOn = v; }
    public String getNotes() { return notes; }
    public void setNotes(String v) { notes = v; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long v) { createdBy = v; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant v) { deletedAt = v; }
}
