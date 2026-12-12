package com.familywealth.snapshot;

import com.familywealth.common.money.FinancialMath;
import com.familywealth.transaction.domain.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A P&amp;L entry booked to an account rather than a holding: a fee or tax charged to the account, or
 * a dividend received into it. These count towards total P&amp;L but not towards any position.
 */
public record AccountLevelEntry(Long memberId, TransactionType type, LocalDate date,
                                BigDecimal incomeBase, BigDecimal taxesWithheldBase, BigDecimal expenseBase) {

    /** From rows of {@code LedgerTransactionRepository.findAccountLevelPnl}: memberId, type, date, gross, taxes, net, fx. */
    public static List<AccountLevelEntry> of(List<Object[]> rows) {
        return rows.stream().map(r -> {
            TransactionType type = (TransactionType) r[1];
            BigDecimal fx = r[6] == null ? BigDecimal.ONE : (BigDecimal) r[6];
            BigDecimal gross = FinancialMath.money(((BigDecimal) r[3]).multiply(fx));
            BigDecimal taxes = FinancialMath.money(((BigDecimal) r[4]).multiply(fx));
            BigDecimal net = FinancialMath.money(((BigDecimal) r[5]).multiply(fx));
            boolean income = type == TransactionType.DIVIDEND_RECEIPT;
            return new AccountLevelEntry((Long) r[0], type, (LocalDate) r[2],
                    income ? gross : BigDecimal.ZERO, income ? taxes : BigDecimal.ZERO, income ? BigDecimal.ZERO : net);
        }).toList();
    }
}
