package com.familywealth.importer.parse;

import com.familywealth.importer.parse.ReferenceResolver.InstrumentMatch;
import com.familywealth.importer.parse.ReferenceResolver.InstrumentRef;
import com.familywealth.importer.parse.ReferenceResolver.Ref;
import com.familywealth.importer.parse.ValueParsers.ValueException;
import com.familywealth.transaction.domain.AssetType;
import com.familywealth.transaction.domain.TransactionType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RowNormalizerTest {

    /** In-memory resolver: one member/account, INFY on NSE, one mutual fund scheme. */
    static final class StubResolver implements ReferenceResolver {
        TransactionType mapped;

        @Override public Ref member(String value) {
            if (value == null || value.equalsIgnoreCase("Asha")) return new Ref(1L, "Asha");
            throw new ValueException("UNKNOWN_MEMBER", "Family member '" + value + "' was not found");
        }

        @Override public Ref account(String value, Long memberId) {
            if (value == null || value.equalsIgnoreCase("Zerodha")) return new Ref(10L, "Zerodha");
            throw new ValueException("UNKNOWN_ACCOUNT", "Account '" + value + "' was not found");
        }

        @Override public InstrumentMatch instrument(InstrumentRef ref) {
            if ("INFY".equalsIgnoreCase(ref.symbol()) || "INE009A01021".equals(ref.isin())) {
                return new InstrumentMatch(100L, "INFY – Infosys", AssetType.STOCK, "INR");
            }
            if ("120503".equals(ref.schemeCode())) return new InstrumentMatch(200L, "Axis Bluechip", AssetType.MUTUAL_FUND, "INR");
            throw new ValueException("UNKNOWN_INSTRUMENT", "'" + ref.display() + "' is not in the instrument list");
        }

        @Override public TransactionType mappedType(String rawType) {
            return "XYZ".equals(rawType) ? mapped : null;
        }
    }

    private static Map<String, String> row(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static Map<ImportField, String> identity(List<ImportField> fields) {
        Map<ImportField, String> m = new java.util.EnumMap<>(ImportField.class);
        fields.forEach(f -> m.put(f, f.templateHeader()));
        return m;
    }

    private final StubResolver resolver = new StubResolver();
    private final RowNormalizer template = new RowNormalizer(ImportPreset.TEMPLATE, identity(ImportField.TRANSACTION_TEMPLATE),
            ImportOptions.defaults(), resolver);
    private static final List<String> ZERODHA_HEADERS = List.of("symbol", "isin", "trade_date", "exchange", "segment", "series",
            "trade_type", "auction", "quantity", "price", "trade_id", "order_id", "order_execution_time");
    private final RowNormalizer zerodha = new RowNormalizer(ImportPreset.ZERODHA_TRADEBOOK,
            TableExtractor.suggestMapping(ZERODHA_HEADERS, ImportPreset.ZERODHA_TRADEBOOK.fields()), new ImportOptions(null, "NSE", null), resolver);

    @Test
    void templateRowNormalizes() {
        NormalizedRow n = template.transaction(row("member", "Asha", "account", "Zerodha", "type", "BUY", "trade_date", "02/01/2024",
                "symbol", "INFY", "quantity", "10", "price", "1,500.50", "charges", "20", "external_reference", "C-1"));
        assertThat(n.errors()).isEmpty();
        assertThat(n.warnings()).isEmpty();
        assertThat(n.familyMemberId()).isEqualTo(1L);
        assertThat(n.accountId()).isEqualTo(10L);
        assertThat(n.instrumentId()).isEqualTo(100L);
        assertThat(n.type()).isEqualTo(TransactionType.BUY);
        assertThat(n.tradeDate()).isEqualTo(LocalDate.of(2024, 1, 2));
        assertThat(n.price()).isEqualByComparingTo("1500.50");
        assertThat(n.charges()).isEqualByComparingTo("20");
        assertThat(n.grossAmount()).isNull();     // derived later by the shared TransactionValidator
        assertThat(n.toRequest().externalReference()).isEqualTo("C-1");
    }

    @Test
    void zerodhaTradebookRow() {
        NormalizedRow n = zerodha.transaction(row("symbol", "INFY", "isin", "INE009A01021", "trade_date", "2024-01-02",
                "exchange", "NSE", "segment", "EQ", "trade_type", "sell", "quantity", "5", "price", "1600", "trade_id", "987654"));
        assertThat(n.errors()).isEmpty();
        assertThat(n.type()).isEqualTo(TransactionType.SELL);
        assertThat(n.quantity()).isEqualByComparingTo("5");
        assertThat(n.externalReference()).isEqualTo("987654");
    }

    @Test
    void derivativesSegmentIsRejected() {
        NormalizedRow n = zerodha.transaction(row("symbol", "INFY", "trade_date", "2024-01-02", "segment", "FO",
                "trade_type", "buy", "quantity", "300", "price", "10"));
        assertThat(n.errors()).extracting(NormalizedRow.RowIssue::code).contains("UNSUPPORTED_SEGMENT");
    }

    @Test
    void collectsEveryProblemInOnePass() {
        NormalizedRow n = template.transaction(row("member", "Unknown Person", "type", "swap", "trade_date", "13/13/2024",
                "symbol", "NOPE", "quantity", "abc", "price", "-5"));
        assertThat(n.valid()).isFalse();
        assertThat(n.errors()).extracting(NormalizedRow.RowIssue::code)
                .contains("UNKNOWN_MEMBER", "UNKNOWN_TYPE", "INVALID_DATE", "INVALID_NUMBER", "INVALID_PRICE");
    }

    @Test
    void mutualFundBuyBecomesLumpSumWithWarning() {
        NormalizedRow n = template.transaction(row("type", "Purchase", "trade_date", "2024-04-01", "scheme_code", "120503",
                "quantity", "100.123", "gross_amount", "5000"));
        assertThat(n.errors()).isEmpty();
        assertThat(n.type()).isEqualTo(TransactionType.LUMP_SUM_PURCHASE);
        assertThat(n.warnings()).extracting(NormalizedRow.RowIssue::code).contains("TYPE_ADAPTED");
    }

    @Test
    void negativeQuantityOnSellIsNormalisedButOnBuyIsAnError() {
        NormalizedRow sell = template.transaction(row("type", "SELL", "trade_date", "2024-01-05", "symbol", "INFY", "quantity", "-5", "price", "10"));
        assertThat(sell.errors()).isEmpty();
        assertThat(sell.quantity()).isEqualByComparingTo("5");
        assertThat(sell.warnings()).extracting(NormalizedRow.RowIssue::code).contains("NEGATIVE_QUANTITY_NORMALISED");

        NormalizedRow buy = template.transaction(row("type", "BUY", "trade_date", "2024-01-05", "symbol", "INFY", "quantity", "-5", "price", "10"));
        assertThat(buy.errors()).extracting(NormalizedRow.RowIssue::code).contains("NEGATIVE_QUANTITY");
    }

    @Test
    void linkedTypesMustUseTheirOwnScreen() {
        NormalizedRow n = template.transaction(row("type", "TRANSFER_IN", "trade_date", "2024-01-05", "symbol", "INFY", "quantity", "5"));
        assertThat(n.errors()).extracting(NormalizedRow.RowIssue::code).contains("LINKED_TYPE_NOT_IMPORTABLE");
    }

    @Test
    void userTypeMappingIsApplied() {
        resolver.mapped = TransactionType.DIVIDEND;
        NormalizedRow n = template.transaction(row("type", "XYZ", "trade_date", "2024-01-05", "symbol", "INFY", "gross_amount", "120"));
        assertThat(n.errors()).isEmpty();
        assertThat(n.type()).isEqualTo(TransactionType.DIVIDEND);
    }

    @Test
    void amountMismatchAndRoundingAreWarningsNotSilentChanges() {
        NormalizedRow n = template.transaction(row("type", "BUY", "trade_date", "2024-01-05", "symbol", "INFY",
                "quantity", "10", "price", "100.123456789", "gross_amount", "2000"));
        assertThat(n.errors()).isEmpty();
        assertThat(n.price()).isEqualByComparingTo(new BigDecimal("100.12345679"));
        assertThat(n.warnings()).extracting(NormalizedRow.RowIssue::code).contains("ROUNDED", "AMOUNT_MISMATCH");
    }

    @Test
    void missingTradeDateIsRequired() {
        NormalizedRow n = template.transaction(row("type", "BUY", "trade_date", "", "symbol", "INFY", "quantity", "1", "price", "1"));
        assertThat(n.errors()).extracting(NormalizedRow.RowIssue::code).contains("DATE_REQUIRED");
    }

    @Test
    void cashTransactionsIgnoreInstrumentAndNeedNoQuantity() {
        NormalizedRow n = template.transaction(row("type", "Deposit", "trade_date", "2024-01-05", "gross_amount", "-50000"));
        assertThat(n.errors()).isEmpty();
        assertThat(n.type()).isEqualTo(TransactionType.DEPOSIT);
        assertThat(n.grossAmount()).isEqualByComparingTo("50000");
    }

    @Test
    void holdingsRow() {
        RowNormalizer holdings = new RowNormalizer(ImportPreset.HOLDINGS_STATEMENT, identity(ImportField.HOLDINGS_TEMPLATE),
                ImportOptions.defaults(), resolver);
        NormalizedRow ok = holdings.holding(row("symbol", "INFY", "quantity", "15", "average_cost", "1450.25", "market_value", "24,000"));
        assertThat(ok.errors()).isEmpty();
        assertThat(ok.quantity()).isEqualByComparingTo("15");
        assertThat(ok.marketValue()).isEqualByComparingTo("24000");
        NormalizedRow bad = holdings.holding(row("symbol", "ZZZ", "quantity", ""));
        assertThat(bad.errors()).extracting(NormalizedRow.RowIssue::code).contains("UNKNOWN_INSTRUMENT", "QUANTITY_REQUIRED");
    }
}
