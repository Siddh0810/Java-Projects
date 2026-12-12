package com.familywealth.transaction.service;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.money.FinancialMath;
import com.familywealth.config.AppProperties;
import com.familywealth.instrument.Instrument;
import com.familywealth.transaction.domain.Leg;
import com.familywealth.transaction.domain.TransactionEffect;
import com.familywealth.transaction.domain.TransactionType;
import com.familywealth.transaction.dto.TransactionDtos.TransactionRequest;
import com.familywealth.transaction.entity.LedgerTransaction;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;

import static com.familywealth.common.money.FinancialMath.money;
import static com.familywealth.common.money.FinancialMath.nz;

/**
 * Request-level validation and normalization (amount derivation, net amount, currency). Position-
 * level validity (e.g. enough units to sell on that date, considering every other transaction) is
 * enforced afterwards by replaying the ledger, so back-dated entries are checked correctly.
 */
@Component
public class TransactionValidator {
    static final LocalDate EARLIEST_TRADE_DATE = LocalDate.of(1950, 1, 1);
    private final String baseCurrency;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public TransactionValidator(AppProperties props) {
        this(props.baseCurrency(), Clock.systemDefaultZone());
    }

    TransactionValidator(String baseCurrency, Clock clock) {
        this.baseCurrency = baseCurrency;
        this.clock = clock;
    }

