package com.familywealth.account;

import com.familywealth.common.entity.Auditable;
import com.familywealth.holdings.engine.CostBasisMethod;
import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "investment_accounts")
public class InvestmentAccount extends Auditable {
    public enum HoldingMode { SINGLE, JOINT, EITHER_OR_SURVIVOR }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false)
    private AccountType accountType;
    private String institution;
    /** Only a masked reference (e.g. last 4 digits) is stored; never credentials. */
    @Column(name = "account_ref_masked")
    private String accountRefMasked;
    @Column(name = "folio_number")
    private String folioNumber;
    @Column(name = "base_currency", nullable = false, columnDefinition = "bpchar(3)")
    private String baseCurrency = "INR";
    @Enumerated(EnumType.STRING)
    @Column(name = "holding_mode", nullable = false)
    private HoldingMode holdingMode = HoldingMode.SINGLE;
    @Enumerated(EnumType.STRING)
    @Column(name = "cost_basis_method", nullable = false)
    private CostBasisMethod costBasisMethod = CostBasisMethod.FIFO;
    @Column(name = "opened_on")
    private LocalDate openedOn;
    @Column(name = "closed_on")
    private LocalDate closedOn;
    private String notes;
    @Column(name = "deleted_at")
    private Instant deletedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "account_members", joinColumns = @JoinColumn(name = "account_id"))
    private Set<AccountOwnership> owners = new HashSet<>();

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public AccountType getAccountType() { return accountType; }
    public void setAccountType(AccountType accountType) { this.accountType = accountType; }
    public String getInstitution() { return institution; }
    public void setInstitution(String institution) { this.institution = institution; }
    public String getAccountRefMasked() { return accountRefMasked; }
    public void setAccountRefMasked(String v) { this.accountRefMasked = v; }
    public String getFolioNumber() { return folioNumber; }
    public void setFolioNumber(String folioNumber) { this.folioNumber = folioNumber; }
    public String getBaseCurrency() { return baseCurrency; }
    public void setBaseCurrency(String baseCurrency) { this.baseCurrency = baseCurrency; }
    public HoldingMode getHoldingMode() { return holdingMode; }
    public void setHoldingMode(HoldingMode holdingMode) { this.holdingMode = holdingMode; }
    public CostBasisMethod getCostBasisMethod() { return costBasisMethod; }
    public void setCostBasisMethod(CostBasisMethod m) { this.costBasisMethod = m; }
    public LocalDate getOpenedOn() { return openedOn; }
    public void setOpenedOn(LocalDate openedOn) { this.openedOn = openedOn; }
    public LocalDate getClosedOn() { return closedOn; }
    public void setClosedOn(LocalDate closedOn) { this.closedOn = closedOn; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
    public Set<AccountOwnership> getOwners() { return owners; }
    public boolean isOwnedBy(Long memberId) { return owners.stream().anyMatch(o -> o.getFamilyMemberId().equals(memberId)); }
}
