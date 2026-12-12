package com.familywealth.importer.parse;

import com.familywealth.transaction.domain.AssetType;
import com.familywealth.transaction.domain.TransactionType;

/**
 * Resolves names and codes found in a file to app records. Implementations throw
 * {@link ValueParsers.ValueException} with a user-facing message when a value cannot be matched
 * unambiguously; they never pick a "closest" match silently.
 */
public interface ReferenceResolver {

    record Ref(Long id, String label) {}

    record InstrumentRef(String symbol, String exchange, String isin, String schemeCode, String name) {
        public boolean isEmpty() {
            return symbol == null && isin == null && schemeCode == null && name == null;
        }

        /** Stable text used to remember a user's manual mapping for this instrument. */
        public String mappingKey() {
            if (isin != null) return "ISIN:" + isin.toUpperCase(java.util.Locale.ROOT);
            if (schemeCode != null) return "SCHEME:" + schemeCode;
            if (symbol != null) return "SYMBOL:" + symbol.toUpperCase(java.util.Locale.ROOT) + (exchange == null ? "" : "@" + exchange.toUpperCase(java.util.Locale.ROOT));
            return "NAME:" + name.toUpperCase(java.util.Locale.ROOT);
        }

        public String display() {
            if (name != null && symbol != null) return symbol + " – " + name;
            if (symbol != null) return symbol + (exchange == null ? "" : " (" + exchange + ")");
            if (name != null) return name;
            return isin != null ? isin : schemeCode;
        }
    }

    record InstrumentMatch(Long id, String label, AssetType assetType, String currency) {}

    /** {@code value} is the cell content, or null when the file has no member column. */
    Ref member(String value);

    Ref account(String value, Long memberId);

    InstrumentMatch instrument(InstrumentRef ref);

    /** A user-defined mapping for an unrecognised transaction description, or null. */
    TransactionType mappedType(String rawType);
}
