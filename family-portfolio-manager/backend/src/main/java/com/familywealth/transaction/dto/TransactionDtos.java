package com.familywealth.transaction.dto;

import com.familywealth.transaction.domain.*;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public final class TransactionDtos {
    private TransactionDtos() {}

    public record TransactionRequest(
            @NotNull Long familyMemberId,
            @NotNull Long accountId,
            Long instrumentId,
            @NotNull TransactionType type,
            @NotNull @PastOrPresent LocalDate tradeDate,
            LocalDate settlementDate,
            @Digits(integer = 20, fraction = 8) BigDecimal quantity,
            @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 8) BigDecimal price,
            @DecimalMin("0") @Digits(integer = 20, fraction = 4) BigDecimal grossAmount,
            @DecimalMin("0") @Digits(integer = 20, fraction = 4) BigDecimal charges,
            @DecimalMin("0") @Digits(integer = 20, fraction = 4) BigDecimal taxes,
            @Pattern(regexp = "^[A-Z]{3}$") String currency,
            @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 10) BigDecimal fxRate,
            @DecimalMin(value = "0", inclusive = false) BigDecimal ratioFrom,
            @DecimalMin(value = "0", inclusive = false) BigDecimal ratioTo,
            @Size(max = 100) String externalReference,
            @Size(max = 2000) String notes) {}

    public record CorrectionRequest(@NotNull @jakarta.validation.Valid TransactionRequest transaction,
                                    @NotBlank @Size(max = 500) String reason) {}

    public record ReversalRequest(@NotBlank @Size(max = 500) String reason) {}

    /** Move holdings between family members/accounts carrying cost basis and acquisition dates (no P&L). */
    public record TransferRequest(
            @NotNull Long fromMemberId, @NotNull Long fromAccountId,
            @NotNull Long toMemberId, @NotNull Long toAccountId,
            @NotNull Long instrumentId,
            @NotNull @PastOrPresent LocalDate tradeDate,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal quantity,
            @Size(max = 2000) String notes) {}

    /** Old shares are extinguished and replaced by shares of the surviving company; cost carries over. */
    public record MergerRequest(
            @NotNull Long familyMemberId, @NotNull Long accountId,
            @NotNull Long fromInstrumentId, @NotNull Long toInstrumentId,
            @NotNull @PastOrPresent LocalDate effectiveDate,
            @DecimalMin(value = "0", inclusive = false) BigDecimal newQuantity,
            @DecimalMin(value = "0", inclusive = false) BigDecimal newSharesPerOldShare,
            @Size(max = 2000) String notes) {}

    /** Parent continues; a fraction of its cost moves to the resulting company's new shares. */
    public record DemergerRequest(
            @NotNull Long familyMemberId, @NotNull Long accountId,
            @NotNull Long parentInstrumentId, @NotNull Long childInstrumentId,
            @NotNull @PastOrPresent LocalDate effectiveDate,
            @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax(value = "1", inclusive = false) BigDecimal costApportionPct,
            @DecimalMin(value = "0", inclusive = false) BigDecimal childQuantity,
            @DecimalMin(value = "0", inclusive = false) BigDecimal childSharesPerParentShare,
            @Size(max = 2000) String notes) {}

    public record TransactionView(
            Long id, Long familyMemberId, Long accountId, Long instrumentId, String instrumentName, String instrumentSymbol,
            AssetType assetType, TransactionType type, Leg leg, LocalDate tradeDate, LocalDate settlementDate,
            BigDecimal quantity, BigDecimal price, BigDecimal grossAmount, BigDecimal charges, BigDecimal taxes,
            BigDecimal netAmount, String currency, BigDecimal fxRate, BigDecimal ratioFrom, BigDecimal ratioTo,
            BigDecimal costApportionPct, Long linkedTransactionId, TransactionSource source, String externalReference,
            String notes, TransactionStatus status, Long supersedesId, String statusReason, Long createdBy,
            Instant createdAt, Instant updatedAt) {}

    public record PostingResult(TransactionView transaction, boolean idempotentReplay) {}
}