    /** Builds a new ledger row from a request. linked legs are created by the processing service. */
    public LedgerTransaction toEntity(TransactionRequest r, InvestmentAccount account, Instrument instrument) {
        TransactionType type = r.type();
        TransactionEffect effect = type.effect();

        if (!account.isOwnedBy(r.familyMemberId())) {
            throw invalid("MEMBER_NOT_ACCOUNT_OWNER", "The family member is not an owner of account '" + account.getName() + "'");
        }
        if (r.tradeDate().isAfter(LocalDate.now(clock))) throw invalid("FUTURE_DATE", "Trade date cannot be in the future");
        // Catches typos such as a two-digit year (0025-03-01) or 1825 for 2025; no Indian exchange or fund predates this.
        if (r.tradeDate().isBefore(EARLIEST_TRADE_DATE)) throw invalid("DATE_TOO_EARLY", "Trade date must be on or after " + EARLIEST_TRADE_DATE + "; check the year");
        if (account.getClosedOn() != null && r.tradeDate().isAfter(account.getClosedOn())) {
            throw invalid("ACCOUNT_CLOSED", "Account was closed on " + account.getClosedOn());
        }
        if (r.settlementDate() != null && r.settlementDate().isBefore(r.tradeDate())) {
            throw invalid("INVALID_SETTLEMENT_DATE", "Settlement date cannot be before trade date");
        }
        if (type.requiresInstrument() && instrument == null) throw invalid("INSTRUMENT_REQUIRED", type + " requires an investment instrument");
        if (type.forbidsInstrument() && instrument != null) throw invalid("INSTRUMENT_NOT_ALLOWED", type + " is an account-level cash transaction");
        if (instrument != null && !type.allowsAssetType(instrument.getAssetType())) {
            throw invalid("TYPE_NOT_ALLOWED_FOR_ASSET", type + " is not valid for " + instrument.getAssetType()
                    + (instrument.getAssetType().isMutualFund() ? " (use mutual fund transaction types)" : " (mutual fund types apply only to mutual funds)"));
        }
        if (type == TransactionType.MERGER || type == TransactionType.DEMERGER) {
            throw invalid("USE_CORPORATE_ACTION_ENDPOINT", "Record mergers and demergers through the corporate action endpoints so both legs are linked");
        }

        BigDecimal qty = r.quantity();
        BigDecimal price = r.price();
        BigDecimal gross = r.grossAmount();
        BigDecimal charges = money(nz(r.charges()));
        BigDecimal taxes = money(nz(r.taxes()));

        switch (effect) {
            case ACQUIRE, DISPOSE, INCOME_REINVEST -> {
                if (qty == null || qty.signum() <= 0) throw invalid("QUANTITY_REQUIRED", "Quantity/units must be greater than zero");
                if (gross == null && price == null) throw invalid("AMOUNT_REQUIRED", "Provide the price/NAV or the gross amount");
                if (gross == null) gross = money(qty.multiply(price, FinancialMath.MC));
                if (price == null) price = FinancialMath.divide(gross, qty, FinancialMath.PRICE_SCALE);
                if (gross.signum() <= 0) throw invalid("AMOUNT_REQUIRED", "Gross amount must be greater than zero");
                if (effect == TransactionEffect.DISPOSE && charges.add(taxes).compareTo(gross) > 0) {
                    throw invalid("CHARGES_EXCEED_PROCEEDS", "Charges and taxes exceed the sale value");
                }
            }
            case DISPOSE_ALL -> {
                if (qty != null && qty.signum() <= 0) throw invalid("INVALID_QUANTITY", "Units must be positive");
                if (gross == null && price != null && qty != null) gross = money(qty.multiply(price, FinancialMath.MC));
                if (gross == null || gross.signum() <= 0) throw invalid("AMOUNT_REQUIRED", "Redemption amount is required");
            }
            case INCOME, EXPENSE, CASH -> {
                if (gross == null || gross.signum() <= 0) throw invalid("AMOUNT_REQUIRED", "Amount must be greater than zero");
                if (qty != null && qty.signum() != 0 && effect != TransactionEffect.INCOME) {
                    throw invalid("QUANTITY_NOT_ALLOWED", type + " does not change quantity");
                }
            }
            case SPLIT -> {
                if (r.ratioFrom() == null || r.ratioTo() == null) throw invalid("RATIO_REQUIRED", "Split needs ratio from:to (e.g. 1:5)");
                if (qty != null) throw invalid("QUANTITY_NOT_ALLOWED", "Split quantity is derived from the ratio");
                if (r.ratioFrom().compareTo(r.ratioTo()) == 0) throw invalid("RATIO_NO_CHANGE", "A " + r.ratioFrom().stripTrailingZeros().toPlainString() + ":"
                        + r.ratioTo().stripTrailingZeros().toPlainString() + " split changes nothing; check the ratio");
                gross = BigDecimal.ZERO;
            }
            case BONUS -> {
                if (qty == null && (r.ratioFrom() == null || r.ratioTo() == null)) {
                    throw invalid("QUANTITY_OR_RATIO_REQUIRED", "Provide bonus shares received or the bonus ratio");
                }
                if (qty != null && (qty.signum() <= 0 || qty.stripTrailingZeros().scale() > 0)) {
                    throw invalid("INVALID_QUANTITY", "Bonus shares must be a positive whole number");
                }
                gross = BigDecimal.ZERO;
            }
            case ADJUSTMENT -> {
                if (qty == null || qty.signum() == 0) throw invalid("QUANTITY_REQUIRED", "Adjustment quantity must be non-zero (negative removes units)");
                if (r.notes() == null || r.notes().isBlank()) throw invalid("NOTES_REQUIRED", "Explain the adjustment in notes");
                if (gross == null) gross = BigDecimal.ZERO;
            }
            case LINKED_MOVE -> {
                // Only unlinked transfers reach here (transfer to/from outside the tracked family).
                if (qty == null || qty.signum() <= 0) throw invalid("QUANTITY_REQUIRED", "Quantity must be greater than zero");
                if (type == TransactionType.TRANSFER_IN) {
                    if (gross == null && price != null) gross = money(qty.multiply(price, FinancialMath.MC));
                    if (gross == null) throw invalid("COST_REQUIRED", "Transfer in from outside the family needs the original cost (price or amount)");
                } else {
                    gross = BigDecimal.ZERO;
                }
            }
        }

        String currency = r.currency() != null ? r.currency() : instrument != null ? instrument.getCurrency() : account.getBaseCurrency();
        BigDecimal fx = r.fxRate();
        if (currency.equals(baseCurrency)) {
            if (fx != null && fx.compareTo(BigDecimal.ONE) != 0) throw invalid("INVALID_FX", "Exchange rate must be 1 for " + baseCurrency);
            fx = BigDecimal.ONE;
        } else if (fx == null) {
            throw invalid("FX_RATE_REQUIRED", "Exchange rate " + currency + "/" + baseCurrency + " on the trade date is required");
        }

        LedgerTransaction t = new LedgerTransaction();
        t.setFamilyMemberId(r.familyMemberId());
        t.setAccountId(r.accountId());
        t.setInstrumentId(instrument == null ? null : instrument.getId());
        t.setAssetType(instrument == null ? null : instrument.getAssetType());
        t.setType(type);
        t.setLeg(type == TransactionType.TRANSFER_IN ? Leg.IN : type == TransactionType.TRANSFER_OUT ? Leg.OUT : null);
        t.setTradeDate(r.tradeDate());
        t.setSettlementDate(r.settlementDate());
        t.setQuantity(qty == null ? null : FinancialMath.qty(qty));
        t.setPrice(price == null ? null : FinancialMath.price(price));
        t.setGrossAmount(money(gross == null ? BigDecimal.ZERO : gross));
        t.setCharges(charges);
        t.setTaxes(taxes);
        t.setNetAmount(netAmount(effect, t.getGrossAmount(), charges, taxes));
        t.setCurrency(currency);
        t.setFxRate(fx);
        t.setRatioFrom(r.ratioFrom());
        t.setRatioTo(r.ratioTo());
        t.setExternalReference(blankToNull(r.externalReference()));
        t.setNotes(blankToNull(r.notes()));
        return t;
    }

    /** Net cash amount (always non-negative; direction is implied by the type). */
    static BigDecimal netAmount(TransactionEffect effect, BigDecimal gross, BigDecimal charges, BigDecimal taxes) {
        return switch (effect) {
            case ACQUIRE, EXPENSE -> money(gross.add(charges).add(taxes));
            case DISPOSE, DISPOSE_ALL, INCOME -> money(gross.subtract(charges).subtract(taxes));
            case INCOME_REINVEST -> money(gross.subtract(taxes));
            case CASH, ADJUSTMENT, LINKED_MOVE -> money(gross.add(charges).add(taxes));
            case SPLIT, BONUS -> money(BigDecimal.ZERO);
        };
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static BusinessRuleException invalid(String code, String msg) { return new BusinessRuleException(code, msg); }
}
