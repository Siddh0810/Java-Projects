package com.familywealth.importer.parse;

import com.familywealth.importer.parse.NormalizedRow.RowIssue;
import com.familywealth.importer.parse.ReferenceResolver.InstrumentMatch;
import com.familywealth.importer.parse.ReferenceResolver.InstrumentRef;
import com.familywealth.importer.parse.ReferenceResolver.Ref;
import com.familywealth.importer.parse.ValueParsers.ValueException;
import com.familywealth.transaction.domain.AssetType;
import com.familywealth.transaction.domain.TransactionEffect;
import com.familywealth.transaction.domain.TransactionType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * Turns one data row into a {@link NormalizedRow}. Pure: all lookups go through the
 * {@link ReferenceResolver}, so the rules here are unit-tested without a database.
 * Every problem is collected (not just the first) so the user can fix a file in one pass.
 */
public final class RowNormalizer {
    private static final BigDecimal TOLERANCE_PCT = new BigDecimal("0.005");
    private static final Set<String> EQUITY_SEGMENTS = Set.of("eq", "equity", "cash", "bse", "nse", "be", "bz", "sm", "st", "etf");

    private final ImportPreset preset;
    private final Map<ImportField, String> mapping;
    private final ImportOptions options;
    private final ReferenceResolver resolver;

    public RowNormalizer(ImportPreset preset, Map<ImportField, String> mapping, ImportOptions options, ReferenceResolver resolver) {
        this.preset = preset;
        this.mapping = mapping;
        this.options = options == null ? ImportOptions.defaults() : options;
        this.resolver = resolver;
    }

    private final class Ctx {
        final Map<String, String> values;
        final List<RowIssue> errors = new ArrayList<>();
        final List<RowIssue> warnings = new ArrayList<>();

        Ctx(Map<String, String> values) { this.values = values; }

        String raw(ImportField f) {
            String header = mapping.get(f);
            return header == null ? null : values.get(header);
        }

        String text(ImportField f) { return ValueParsers.text(raw(f)); }

        BigDecimal number(ImportField f) {
            try {
                return ValueParsers.decimal(raw(f));
            } catch (ValueException e) {
                error(f, e.code(), e.getMessage());
                return null;
            }
        }

        LocalDate date(ImportField f) {
            try {
                return ValueParsers.date(raw(f), options.dateFormat());
            } catch (ValueException e) {
                error(f, e.code(), e.getMessage());
                return null;
            }
        }

        boolean hasError(ImportField f) { return errors.stream().anyMatch(e -> f.templateHeader().equals(e.field())); }

        void error(ImportField f, String code, String message) { errors.add(new RowIssue(f == null ? null : f.templateHeader(), code, message)); }
        void warn(ImportField f, String code, String message) { warnings.add(new RowIssue(f == null ? null : f.templateHeader(), code, message)); }
    }

