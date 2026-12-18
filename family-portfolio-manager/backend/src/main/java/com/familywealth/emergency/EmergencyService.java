package com.familywealth.emergency;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.document.DocumentCrypto;
import com.familywealth.family.service.AccessControlService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/**
 * The family emergency file: nominees on each account and asset, people to contact, and where the will, documents and
 * locker are. Family administrators only. The "where things are" notes are encrypted at rest.
 */
@Service
public class EmergencyService {
    /** Assets for which banks and schemes take a nomination. */
    static final Set<String> NOMINABLE = Set.of("FIXED_DEPOSIT", "RECURRING_DEPOSIT", "BANK_BALANCE", "PPF", "EPF", "NPS", "INSURANCE",
            "SOVEREIGN_GOLD_BOND", "BOND");
    static final int MAX_NOMINEES = 10;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final NamedParameterJdbcTemplate jdbc;
    private final AccessControlService access;
    private final DocumentCrypto crypto;
    private final ObjectMapper json;
    private final AuditService audit;

    public EmergencyService(NamedParameterJdbcTemplate jdbc, AccessControlService access, DocumentCrypto crypto, ObjectMapper json, AuditService audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.crypto = crypto;
        this.json = json;
        this.audit = audit;
    }

    public enum SubjectKind { ACCOUNT, NET_WORTH }

    public record Nominee(@NotBlank @Size(max = 150) String name, @Size(max = 40) String relationship,
                          @NotNull @DecimalMin(value = "0.01") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal sharePct) {}

    public record NomineesRequest(@NotNull SubjectKind subjectKind, @NotNull Long subjectId, @NotNull @Size(max = MAX_NOMINEES) List<@Valid Nominee> nominees) {}

    public record ContactRequest(@NotBlank @Size(max = 150) String name, @NotBlank @Size(max = 60) String role, @Size(max = 40) String phone,
                                 @Email @Size(max = 200) String email, @Size(max = 500) String notes) {}

    public record Info(@Size(max = 2000) String willLocation, @Size(max = 2000) String documentsLocation, @Size(max = 2000) String lockerDetails,
                       @Size(max = 2000) String insuranceDetails, @Size(max = 4000) String instructions) {
        boolean isEmpty() { return blank(willLocation) && blank(documentsLocation) && blank(lockerDetails) && blank(insuranceDetails) && blank(instructions); }
    }

    public record Subject(SubjectKind kind, Long id, String name, String detail, String owners, List<Nominee> nominees, String status) {}

    public record Contact(Long id, String name, String role, String phone, String email, String notes) {}

    public record Check(String level, String text) {}

    public record View(List<Subject> accounts, List<Subject> assets, List<Contact> contacts, Info info, Instant infoUpdatedAt,
                       int readinessPct, List<Check> checks, boolean infoAvailable, String problem) {}

    // ================================================================== read

    @Transactional(readOnly = true)
    public View view() {
        access.assertAdmin();
        Long h = household();
        Set<Long> members = access.visibleMemberIds();
        Map<String, List<Nominee>> noms = new HashMap<>();
        jdbc.query("select subject_kind, subject_id, nominee_name, relationship, share_pct from nominations where household_id = :h order by id",
                new MapSqlParameterSource("h", h), rs -> {
                    noms.computeIfAbsent(rs.getString(1) + ":" + rs.getLong(2), k -> new ArrayList<>())
                            .add(new Nominee(rs.getString(3), rs.getString(4), rs.getBigDecimal(5)));
                });
        List<Subject> accounts = members.isEmpty() ? List.of() : jdbc.query("""
                select a.id, a.name, a.account_type, a.institution, string_agg(m.full_name || case when am.ownership_role <> 'PRIMARY' then ' (' || lower(am.ownership_role) || ')' else '' end, ', ' order by m.full_name)
                from investment_accounts a join account_members am on am.account_id = a.id join family_members m on m.id = am.family_member_id
                where a.deleted_at is null and a.closed_on is null and a.id in (select account_id from account_members where family_member_id in (:m))
                group by a.id, a.name, a.account_type, a.institution order by a.name""", new MapSqlParameterSource("m", members),
                (rs, n) -> subject(SubjectKind.ACCOUNT, rs.getLong(1), rs.getString(2), label(rs.getString(3), rs.getString(4)), rs.getString(5), noms, true));
        List<Subject> assets = members.isEmpty() ? List.of() : jdbc.query("""
                select i.id, i.name, i.category, i.institution, m.full_name from net_worth_items i join family_members m on m.id = i.family_member_id
                where i.family_member_id in (:m) and i.kind = 'ASSET' and i.deleted_at is null and i.closed_on is null order by i.name""",
                new MapSqlParameterSource("m", members),
                (rs, n) -> subject(SubjectKind.NET_WORTH, rs.getLong(1), rs.getString(2), label(rs.getString(3), rs.getString(4)), rs.getString(5), noms,
                        NOMINABLE.contains(rs.getString(3))));
        List<Contact> contacts = contacts(h);
        Info info = null;
        Instant infoAt = null;
        var sealed = jdbc.query("select sealed, updated_at from emergency_info where household_id = :h", new MapSqlParameterSource("h", h),
                (rs, n) -> new Object[]{rs.getBytes(1), rs.getTimestamp(2).toInstant()});
        if (!sealed.isEmpty() && crypto.isConfigured()) {
            info = open((byte[]) sealed.getFirst()[0], h);
            infoAt = (Instant) sealed.getFirst()[1];
        }

        List<Check> checks = new ArrayList<>();
        int total = 0, done = 0;
        for (Subject s : concat(accounts, assets)) {
            if ("NOT_NEEDED".equals(s.status())) continue;
            total++;
            if ("OK".equals(s.status())) done++;
            else if ("MISSING".equals(s.status())) checks.add(new Check("WARN", s.name() + " (" + s.owners() + ") has no nominee."));
            else checks.add(new Check("WARN", s.name() + ": nominee shares add up to " + sum(s.nominees()).stripTrailingZeros().toPlainString() + "%, not 100%."));
        }
        total += 3;
        if (!contacts.isEmpty()) done++; else checks.add(new Check("WARN", "Add at least one person to contact (a CA, lawyer or trusted relative)."));
        if (info != null && !blank(info.willLocation())) done++; else checks.add(new Check("INFO", "Say where the will is kept (or that there is none yet)."));
        if (info != null && !blank(info.documentsLocation())) done++; else checks.add(new Check("INFO", "Say where the important papers are (policies, property papers, passwords manager)."));
        int pct = total == 0 ? 100 : BigDecimal.valueOf(done * 100L).divide(BigDecimal.valueOf(total), 0, RoundingMode.HALF_EVEN).intValue();
        return new View(accounts, assets, contacts, info, infoAt, pct, checks, crypto.isConfigured(),
                crypto.isConfigured() ? null : "The important-information notes need DOCUMENT_ENCRYPTION_KEY set on the server (they are stored encrypted).");
    }

