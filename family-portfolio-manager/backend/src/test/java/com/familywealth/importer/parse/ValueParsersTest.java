package com.familywealth.importer.parse;

import com.familywealth.importer.parse.ValueParsers.ValueException;
import com.familywealth.transaction.domain.AssetType;
import com.familywealth.transaction.domain.TransactionType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.*;

class ValueParsersTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "1,23,456.78|123456.78",
            "₹ 1,000|1000",
            "Rs. 50.5|50.5",
            "(250.00)|-250.00",
            "-12.5|-12.5",
            "+3|3",
            "0.00012345|0.00012345",
            "1.5E3|1.5E+3"})
    void parsesNumbers(String raw, String expected) {
        assertThat(ValueParsers.decimal(raw)).isEqualByComparingTo(new BigDecimal(expected));
    }

    @Test
    void blankNumbersAreNullNotZero() {
        assertThat(ValueParsers.decimal("")).isNull();
        assertThat(ValueParsers.decimal(" - ")).isNull();
        assertThat(ValueParsers.decimal("N/A")).isNull();
    }

    @Test
    void garbageNumbersAreErrors() {
        assertThatThrownBy(() -> ValueParsers.decimal("12abc")).isInstanceOf(ValueException.class).hasMessageContaining("not a number");
    }

    @ParameterizedTest
    @CsvSource({
            "2024-03-05,2024-03-05",
            "05-03-2024,2024-03-05",
            "05/03/2024,2024-03-05",
            "5/3/2024,2024-03-05",
            "05-Mar-2024,2024-03-05",
            "5 March 2024,2024-03-05",
            "2024-03-05T09:15:32,2024-03-05",
            "05/03/2024 14:30,2024-03-05",
            "45356,2024-03-05",
            "20240305,2024-03-05"})
    void parsesDatesDayFirst(String raw, LocalDate expected) {
        assertThat(ValueParsers.date(raw, null)).isEqualTo(expected);
    }

    @Test
    void monthFirstDatesAreRejectedNotGuessed() {
        assertThatThrownBy(() -> ValueParsers.date("03/15/2024", null))
                .isInstanceOf(ValueException.class).extracting(e -> ((ValueException) e).code()).isEqualTo("AMBIGUOUS_DATE");
        assertThat(ValueParsers.date("03/15/2024", "MM/dd/yyyy")).isEqualTo(LocalDate.of(2024, 3, 15));
    }

    @Test
    void invalidCalendarDatesAreErrors() {
        assertThatThrownBy(() -> ValueParsers.date("31/02/2024", null)).isInstanceOf(ValueException.class);
        assertThatThrownBy(() -> ValueParsers.date("2024-02-30", "yyyy-MM-dd")).isInstanceOf(ValueException.class);
    }

    @Test
    void typeAliasesAndMutualFundAdaptation() {
        assertThat(TypeParser.parse("B")).isEqualTo(TransactionType.BUY);
        assertThat(TypeParser.parse("Purchase")).isEqualTo(TransactionType.BUY);
        assertThat(TypeParser.parse("SIP Purchase")).isEqualTo(TransactionType.SIP_PURCHASE);
        assertThat(TypeParser.parse("partial_redemption")).isEqualTo(TransactionType.PARTIAL_REDEMPTION);
        assertThat(TypeParser.parse("something odd")).isNull();
        assertThat(TypeParser.adaptToAsset(TransactionType.BUY, AssetType.MUTUAL_FUND)).isEqualTo(TransactionType.LUMP_SUM_PURCHASE);
        assertThat(TypeParser.adaptToAsset(TransactionType.SELL, AssetType.MUTUAL_FUND)).isEqualTo(TransactionType.PARTIAL_REDEMPTION);
        assertThat(TypeParser.adaptToAsset(TransactionType.BUY, AssetType.STOCK)).isEqualTo(TransactionType.BUY);
        assertThat(TypeParser.isLinked(TransactionType.TRANSFER_IN)).isTrue();
    }
}
