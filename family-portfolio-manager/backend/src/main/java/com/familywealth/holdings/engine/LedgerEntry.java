package com.familywealth.holdings.engine;

import com.familywealth.transaction.domain.Leg;
import com.familywealth.transaction.domain.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Immutable, persistence-independent view of one ACTIVE ledger transaction for a single position
 * (family member + account + instrument). Amounts are in the transaction currency; fxRate converts
 * them to the base currency (INR) as of the transaction date.
 */
public record LedgerEntry(
        long transactionId,
        TransactionType type,
        Leg leg,
        LocalDate tradeDate,
        BigDecimal quantity,
        BigDecimal grossAmount,
        BigDecimal charges,
        BigDecimal taxes,
        BigDecimal fxRate,
        BigDecimal ratioFrom,
        BigDecimal ratioTo,
        BigDecimal costApportionPct,
        Long linkedTransactionId) {

    public LedgerEntry {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(tradeDate, "tradeDate");
        grossAmount = grossAmount == null ? BigDecimal.ZERO : grossAmount;
        charges = charges == null ? BigDecimal.ZERO : charges;
        taxes = taxes == null ? BigDecimal.ZERO : taxes;
        fxRate = fxRate == null ? BigDecimal.ONE : fxRate;
    }

    /** Convenience factory for simple buy/sell style entries in base currency. */
    public static LedgerEntry simple(long id, TransactionType type, LocalDate date, String qty, String gross, String charges) {
        return new LedgerEntry(id, type, null, date,
                qty == null ? null : new BigDecimal(qty),
                gross == null ? null : new BigDecimal(gross),
                charges == null ? null : new BigDecimal(charges),
                null, null, null, null, null, null);
    }
}
