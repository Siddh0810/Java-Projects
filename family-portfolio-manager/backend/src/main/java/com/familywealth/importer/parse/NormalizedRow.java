package com.familywealth.importer.parse;

import com.familywealth.transaction.domain.AssetType;
import com.familywealth.transaction.domain.TransactionType;
import com.familywealth.transaction.dto.TransactionDtos.TransactionRequest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Outcome of reading one data row: the normalized values plus every problem found. */
public record NormalizedRow(
        Long familyMemberId, Long accountId, Long instrumentId, AssetType assetType, TransactionType type,
        LocalDate tradeDate, LocalDate settlementDate,
        BigDecimal quantity, BigDecimal price, BigDecimal grossAmount, BigDecimal charges, BigDecimal taxes,
        String currency, BigDecimal fxRate, BigDecimal ratioFrom, BigDecimal ratioTo,
        String externalReference, String notes,
        /* holdings statements */ BigDecimal averageCost, BigDecimal marketValue,
        String memberLabel, String accountLabel, String instrumentLabel, String instrumentMappingKey,
        List<RowIssue> errors, List<RowIssue> warnings) {

    public record RowIssue(String field, String code, String message) {}

    public boolean valid() { return errors.isEmpty(); }

    public TransactionRequest toRequest() {
        return new TransactionRequest(familyMemberId, accountId, instrumentId, type, tradeDate, settlementDate, quantity, price,
                grossAmount, charges, taxes, currency, fxRate, ratioFrom, ratioTo, externalReference, notes);
    }
}
