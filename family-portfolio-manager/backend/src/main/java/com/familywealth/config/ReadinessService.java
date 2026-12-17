package com.familywealth.config;

import com.familywealth.document.DocumentCrypto;
import com.familywealth.marketdata.refresh.MarketDataRun;
import com.familywealth.marketdata.refresh.MarketDataRunRepository;
import com.familywealth.notification.MailGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.TimeZone;

/**
 * Production readiness: checks the settings and state that matter for a real deployment and names exactly
 * what is missing. Logged at startup and shown to administrators. Nothing here changes any setting.
 */
@Service
public class ReadinessService {
    private static final Logger log = LoggerFactory.getLogger(ReadinessService.class);

    public enum Level { OK, INFO, WARN, FAIL }

    public record Check(String area, Level level, String message) {}

    public record Report(Level overall, Instant checkedAt, List<Check> checks) {}

    private final AppProperties props;
    private final DocumentCrypto crypto;
    private final MailGateway mail;
    private final JdbcTemplate jdbc;
    private final MarketDataRunRepository runs;
    private final boolean swagger;
    private final com.familywealth.household.PlatformSettings platformSettings;

    public ReadinessService(AppProperties props, DocumentCrypto crypto, MailGateway mail, JdbcTemplate jdbc, MarketDataRunRepository runs,
                            @Value("${springdoc.api-docs.enabled:true}") boolean swagger, com.familywealth.household.PlatformSettings platformSettings) {
        this.platformSettings = platformSettings;
        this.props = props;
        this.crypto = crypto;
        this.mail = mail;
        this.jdbc = jdbc;
        this.runs = runs;
        this.swagger = swagger;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logAtStartup() {
        try {
            Report r = check();
            for (Check c : r.checks()) {
                if (c.level() == Level.WARN || c.level() == Level.FAIL) log.warn("Readiness [{}] {}: {}", c.level(), c.area(), c.message());
            }
            log.info("Readiness: {} ({} checks)", r.overall(), r.checks().size());
        } catch (RuntimeException e) {
            log.warn("Readiness check could not run: {}", e.getMessage());
        }
    }

    public Report check() {
        List<Check> out = new ArrayList<>();
        boolean https = props.frontendUrl() != null && props.frontendUrl().startsWith("https://");

        out.add(https ? ok("HTTPS", "The app is served over HTTPS (" + props.frontendUrl() + ").")
                : warn("HTTPS", "FRONTEND_URL is " + props.frontendUrl() + ". On a server reachable by others use HTTPS: run with docker-compose.prod.yml and set DOMAIN."));
        if (props.security().refreshCookieSecure()) out.add(ok("Session cookie", "The sign-in cookie is only sent over HTTPS."));
        else out.add(new Check("Session cookie", https ? Level.FAIL : Level.WARN,
                "REFRESH_COOKIE_SECURE is false, so the sign-in cookie can travel over plain HTTP. Set it to true when using HTTPS."));
        out.add(platformSettings.signupMode() == AppProperties.RegistrationMode.OPEN
                ? warn("Sign-up", "Sign-up is open: anyone who can reach the app can create a family space. Switch to invite-only under Platform → Families & invites unless you mean it.")
                : ok("Sign-up", "New families join only with an invite link."));
        out.add(swagger ? warn("API documentation", "Swagger UI is enabled (SWAGGER_ENABLED). Turn it off on a public server.")
                : ok("API documentation", "Swagger UI is off."));
        out.add(crypto.isConfigured() ? ok("Documents", "Documents are encrypted with DOCUMENT_ENCRYPTION_KEY. Keep a safe copy of the key: files cannot be opened without it.")
                : warn("Documents", crypto.problem()));
        out.add(mail.isConfigured() ? ok("Email", "Email is set up (password resets and email notifications).")
                : warn("Email", "SMTP is not set up (SMTP_HOST, SMTP_PORT, SMTP_USERNAME, SMTP_PASSWORD): password-reset emails and email notifications are not sent."));
        out.add(props.marketData().eodhd() != null && props.marketData().eodhd().apiKey() != null && !props.marketData().eodhd().apiKey().isBlank()
                ? ok("Prices", "EODHD_API_KEY is set (BSE-only and international prices).")
                : info("Prices", "No EODHD_API_KEY: NSE stocks/ETFs (NSE files) and mutual funds (AMFI) still get prices; BSE-only and foreign securities do not."));
        out.add(info("Time zone", "Dates follow " + TimeZone.getDefault().getID() + " (APP_TIME_ZONE)."));

        try {
            // version is text in Flyway's table ("9" > "12"), so take the latest by install order
            String version = jdbc.queryForObject("select version from flyway_schema_history where success and version is not null "
                    + "order by installed_rank desc limit 1", String.class);
            Integer failed = jdbc.queryForObject("select count(*) from flyway_schema_history where not success", Integer.class);
            out.add(failed != null && failed > 0 ? fail("Database", failed + " database migration(s) failed; see flyway_schema_history.")
                    : ok("Database", "Connected; schema at version " + version + "."));
        } catch (RuntimeException e) {
            out.add(fail("Database", "The database could not be checked: " + e.getMessage()));
        }

        Path storage = Paths.get(props.storage() == null || props.storage().root() == null ? "./data/files" : props.storage().root()).toAbsolutePath();
        try {
            Files.createDirectories(storage);
            out.add(Files.isWritable(storage) ? ok("File storage", "Writable at " + storage + ". Back this volume up together with the database.")
                    : fail("File storage", storage + " is not writable (STORAGE_DIR)."));
        } catch (Exception e) {
            out.add(fail("File storage", storage + " cannot be created (STORAGE_DIR): " + e.getMessage()));
        }

        runs.findFirstByTypeAndStatusInOrderByIdDesc(MarketDataRun.Type.PRICES, EnumSet.of(MarketDataRun.Status.SUCCEEDED, MarketDataRun.Status.PARTIAL))
                .ifPresentOrElse(r -> {
                    Instant at = r.getFinishedAt() != null ? r.getFinishedAt() : r.getStartedAt();
                    long days = Duration.between(at, Instant.now()).toDays();
                    out.add(days > 4 ? warn("Price refresh", "The last successful price refresh was " + days + " days ago. Check Admin → Market Data and MARKET_DATA_SCHEDULER_ENABLED.")
                            : ok("Price refresh", "Last successful price refresh " + (days == 0 ? "today" : days + " day(s) ago") + "."));
                }, () -> out.add(info("Price refresh", "No price refresh has run yet. It runs on weekdays at 16:15; an administrator can run it from Admin → Market Data.")));

        out.add(info("Backups", "The production overlay (docker-compose.prod.yml) runs encrypted daily backups of the database and files into BACKUP_DIR. "
                + "Copy them off this server, and keep BACKUP_PASSPHRASE and DOCUMENT_ENCRYPTION_KEY somewhere safe."));

        Level overall = out.stream().map(Check::level).max(Enum::compareTo).orElse(Level.OK);
        return new Report(overall == Level.INFO ? Level.OK : overall, Instant.now(), out);
    }

    private static Check ok(String area, String msg) { return new Check(area, Level.OK, msg); }
    private static Check info(String area, String msg) { return new Check(area, Level.INFO, msg); }
    private static Check warn(String area, String msg) { return new Check(area, Level.WARN, msg); }
    private static Check fail(String area, String msg) { return new Check(area, Level.FAIL, msg); }
}
