package com.familywealth.household;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.entity.Role;
import com.familywealth.auth.entity.User;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.csv.CsvWriter;
import com.familywealth.common.exception.ApiException;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.document.DocumentCrypto;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.storage.FileStorage;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSetMetaData;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A family's own data as a download, and deleting the family's space for good. Both are for the household's
 * administrator only and touch nothing outside the household.
 */
@Service
public class HouseholdDataService {
    private static final Logger log = LoggerFactory.getLogger(HouseholdDataService.class);
    private static final String M = "(select id from family_members where household_id = :h)";
    private static final String U = "(select id from users where household_id = :h)";

    /** One CSV per table: file name and the query (every query is limited to the household :h). */
    private static final Map<String, String> EXPORT = new LinkedHashMap<>();
    static {
        EXPORT.put("family_members", "select * from family_members where household_id = :h order by id");
        EXPORT.put("family_groups", "select * from family_groups where household_id = :h order by id");
        EXPORT.put("family_group_members", "select * from family_group_members where group_id in (select id from family_groups where household_id = :h)");
        EXPORT.put("users", "select id, email, full_name, enabled, linked_member_id, created_at from users where household_id = :h order by id");
        EXPORT.put("accounts", "select * from investment_accounts where id in (select account_id from account_members where family_member_id in " + M + ") order by id");
        EXPORT.put("account_owners", "select * from account_members where family_member_id in " + M);
        EXPORT.put("transactions", "select * from ledger_transactions where family_member_id in " + M + " order by trade_date, id");
        EXPORT.put("holdings", "select * from holdings where family_member_id in " + M + " order by id");
        EXPORT.put("acquisition_lots", "select * from acquisition_lots where holding_id in (select id from holdings where family_member_id in " + M + ") order by id");
        EXPORT.put("lot_disposals", "select * from lot_disposals where holding_id in (select id from holdings where family_member_id in " + M + ") order by id");
        EXPORT.put("daily_values", "select * from member_daily_values where family_member_id in " + M + " order by value_date, family_member_id");
        EXPORT.put("sip_plans", "select * from sip_plans where family_member_id in " + M + " order by id");
        EXPORT.put("sip_pauses", "select * from sip_pauses where sip_plan_id in (select id from sip_plans where family_member_id in " + M + ") order by id");
        EXPORT.put("net_worth_items", "select * from net_worth_items where family_member_id in " + M + " order by id");
        EXPORT.put("net_worth_values", "select * from net_worth_values where item_id in (select id from net_worth_items where family_member_id in " + M + ") order by id");
        EXPORT.put("watchlists", "select * from watchlists where user_id in " + U + " order by id");
        EXPORT.put("watchlist_items", "select * from watchlist_items where watchlist_id in (select id from watchlists where user_id in " + U + ") order by id");
        EXPORT.put("price_alerts", "select * from price_alerts where item_id in (select i.id from watchlist_items i join watchlists w on w.id = i.watchlist_id where w.user_id in " + U + ") order by id");
        EXPORT.put("fund_disclosures", "select * from fund_disclosures where household_id = :h order by id");
        EXPORT.put("fund_disclosure_lines", "select l.* from fund_disclosure_lines l join fund_disclosures d on d.id = l.disclosure_id where d.household_id = :h order by l.id");
        EXPORT.put("allocation_targets", "select * from allocation_targets where household_id = :h order by asset_class");
        EXPORT.put("fund_costs", "select * from fund_costs where household_id = :h order by instrument_id");
        EXPORT.put("goals", "select * from goals where household_id = :h order by id");
        EXPORT.put("goal_links", "select l.* from goal_links l join goals g on g.id = l.goal_id where g.household_id = :h order by l.goal_id");
        EXPORT.put("nominations", "select * from nominations where household_id = :h order by subject_kind, subject_id, id");
        EXPORT.put("emergency_contacts", "select * from emergency_contacts where household_id = :h order by id");
        EXPORT.put("lumpsum_rules", "select * from topup_rules where user_id in " + U + " order by id");
        EXPORT.put("documents", "select id, family_member_id, account_id, instrument_id, category, title, document_date, original_filename, file_type, size_bytes, notes, created_at, deleted_at from documents where family_member_id in " + M + " order by id");
        EXPORT.put("private_instruments", "select * from instruments where household_id = :h order by id");
        EXPORT.put("private_instrument_prices", "select * from market_prices where instrument_id in (select id from instruments where household_id = :h) order by instrument_id, price_date");
        EXPORT.put("import_value_mappings", "select * from import_mappings where household_id = :h order by id");
        EXPORT.put("audit_log", "select * from audit_logs where household_id = :h order by id");
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final AccessControlService access;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final FileStorage storage;
    private final DocumentCrypto crypto;
    private final HouseholdRepository households;
    private final AuditService audit;
    private final com.familywealth.config.AppProperties props;

    public HouseholdDataService(NamedParameterJdbcTemplate jdbc, AccessControlService access, UserRepository users, PasswordEncoder encoder,
                                FileStorage storage, DocumentCrypto crypto, HouseholdRepository households, AuditService audit,
                                com.familywealth.config.AppProperties props, com.familywealth.emergency.EmergencyService emergency) {
        this.props = props;
        this.emergency = emergency;
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
        this.encoder = encoder;
        this.storage = storage;
        this.crypto = crypto;
        this.households = households;
        this.audit = audit;
    }

    private final com.familywealth.emergency.EmergencyService emergency;

    public record Export(String filename, byte[] zip) {}

    public record DeleteRequest(@NotBlank @Size(max = 100) String confirmName, @NotBlank @Size(max = 200) String password) {}

    // ================================================================== export

    @Transactional
    public Export export() {
        access.assertAdmin();
        Long h = access.householdId();
        var p = new MapSqlParameterSource("h", h);
        List<String> notes = new ArrayList<>();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (var e : EXPORT.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey() + ".csv"));
                zip.write(csv(e.getValue(), p).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            var docs = jdbc.queryForList("select id, storage_key, original_filename from documents where deleted_at is null and family_member_id in " + M + " order by id", p);
            for (var d : docs) {
                String key = (String) d.get("storage_key");
                String name = "documents/" + d.get("id") + "-" + ((String) d.get("original_filename")).replaceAll("[^A-Za-z0-9._ -]", "_");
                try {
                    if (!crypto.isConfigured()) throw new IllegalStateException("DOCUMENT_ENCRYPTION_KEY is not set");
                    byte[] plain = crypto.decrypt(storage.read(key), key);
                    zip.putNextEntry(new ZipEntry(name));
                    zip.write(plain);
                    zip.closeEntry();
                } catch (RuntimeException ex) {
                    notes.add("Document " + d.get("id") + " could not be included: " + ex.getMessage());
                }
            }
            try {
                var info = emergency.readInfoForExport(h);
                if (info != null) {
                    zip.putNextEntry(new ZipEntry("emergency_information.json"));
                    zip.write(new com.fasterxml.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsBytes(info));
                    zip.closeEntry();
                }
            } catch (RuntimeException ex) {
                notes.add("The emergency notes could not be included: " + ex.getMessage());
            }
            zip.putNextEntry(new ZipEntry("README.txt"));
            zip.write(readme(docs.size(), notes).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        audit.record("HOUSEHOLD", h, "EXPORT", null, Map.of("documents", notes.isEmpty() ? "all" : "some missing"), null);
        return new Export("family-data-" + LocalDate.now() + ".zip", out.toByteArray());
    }

    private String csv(String sql, MapSqlParameterSource p) {
        StringBuilder sb = new StringBuilder();
        jdbc.query(sql, p, rs -> {
            ResultSetMetaData md = rs.getMetaData();
            if (sb.isEmpty()) {
                for (int i = 1; i <= md.getColumnCount(); i++) sb.append(i > 1 ? "," : "").append(md.getColumnLabel(i));
                sb.append('\n');
            }
            for (int i = 1; i <= md.getColumnCount(); i++) {
                Object v = rs.getObject(i);
                sb.append(i > 1 ? "," : "").append(v == null ? "" : CsvWriter.escape(v instanceof java.math.BigDecimal b ? b.toPlainString() : v.toString()));
            }
            sb.append('\n');
        });
        if (sb.isEmpty()) {
            // Header only, so an empty table still shows its columns.
            jdbc.query("select * from (" + sql + ") t limit 0", p, (org.springframework.jdbc.core.ResultSetExtractor<Void>) rs -> {
                ResultSetMetaData md = rs.getMetaData();
                for (int i = 1; i <= md.getColumnCount(); i++) sb.append(i > 1 ? "," : "").append(md.getColumnLabel(i));
                sb.append('\n');
                return null;
            });
        }
        return sb.toString();
    }

    private static String readme(int documents, List<String> notes) {
        return "Family Wealth Manager - your family's data, exported " + LocalDate.now() + "\n\n"
                + "One CSV file per kind of record. Amounts are exact decimals; dates are ISO (YYYY-MM-DD).\n"
                + "Shared instruments and prices are referred to by instrument_id; instruments only your family uses are in private_instruments.csv.\n"
                + "Passwords are never exported.\n"
                + "documents/ holds " + documents + " stored document(s), decrypted.\n"
                + (notes.isEmpty() ? "" : "\nProblems:\n - " + String.join("\n - ", notes) + "\n");
    }

    // ================================================================== delete

    /**
     * Permanently removes the household: its members, accounts, transactions, holdings, SIPs, net worth, watchlists,
     * notifications, documents (and their files), imports, users and audit entries. Shared instruments and prices stay.
     */
    // A refused request still commits, so wrong-password attempts are counted (nothing is deleted before the checks pass).
    @Transactional(noRollbackFor = ApiException.class)
    public void delete(DeleteRequest req) {
        access.assertAdmin();
        Long h = access.householdId();
        Household household = households.findById(h).orElseThrow();
        User me = users.findById(CurrentUser.get().userId()).orElseThrow();
        // Same limit as signing in: after too many wrong passwords the account is locked for a while.
        if (me.getLockedUntil() != null && me.getLockedUntil().isAfter(java.time.Instant.now())) {
            throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "Too many wrong passwords. Try again later.");
        }
        if (!encoder.matches(req.password(), me.getPasswordHash())) {
            me.setFailedLogins(me.getFailedLogins() + 1);
            if (me.getFailedLogins() >= props.security().maxFailedLogins()) {
                me.setLockedUntil(java.time.Instant.now().plus(props.security().lockoutDuration()));
                me.setFailedLogins(0);
                audit.record("HOUSEHOLD", h, "DELETE_LOCKED", null, java.util.Map.of("reason", "too many wrong passwords"), null);
                throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "Too many wrong passwords. Try again later.");
            }
            throw new ApiException(HttpStatus.FORBIDDEN, "PASSWORD_INCORRECT", "The password is not correct");
        }
        me.setFailedLogins(0);
        if (!household.getName().strip().equalsIgnoreCase(req.confirmName().strip())) {
            throw new BusinessRuleException("CONFIRMATION_MISMATCH", "Type the family name exactly as shown to confirm");
        }
        List<User> mine = users.findByHouseholdIdOrderByIdAsc(h);
        boolean runsPlatform = mine.stream().anyMatch(u -> u.hasRole(Role.PLATFORM_ADMIN));
        long otherPlatformAdmins = users.findAll().stream()
                .filter(u -> !h.equals(u.getHouseholdId()) && u.isEnabled() && u.hasRole(Role.PLATFORM_ADMIN)).count();
        if (runsPlatform && otherPlatformAdmins == 0) {
            throw new BusinessRuleException("PLATFORM_ADMIN_HOUSEHOLD",
                    "This family includes the person who runs the app. Give the platform role to someone in another family first.");
        }

        var p = new MapSqlParameterSource("h", h);
        List<String> files = new ArrayList<>(jdbc.queryForList("select storage_key from documents where family_member_id in " + M, p, String.class));
        files.addAll(jdbc.queryForList("select f.storage_key from import_files f join import_jobs j on j.id = f.import_job_id where j.created_by in " + U, p, String.class));
        List<Long> accountIds = jdbc.queryForList("select distinct account_id from account_members where family_member_id in " + M, p, Long.class);
        int memberCount = jdbc.queryForObject("select count(*) from family_members where household_id = :h", p, Integer.class);
        p.addValue("a", accountIds.isEmpty() ? List.of(-1L) : accountIds);

        for (String sql : List.of(
                "delete from import_jobs where created_by in " + U + " or default_member_id in " + M + " or default_account_id in (:a)",
                "delete from documents where family_member_id in " + M,
                "delete from sip_plans where family_member_id in " + M,
                "delete from net_worth_values where item_id in (select id from net_worth_items where family_member_id in " + M + ")",
                "delete from net_worth_items where family_member_id in " + M,
                "delete from member_daily_values where family_member_id in " + M,
                "delete from snapshot_dirty where family_member_id in " + M,
                "delete from holdings where family_member_id in " + M,
                "delete from ledger_transactions where family_member_id in " + M,
                "delete from investment_accounts where id in (:a)",
                "delete from watchlists where user_id in " + U,
                "delete from topup_rules where user_id in " + U,
                "delete from fund_disclosures where household_id = :h",
                "delete from allocation_targets where household_id = :h",
                "delete from fund_costs where household_id = :h",
                "delete from goals where household_id = :h",
                "delete from nominations where household_id = :h",
                "delete from emergency_contacts where household_id = :h",
                "delete from emergency_info where household_id = :h",
                "delete from notifications where user_id in " + U,
                "delete from notification_preferences where user_id in " + U,
                "delete from family_groups where household_id = :h",
                "delete from import_mappings where household_id = :h",
                "delete from audit_logs where household_id = :h",
                // The family's private instruments (and the prices it entered for them) go too; shared ones stay.
                "delete from market_prices where instrument_id in (select id from instruments where household_id = :h)",
                "delete from instruments where household_id = :h")) {
            jdbc.update(sql, p);
        }
        // Shared records (prices entered, refresh runs, invites) keep their row but no longer name the deleted users.
        for (var fk : jdbc.getJdbcTemplate().queryForList("""
                select c.conrelid::regclass::text as tbl, a.attname as col
                from pg_constraint c join pg_attribute a on a.attrelid = c.conrelid and a.attnum = any (c.conkey)
                where c.contype = 'f' and c.confrelid = 'users'::regclass and c.confdeltype in ('a', 'r')""")) {
            String table = ((String) fk.get("tbl")).replace("\"", ""), column = (String) fk.get("col");
            if (!table.matches("[a-z_.]+") || !column.matches("[a-z_]+")) continue;
            jdbc.update("update " + table + " set " + column + " = null where " + column + " in " + U, p);
        }
        jdbc.update("update users set linked_member_id = null where household_id = :h", p);
        jdbc.update("delete from users where household_id = :h", p);
        jdbc.update("delete from family_members where household_id = :h", p);
        jdbc.update("delete from households where id = :h", p);
        audit.recordFor(null, null, "HOUSEHOLD", h, "DELETE", Map.of("members", memberCount, "users", mine.size(), "files", files.size()));

        // Files go only once the database change has committed.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                for (String key : files) {
                    try {
                        storage.delete(key);
                    } catch (RuntimeException ex) {
                        log.warn("Could not delete stored file {} of deleted household {}", key, h, ex);
                    }
                }
            }
        });
    }
}
