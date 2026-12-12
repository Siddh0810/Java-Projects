package com.familywealth.account;

import com.familywealth.holdings.engine.CostBasisMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.LocalDate;
import java.util.List;

public final class AccountDtos {
    private AccountDtos() {}

    public record OwnerDto(@NotNull Long familyMemberId, @NotNull AccountOwnership.OwnershipRole role) {}

    public record AccountRequest(
            @NotBlank @Size(max = 150) String name,
            @NotNull AccountType accountType,
            @Size(max = 150) String institution,
            @Size(max = 40) @Pattern(regexp = "^[Xx*\\-\\s0-9A-Za-z]*$", message = "Use a masked reference such as XXXX1234") String accountRefMasked,
            @Size(max = 40) String folioNumber,
            @Pattern(regexp = "^[A-Z]{3}$", message = "ISO 4217 currency code") String baseCurrency,
            InvestmentAccount.HoldingMode holdingMode,
            CostBasisMethod costBasisMethod,
            LocalDate openedOn,
            LocalDate closedOn,
            @Size(max = 2000) String notes,
            @NotEmpty @Valid List<OwnerDto> owners) {}

    public record AccountView(Long id, String name, AccountType accountType, String institution, String accountRefMasked,
                              String folioNumber, String baseCurrency, InvestmentAccount.HoldingMode holdingMode,
                              CostBasisMethod costBasisMethod, LocalDate openedOn, LocalDate closedOn, String notes,
                              List<OwnerDto> owners) {}
}