    public NormalizedRow transaction(Map<String, String> values) {
        Ctx c = new Ctx(values);

        String segment = c.text(ImportField.SEGMENT);
        if (segment != null && !EQUITY_SEGMENTS.contains(segment.toLowerCase(Locale.ROOT))) {
            c.error(ImportField.SEGMENT, "UNSUPPORTED_SEGMENT", "Segment '" + segment + "' (derivatives, currency or commodity) is not supported; only cash-market equity trades are imported");
        }

        Ref member = resolveMember(c);
        Ref account = member == null ? null : resolveAccount(c, member.id());

        // ---- type ----
        String rawType = c.text(ImportField.TYPE);
        TransactionType type = rawType == null ? null : Optional.ofNullable(resolver.mappedType(rawType)).orElse(TypeParser.parse(rawType));
        BigDecimal qty = c.number(ImportField.QUANTITY);
        if (rawType == null && qty != null && qty.signum() != 0 && preset != ImportPreset.TEMPLATE) {
            type = qty.signum() > 0 ? TransactionType.BUY : TransactionType.SELL;
            c.warn(ImportField.TYPE, "TYPE_INFERRED", "No transaction type; treated as " + type + " from the sign of the quantity");
        }
        if (rawType != null && type == null) {
            c.error(ImportField.TYPE, "UNKNOWN_TYPE", "Transaction type '" + rawType + "' is not recognised. Map it to a ledger type and re-validate.");
        } else if (type == null) {
            c.error(ImportField.TYPE, "TYPE_REQUIRED", "Transaction type is required");
        }

        // ---- instrument ----
        InstrumentRef ref = instrumentRef(c);
        InstrumentMatch instrument = null;
        if (type != null && type.forbidsInstrument()) {
            if (!ref.isEmpty()) c.warn(ImportField.SYMBOL, "INSTRUMENT_IGNORED", type + " is an account-level cash entry; the instrument column is ignored");
        } else if (!ref.isEmpty()) {
            try {
                instrument = resolver.instrument(ref);
            } catch (ValueException e) {
                c.error(ImportField.SYMBOL, e.code(), e.getMessage());
            }
        } else if (type != null && type.requiresInstrument()) {
            c.error(ImportField.SYMBOL, "INSTRUMENT_REQUIRED", type + " needs a symbol, ISIN, scheme code or instrument name");
        }
        AssetType assetType = instrument == null ? null : instrument.assetType();
        TransactionType adapted = TypeParser.adaptToAsset(type, assetType);
        if (adapted != type) {
            c.warn(ImportField.TYPE, "TYPE_ADAPTED", type + " on a mutual fund scheme recorded as " + adapted);
        }
        type = adapted;
        if (type != null && TypeParser.isLinked(type)) {
            c.error(ImportField.TYPE, "LINKED_TYPE_NOT_IMPORTABLE", type + " moves holdings between positions and must be recorded on the Transfers / Corporate actions screen so both sides are linked");
        }

        // ---- dates ----
        LocalDate tradeDate = c.date(ImportField.TRADE_DATE);
        if (tradeDate == null && !c.hasError(ImportField.TRADE_DATE)) c.error(ImportField.TRADE_DATE, "DATE_REQUIRED", "Trade date is required");
        LocalDate settlementDate = c.date(ImportField.SETTLEMENT_DATE);

        // ---- amounts ----
        BigDecimal price = c.number(ImportField.PRICE);
        BigDecimal gross = c.number(ImportField.GROSS_AMOUNT);
        BigDecimal charges = c.number(ImportField.CHARGES);
        BigDecimal taxes = c.number(ImportField.TAXES);
        BigDecimal fx = c.number(ImportField.FX_RATE);
        BigDecimal ratioFrom = c.number(ImportField.RATIO_FROM);
        BigDecimal ratioTo = c.number(ImportField.RATIO_TO);

        boolean disposal = type != null && (type.effect() == TransactionEffect.DISPOSE || type.effect() == TransactionEffect.DISPOSE_ALL);
        if (qty != null && qty.signum() < 0) {
            if (disposal) {
                qty = qty.negate();
                c.warn(ImportField.QUANTITY, "NEGATIVE_QUANTITY_NORMALISED", "Negative quantity on a " + type + " read as " + qty.toPlainString());
            } else {
                c.error(ImportField.QUANTITY, "NEGATIVE_QUANTITY", "Quantity cannot be negative for " + (type == null ? "this transaction" : type));
            }
        }
        if (gross != null && gross.signum() < 0) {
            if (disposal || (type != null && (type.effect() == TransactionEffect.CASH || type.effect() == TransactionEffect.EXPENSE))) {
                gross = gross.negate();
                c.warn(ImportField.GROSS_AMOUNT, "NEGATIVE_AMOUNT_NORMALISED", "Negative amount read as " + gross.toPlainString() + " (the transaction type gives the direction)");
            } else {
                c.error(ImportField.GROSS_AMOUNT, "NEGATIVE_AMOUNT", "Amount cannot be negative");
            }
        }
        if (price != null && price.signum() <= 0) c.error(ImportField.PRICE, "INVALID_PRICE", "Price/NAV must be greater than zero");
        if (charges != null && charges.signum() < 0) c.error(ImportField.CHARGES, "NEGATIVE_CHARGES", "Charges cannot be negative");
        if (taxes != null && taxes.signum() < 0) c.error(ImportField.TAXES, "NEGATIVE_TAXES", "Taxes cannot be negative");

        qty = scale(c, ImportField.QUANTITY, qty, 8);
        price = scale(c, ImportField.PRICE, price, 8);
        gross = scale(c, ImportField.GROSS_AMOUNT, gross, 4);
        charges = scale(c, ImportField.CHARGES, charges, 4);
        taxes = scale(c, ImportField.TAXES, taxes, 4);

        if (qty != null && price != null && gross != null && qty.signum() > 0) {
            BigDecimal expected = qty.multiply(price);
            BigDecimal diff = expected.subtract(gross).abs();
            if (diff.compareTo(BigDecimal.ONE) > 0 && diff.compareTo(gross.multiply(TOLERANCE_PCT)) > 0) {
                c.warn(ImportField.GROSS_AMOUNT, "AMOUNT_MISMATCH", "Quantity × price = " + expected.setScale(2, RoundingMode.HALF_EVEN).toPlainString()
                        + " but the amount is " + gross.toPlainString() + "; the amount column is used");
            }
        }

        String currency = c.text(ImportField.CURRENCY);
        if (currency != null) {
            currency = currency.toUpperCase(Locale.ROOT);
            if (!currency.matches("[A-Z]{3}")) {
                c.error(ImportField.CURRENCY, "INVALID_CURRENCY", "'" + currency + "' is not a 3-letter currency code");
                currency = null;
            }
        }

        String extRef = c.text(ImportField.EXTERNAL_REFERENCE);
        if (extRef != null && extRef.length() > 100) {
            c.error(ImportField.EXTERNAL_REFERENCE, "REFERENCE_TOO_LONG", "Reference is longer than 100 characters");
            extRef = null;
        }
        if (extRef == null && preset == ImportPreset.ZERODHA_TRADEBOOK) {
            c.warn(ImportField.EXTERNAL_REFERENCE, "NO_TRADE_ID", "No trade ID: re-importing this row later cannot be recognised as an exact duplicate");
        }
        String notes = c.text(ImportField.NOTES);
        if (notes != null && notes.length() > 2000) {
            notes = notes.substring(0, 2000);
            c.warn(ImportField.NOTES, "NOTES_TRUNCATED", "Notes were longer than 2000 characters and were shortened");
        }

        return new NormalizedRow(member == null ? null : member.id(), account == null ? null : account.id(),
                instrument == null ? null : instrument.id(), assetType, type, tradeDate, settlementDate,
                qty, price, gross, charges, taxes, currency, fx, ratioFrom, ratioTo, extRef, notes, null, null,
                member == null ? null : member.label(), account == null ? null : account.label(),
                instrument != null ? instrument.label() : ref.isEmpty() ? null : ref.display(),
                ref.isEmpty() ? null : ref.mappingKey(), List.copyOf(c.errors), List.copyOf(c.warnings));
    }