    private static Subject subject(SubjectKind kind, long id, String name, String detail, String owners, Map<String, List<Nominee>> noms, boolean nominable) {
        List<Nominee> list = noms.getOrDefault(kind + ":" + id, List.of());
        String status = list.isEmpty() ? (nominable ? "MISSING" : "NOT_NEEDED")
                : sum(list).subtract(HUNDRED).abs().compareTo(new BigDecimal("0.01")) <= 0 ? "OK" : "SHARES";
        return new Subject(kind, id, name, detail, owners, list, status);
    }

    // ================================================================== nominees

    @Transactional
    public void setNominees(NomineesRequest r) {
        access.assertAdmin();
        Long h = household();
        Set<Long> members = access.visibleMemberIds();
        Integer owned = switch (r.subjectKind()) {
            case ACCOUNT -> jdbc.queryForObject("""
                    select count(*) from investment_accounts a where a.id = :id and a.deleted_at is null
                      and exists (select 1 from account_members am where am.account_id = a.id and am.family_member_id in (:m))""",
                    new MapSqlParameterSource("id", r.subjectId()).addValue("m", members.isEmpty() ? Set.of(-1L) : members), Integer.class);
            case NET_WORTH -> jdbc.queryForObject("""
                    select count(*) from net_worth_items where id = :id and deleted_at is null and kind = 'ASSET' and family_member_id in (:m)""",
                    new MapSqlParameterSource("id", r.subjectId()).addValue("m", members.isEmpty() ? Set.of(-1L) : members), Integer.class);
        };
        if (owned == null || owned == 0) throw new NotFoundException(r.subjectKind() == SubjectKind.ACCOUNT ? "Account" : "Asset", r.subjectId());
        if (!r.nominees().isEmpty() && sum(r.nominees()).subtract(HUNDRED).abs().compareTo(new BigDecimal("0.01")) > 0) {
            throw new BusinessRuleException("SHARES_NOT_100", "The nominees' shares must add up to 100% (they add up to " + sum(r.nominees()).stripTrailingZeros().toPlainString() + "%).");
        }
        Set<String> names = new HashSet<>();
        for (Nominee n : r.nominees()) {
            if (!names.add(n.name().strip().toLowerCase(Locale.ROOT))) throw new BusinessRuleException("DUPLICATE_NOMINEE", n.name().strip() + " is listed twice.");
        }
        var p = new MapSqlParameterSource("h", h).addValue("k", r.subjectKind().name()).addValue("id", r.subjectId());
        // Saves at the same moment take turns (the family's row is the lock), so the list is never doubled.
        jdbc.queryForObject("select id from households where id = :h for update", p, Long.class);
        jdbc.update("delete from nominations where household_id = :h and subject_kind = :k and subject_id = :id", p);
        for (Nominee n : r.nominees()) {
            jdbc.update("insert into nominations (household_id, subject_kind, subject_id, nominee_name, relationship, share_pct) values (:h, :k, :id, :n, :r, :s)",
                    new MapSqlParameterSource("h", h).addValue("k", r.subjectKind().name()).addValue("id", r.subjectId())
                            .addValue("n", n.name().strip()).addValue("r", blank(n.relationship()) ? null : n.relationship().strip()).addValue("s", n.sharePct()));
        }
        audit.record("NOMINATION", r.subjectId(), "SET", null, Map.of("kind", r.subjectKind(), "nominees", r.nominees().size()), null);
    }

