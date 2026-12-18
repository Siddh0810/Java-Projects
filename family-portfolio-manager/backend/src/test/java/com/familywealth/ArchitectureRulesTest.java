package com.familywealth;

import com.familywealth.holdings.dto.PortfolioDtos.HoldingView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The mandatory architecture rules (spec sections 30 and 35), checked against the source so a later change
 * cannot quietly break them. Each failure message names the file that broke the rule.
 */
class ArchitectureRulesTest {
    private static final Path MAIN = Paths.get("src/main/java/com/familywealth");
    private static final Map<String, String> SOURCES = new TreeMap<>();

    @BeforeAll
    static void load() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                SOURCES.put(MAIN.relativize(p).toString().replace('\\', '/'), Files.readString(p));
            }
        }
        assertThat(SOURCES).hasSizeGreaterThan(100);
    }

    /** TEST 12: manual entry, imports and every other source go through one processing engine. */
    @Test
    void onlyTheProcessingServiceWritesTheLedger() {
        List<String> offenders = new ArrayList<>();
        Pattern field = Pattern.compile("LedgerTransactionRepository\\s+(\\w+)");
        SOURCES.forEach((file, src) -> {
            if (file.equals("transaction/service/TransactionProcessingService.java")) return;
            Matcher m = field.matcher(src);
            while (m.find()) {
                if (Pattern.compile("\\b" + m.group(1) + "\\.(save|saveAndFlush|saveAll|saveAllAndFlush|delete|deleteAll|deleteById|deleteAllInBatch)\\(").matcher(src).find()) {
                    offenders.add(file);
                }
            }
            if (src.contains("new LedgerTransaction(") && !file.startsWith("transaction/service/")) offenders.add(file + " (creates LedgerTransaction)");
            if (src.contains("createNativeQuery") && src.toLowerCase(Locale.ROOT).matches("(?s).*(insert into|update|delete from)\\s+(ledger_)?transactions.*")) {
                offenders.add(file + " (native SQL on the ledger)");
            }
        });
        assertThat(offenders).as("files writing the ledger outside TransactionProcessingService").isEmpty();
        assertThat(SOURCES.get("importer/service/ImportCommitService.java")).contains("processing.post(");
    }

    /** TEST 6: valuation and analytics only see normalised prices, never a particular provider. */
    @Test
    void calculationsDoNotDependOnMarketDataProviders() {
        List<String> calc = List.of("holdings/", "analytics/", "snapshot/", "reports/", "networth/", "sip/", "watchlist/", "notification/", "transaction/", "topup/", "insights/");
        List<String> offenders = SOURCES.entrySet().stream()
                .filter(e -> calc.stream().anyMatch(e.getKey()::startsWith))
                .filter(e -> e.getValue().contains("com.familywealth.marketdata.provider")
                        || Pattern.compile("\\b(Eodhd|Amfi|MfApi|NseBhavcopy)\\w*Provider\\b").matcher(e.getValue()).find())
                .map(Map.Entry::getKey).toList();
        assertThat(offenders).as("calculation code that names a market data provider").isEmpty();
    }

    /** Money is BigDecimal throughout; floating point is allowed only where no money is involved. */
    @Test
    void noFloatingPointForMoney() {
        Set<String> allowed = Set.of(
                "analytics/engine/XirrCalculator.java",   // root-finding for a rate; inputs and outputs are BigDecimal
                "analytics/engine/CagrCalculator.java",   // fractional power of a ratio, result is a rate
                "importer/parse/CsvGridReader.java",      // delimiter-detection score
                "importer/parse/ValueParsers.java",       // Excel date serial number
                "insights/goals/GoalMath.java",           // annual → monthly rate (12th root); money stays BigDecimal
                "insights/risk/RiskMath.java");           // volatility, drawdown, beta: statistics on returns, no money
        Pattern fp = Pattern.compile("\\b(double|float|Double|Float)\\b");
        List<String> offenders = new ArrayList<>();
        SOURCES.forEach((file, src) -> {
            if (allowed.contains(file)) return;
            String code = src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "").replaceAll("\"(\\\\.|[^\"\\\\])*\"", "\"\"");
            if (fp.matcher(code).find()) offenders.add(file);
        });
        assertThat(offenders).as("files using float/double").isEmpty();
    }

    /** TEST 14: every holding valuation carries its source and freshness. */
    @Test
    void valuationsCarrySourceAndFreshness() {
        Set<String> components = new HashSet<>();
        for (var c : HoldingView.class.getRecordComponents()) components.add(c.getName());
        assertThat(components).contains("price", "priceDate", "priceQuality", "priceProvider", "priceFetchedAt");
    }

    /** No trading: nothing in the code base places, modifies or cancels orders. */
    @Test
    void noTradingOrRedemptionCode() {
        Pattern trading = Pattern.compile("(?i)\\b(placeOrder|place_order|submitOrder|cancelOrder|modifyOrder|kite\\.|/orders\\b)");
        List<String> offenders = SOURCES.entrySet().stream().filter(e -> trading.matcher(e.getValue()).find()).map(Map.Entry::getKey).toList();
        assertThat(offenders).isEmpty();
    }

    /** The committed templates must never carry real secrets: values belong in .env, which git ignores. */
    @Test
    void envTemplatesHoldNoSecrets() throws IOException {
        Set<String> secretKeys = Set.of("JWT_SECRET", "SMTP_PASSWORD", "DOCUMENT_ENCRYPTION_KEY", "EODHD_API_KEY", "BACKUP_PASSPHRASE", "SMTP_USERNAME");
        Set<String> placeholders = Set.of("", "change-me");
        List<String> offenders = new ArrayList<>();
        for (Path p : List.of(Paths.get("../.env.example"), Paths.get("../frontend/.env.example"))) {
            if (!Files.exists(p)) continue;
            for (String line : Files.readAllLines(p)) {
                String l = line.strip();
                if (l.startsWith("#") || !l.contains("=")) continue;
                String key = l.substring(0, l.indexOf('=')).strip(), value = l.substring(l.indexOf('=') + 1).strip();
                if ((secretKeys.contains(key) || key.endsWith("PASSWORD") || key.endsWith("_KEY") || key.endsWith("SECRET")) && !placeholders.contains(value)) {
                    offenders.add(p.getFileName() + ": " + key + " has a value");          // the value itself is never printed
                }
            }
        }
        assertThat(offenders).as("secrets in committed .env templates (put them in .env instead)").isEmpty();
    }

    /**
     * Several families share one installation. Queries over every member, account or user ignore households, so
     * only these reviewed files may use them; each one filters what it loads to the caller's household or runs as
     * system code. Anything new must use a household-scoped query or AccessControlService.
     */
    @Test
    void unscopedQueriesStayInReviewedFiles() {
        Map<String, Set<String>> allowed = Map.of(
                "findByDeletedAtIsNullOrderByIdAsc", Set.of(),
                "findByDeletedAtIsNullOrderByNameAsc", Set.of(
                        "account/AccountService.java",            // filtered to visible owners
                        "importer/service/DbReferenceResolver.java"), // filtered to household members
                "users.findAll()", Set.of(
                        "notification/NotificationChecks.java",   // system job, each user gets only their own visibility
                        "insights/InsightAlerts.java",             // system job, runs as each user (RunAsUser)
                        "insights/summary/MonthlySummaryService.java", // system job, runs as each user (RunAsUser)
                        "household/HouseholdDataService.java"));  // counts platform administrators, reads no data
        List<String> offenders = new ArrayList<>();
        SOURCES.forEach((file, src) -> {
            if (file.contains("/repository/") || file.endsWith("Repository.java")) return;
            allowed.forEach((call, files) -> { if (src.contains(call) && !files.contains(file)) offenders.add(file + " uses " + call); });
        });
        assertThat(offenders).as("unscoped queries outside the reviewed files (use a household-scoped query)").isEmpty();
        assertThat(SOURCES.get("family/service/AccessControlService.java")).contains("findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc");
    }

    /** Never store brokerage passwords, trading passwords or OTPs. */
    @Test
    void noBrokerCredentialFields() throws IOException {
        Pattern creds = Pattern.compile("(?i)(broker_?password|trading_?password|\\botp\\b|totp|pin_?code|tpin)");
        // The app's OWN two-step sign-in (an authenticator secret for signing in to this app, stored encrypted) is not a
        // broker credential. Only these reviewed files may mention it; broker passwords, PINs and OTPs stay banned everywhere.
        Set<String> ownTwoStepSignIn = Set.of("auth/entity/User.java", "auth/twofactor/Totp.java", "auth/twofactor/TwoFactorService.java",
                "V18__two_factor.sql");
        Pattern brokerOnly = Pattern.compile("(?i)(broker_?password|trading_?password|pin_?code|tpin)");
        List<String> offenders = new ArrayList<>();
        SOURCES.forEach((file, src) -> {
            if ((ownTwoStepSignIn.contains(file) ? brokerOnly : creds).matcher(src).find()) offenders.add(file);
        });
        try (Stream<Path> sql = Files.walk(Paths.get("src/main/resources/db/migration"))) {
            for (Path p : sql.filter(f -> f.toString().endsWith(".sql")).toList()) {
                String name = p.getFileName().toString();
                if ((ownTwoStepSignIn.contains(name) ? brokerOnly : creds).matcher(Files.readString(p)).find()) offenders.add(name);
            }
        }
        assertThat(offenders).isEmpty();
    }
}
