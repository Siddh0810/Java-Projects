package com.familywealth.reports;

import com.familywealth.transaction.domain.AssetType;

import java.time.LocalDate;
import java.util.Set;

/**
 * Short-term vs long-term classification of a sale under Indian income-tax holding-period rules.
 * It classifies; it does not compute tax. Cases the rules cannot settle from the data are flagged
 * rather than guessed.
 * <ul>
 *   <li>Listed equity shares and equity-oriented funds: long term after 12 months.</li>
 *   <li>Other listed securities (e.g. gold/debt ETFs, listed bonds): 12 months for sales from
 *       23 Jul 2024; before that, 12 months for listed bonds and 36 months for fund units.</li>
 *   <li>Debt-oriented mutual fund units bought on or after 1 Apr 2023: always short term (s.50AA).</li>
 *   <li>Other debt/non-equity funds and other assets: 24 months for sales from 23 Jul 2024, 36 before.</li>
 * </ul>
 */
public final class CapitalGainsRules {
    private CapitalGainsRules() {}

    public enum Term { SHORT_TERM, LONG_TERM, INTRADAY, UNCLASSIFIED }

    public enum Category { LISTED_EQUITY, EQUITY_FUND, DEBT_FUND, OTHER_LISTED, OTHER }

    public record Classification(Category category, Term term, String rule, String flag) {}

    static final LocalDate BUDGET_2024 = LocalDate.of(2024, 7, 23);
    static final LocalDate DEBT_FUND_CUTOFF = LocalDate.of(2023, 4, 1);
    static final LocalDate GRANDFATHER_CUTOFF = LocalDate.of(2018, 2, 1);
    private static final Set<String> EQUITY_FUND_CATEGORIES = Set.of("LARGE_CAP", "MID_CAP", "SMALL_CAP", "FLEXI_CAP", "MULTI_CAP",
            "LARGE_AND_MID_CAP", "ELSS", "INDEX", "SECTORAL");
    private static final Set<String> DEBT_FUND_CATEGORIES = Set.of("DEBT", "LIQUID");

    /** @param fundCategory the scheme's category for mutual funds (null if not set) */
    public static Classification classify(AssetType type, String fundCategory, LocalDate acquired, LocalDate sold) {
        if (type == AssetType.MUTUAL_FUND && "HYBRID".equals(fundCategory)) {
            return new Classification(Category.OTHER, Term.UNCLASSIFIED, "Hybrid fund",
                    "Hybrid funds count as equity-oriented only if they hold at least 65% in Indian equity; check the scheme's fact sheet");
        }
        Category cat = category(type, fundCategory);
        if (cat == null) {
            return new Classification(Category.OTHER, Term.UNCLASSIFIED, "Fund category not set",
                    "Set the scheme's category (equity or debt) on the instrument to classify this sale");
        }
        if ((cat == Category.LISTED_EQUITY || cat == Category.OTHER_LISTED) && acquired.equals(sold)) {
            return new Classification(cat, Term.INTRADAY, "Bought and sold the same day", "Intraday trades are usually business (speculative) income, not capital gains");
        }
        if (cat == Category.DEBT_FUND && !acquired.isBefore(DEBT_FUND_CUTOFF)) {
            return new Classification(cat, Term.SHORT_TERM, "Debt fund bought on/after 1 Apr 2023: always short term", null);
        }
        int months = switch (cat) {
            case LISTED_EQUITY, EQUITY_FUND -> 12;
            case OTHER_LISTED -> sold.isBefore(BUDGET_2024) ? (type == AssetType.BOND ? 12 : 36) : 12;
            case DEBT_FUND, OTHER -> sold.isBefore(BUDGET_2024) ? 36 : 24;
        };
        boolean longTerm = sold.isAfter(acquired.plusMonths(months));
        String rule = "Long term after " + months + " months (" + label(cat) + (cat == Category.OTHER_LISTED || cat == Category.DEBT_FUND || cat == Category.OTHER
                ? ", sold " + (sold.isBefore(BUDGET_2024) ? "before" : "on/after") + " 23 Jul 2024" : "") + ")";
        String flag = longTerm && (cat == Category.LISTED_EQUITY || cat == Category.EQUITY_FUND) && acquired.isBefore(GRANDFATHER_CUTOFF)
                ? "Bought before 1 Feb 2018: the cost may be stepped up to the 31 Jan 2018 market value (grandfathering), which this report does not apply"
                : null;
        return new Classification(cat, longTerm ? Term.LONG_TERM : Term.SHORT_TERM, rule, flag);
    }

    static Category category(AssetType type, String fundCategory) {
        return switch (type) {
            case STOCK -> Category.LISTED_EQUITY;
            case MUTUAL_FUND -> fundCategory == null ? null
                    : EQUITY_FUND_CATEGORIES.contains(fundCategory) ? Category.EQUITY_FUND
                    : DEBT_FUND_CATEGORIES.contains(fundCategory) ? Category.DEBT_FUND : Category.OTHER;
            case ETF, BOND, SOVEREIGN_GOLD_BOND -> Category.OTHER_LISTED;
            default -> Category.OTHER;
        };
    }

    public static String label(Category c) {
        return switch (c) {
            case LISTED_EQUITY -> "listed shares";
            case EQUITY_FUND -> "equity fund";
            case DEBT_FUND -> "debt fund";
            case OTHER_LISTED -> "other listed security";
            case OTHER -> "other asset";
        };
    }

    /** Indian financial year of a date, e.g. 2026-05-10 → "FY 2026-27". */
    public static String financialYear(LocalDate d) {
        int start = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        return "FY " + start + "-" + String.format("%02d", (start + 1) % 100);
    }

    public static LocalDate fyStart(String fy) {
        return LocalDate.of(Integer.parseInt(fy.substring(3, 7)), 4, 1);
    }
}