    // ================================================================== contacts

    private List<Contact> contacts(Long h) {
        return jdbc.query("select id, name, role, phone, email, notes from emergency_contacts where household_id = :h order by id",
                new MapSqlParameterSource("h", h), (rs, n) -> new Contact(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6)));
    }

    @Transactional
    public Long addContact(ContactRequest r) {
        access.assertAdmin();
        Integer n = jdbc.queryForObject("select count(*) from emergency_contacts where household_id = :h", new MapSqlParameterSource("h", household()), Integer.class);
        if (n != null && n >= 30) throw new BusinessRuleException("TOO_MANY_CONTACTS", "Up to 30 contacts can be kept.");
        Long id = jdbc.queryForObject("insert into emergency_contacts (household_id, name, role, phone, email, notes) values (:h, :n, :r, :p, :e, :x) returning id",
                contactParams(r), Long.class);
        audit.record("EMERGENCY_CONTACT", id, "CREATE", null, null, null);
        return id;
    }

    @Transactional
    public void updateContact(Long id, ContactRequest r) {
        access.assertAdmin();
        if (jdbc.update("update emergency_contacts set name = :n, role = :r, phone = :p, email = :e, notes = :x where id = :id and household_id = :h",
                contactParams(r).addValue("id", id)) == 0) throw new NotFoundException("Contact", id);
        audit.record("EMERGENCY_CONTACT", id, "UPDATE", null, null, null);
    }

    @Transactional
    public void deleteContact(Long id) {
        access.assertAdmin();
        if (jdbc.update("delete from emergency_contacts where id = :id and household_id = :h", new MapSqlParameterSource("id", id).addValue("h", household())) == 0) {
            throw new NotFoundException("Contact", id);
        }
        audit.record("EMERGENCY_CONTACT", id, "DELETE", null, null, null);
    }

    private MapSqlParameterSource contactParams(ContactRequest r) {
        return new MapSqlParameterSource("h", household()).addValue("n", r.name().strip()).addValue("r", r.role().strip())
                .addValue("p", blank(r.phone()) ? null : r.phone().strip()).addValue("e", blank(r.email()) ? null : r.email().strip())
                .addValue("x", blank(r.notes()) ? null : r.notes().strip());
    }

    // ================================================================== important information (encrypted)

    @Transactional
    public void setInfo(Info info) {
        access.assertAdmin();
        if (!crypto.isConfigured()) throw new BusinessRuleException("EMERGENCY_NOT_CONFIGURED", "These notes need DOCUMENT_ENCRYPTION_KEY set on the server (they are stored encrypted).");
        Long h = household();
        var p = new MapSqlParameterSource("h", h);
        if (info.isEmpty()) {
            jdbc.update("delete from emergency_info where household_id = :h", p);
        } else {
            byte[] plain;
            try { plain = json.writeValueAsBytes(info); } catch (Exception e) { throw new IllegalStateException(e); }
            jdbc.update("""
                    insert into emergency_info (household_id, sealed, updated_by, updated_at) values (:h, :s, :u, now())
                    on conflict (household_id) do update set sealed = excluded.sealed, updated_by = excluded.updated_by, updated_at = now()""",
                    p.addValue("s", crypto.encrypt(plain, aad(h))).addValue("u", CurrentUser.idOrNull()));
        }
        audit.record("EMERGENCY_INFO", h, "UPDATE", null, null, null);
    }

    /** For the family's data download: the notes in readable form (only the family's own admin gets the download). */
    public Info readInfoForExport(Long householdId) {
        if (!crypto.isConfigured()) return null;
        var sealed = jdbc.query("select sealed from emergency_info where household_id = :h", new MapSqlParameterSource("h", householdId), (rs, n) -> rs.getBytes(1));
        return sealed.isEmpty() ? null : open(sealed.getFirst(), householdId);
    }

    private Info open(byte[] sealed, Long h) {
        try {
            return json.readValue(new String(crypto.decrypt(sealed, aad(h)), StandardCharsets.UTF_8), Info.class);
        } catch (Exception e) {
            throw new IllegalStateException("The emergency notes could not be decrypted (a different DOCUMENT_ENCRYPTION_KEY?)", e);
        }
    }

    private static String aad(Long h) { return "emergency:" + h; }

    // ================================================================== helpers

    private Long household() { return CurrentUser.get().householdId(); }

    private static BigDecimal sum(List<Nominee> l) { return l.stream().map(Nominee::sharePct).reduce(BigDecimal.ZERO, BigDecimal::add); }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private static String label(String type, String institution) {
        String t = type == null ? "" : Arrays.stream(type.toLowerCase(Locale.ROOT).split("_")).map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1))
                .reduce((a, b) -> a + " " + b).orElse("");
        return blank(institution) ? t : t + " · " + institution;
    }

    private static <T> List<T> concat(List<T> a, List<T> b) { List<T> l = new ArrayList<>(a); l.addAll(b); return l; }

}