    /** A holdings-statement row: member/account, instrument, quantity and optional cost/value. */
    public NormalizedRow holding(Map<String, String> values) {
        Ctx c = new Ctx(values);
        Ref member = resolveMember(c);
        Ref account = member == null ? null : resolveAccount(c, member.id());
        InstrumentRef ref = instrumentRef(c);
        InstrumentMatch instrument = null;
        if (ref.isEmpty()) {
            c.error(ImportField.SYMBOL, "INSTRUMENT_REQUIRED", "Each holding needs a symbol, ISIN, scheme code or name");
        } else {
            try {
                instrument = resolver.instrument(ref);
            } catch (ValueException e) {
                c.error(ImportField.SYMBOL, e.code(), e.getMessage());
            }
        }
        BigDecimal qty = c.number(ImportField.QUANTITY);
        if (qty == null && !c.hasError(ImportField.QUANTITY)) {
            c.error(ImportField.QUANTITY, "QUANTITY_REQUIRED", "Quantity is required");
        } else if (qty != null && qty.signum() < 0) {
            c.error(ImportField.QUANTITY, "NEGATIVE_QUANTITY", "Quantity cannot be negative");
        }
        BigDecimal avg = c.number(ImportField.AVERAGE_COST);
        BigDecimal value = c.number(ImportField.MARKET_VALUE);
        return new NormalizedRow(member == null ? null : member.id(), account == null ? null : account.id(),
                instrument == null ? null : instrument.id(), instrument == null ? null : instrument.assetType(), null, null, null,
                qty == null ? null : qty.setScale(8, RoundingMode.HALF_EVEN), null, null, null, null, null, null, null, null, null, null,
                avg, value, member == null ? null : member.label(), account == null ? null : account.label(),
                instrument != null ? instrument.label() : ref.isEmpty() ? null : ref.display(),
                ref.isEmpty() ? null : ref.mappingKey(), List.copyOf(c.errors), List.copyOf(c.warnings));
    }

    // ------------------------------------------------------------------------------------------

    private Ref resolveMember(Ctx c) {
        try {
            return resolver.member(c.text(ImportField.MEMBER));
        } catch (ValueException e) {
            c.error(ImportField.MEMBER, e.code(), e.getMessage());
            return null;
        }
    }

    private Ref resolveAccount(Ctx c, Long memberId) {
        try {
            return resolver.account(c.text(ImportField.ACCOUNT), memberId);
        } catch (ValueException e) {
            c.error(ImportField.ACCOUNT, e.code(), e.getMessage());
            return null;
        }
    }

    private InstrumentRef instrumentRef(Ctx c) {
        String symbol = c.text(ImportField.SYMBOL);
        String isin = c.text(ImportField.ISIN);
        String scheme = c.text(ImportField.SCHEME_CODE);
        String name = c.text(ImportField.INSTRUMENT_NAME);
        String exchange = c.text(ImportField.EXCHANGE);
        if (exchange == null && symbol != null) exchange = options.defaultExchange();
        if (isin != null) isin = isin.toUpperCase(Locale.ROOT);
        if (scheme != null && scheme.matches("\\d+\\.0+")) scheme = scheme.substring(0, scheme.indexOf('.'));
        return new InstrumentRef(symbol, exchange == null ? null : exchange.toUpperCase(Locale.ROOT), isin, scheme, name);
    }

    private static BigDecimal scale(Ctx c, ImportField f, BigDecimal v, int scale) {
        if (v == null || v.scale() <= scale) return v;
        BigDecimal r = v.setScale(scale, RoundingMode.HALF_EVEN);
        if (r.compareTo(v) != 0) {
            c.warn(f, "ROUNDED", f.templateHeader() + " " + v.toPlainString() + " rounded to " + r.stripTrailingZeros().toPlainString());
        }
        return r;
    }
}
