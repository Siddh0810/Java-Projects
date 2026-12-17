package com.familywealth.household;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.auth.service.TokenHasher;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.config.AppProperties;
import com.familywealth.household.HouseholdDtos.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * What the platform administrator runs: invite links, the sign-up setting and an overview of the families on
 * this installation. Nothing here reads any family's financial data.
 */
@Service
public class PlatformService {
    static final int DEFAULT_INVITE_DAYS = 7, MAX_INVITE_DAYS = 30;
    private final HouseholdInviteRepository invites;
    private final PlatformSettings settings;
    private final AppProperties props;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public PlatformService(HouseholdInviteRepository invites, PlatformSettings settings, AppProperties props, JdbcTemplate jdbc, AuditService audit) {
        this.invites = invites;
        this.settings = settings;
        this.props = props;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** Names, sizes and dates only. */
    @Transactional(readOnly = true)
    public List<HouseholdSummary> households() {
        return jdbc.query("""
                select h.id, h.name, h.created_at,
                       (select count(*) from family_members m where m.household_id = h.id and m.deleted_at is null) as members,
                       (select count(*) from users u where u.household_id = h.id) as users,
                       (select max(l.created_at) from login_history l join users u on u.id = l.user_id where u.household_id = h.id and l.success) as last_sign_in
                from households h order by h.id""",
                (rs, i) -> new HouseholdSummary(rs.getLong("id"), rs.getString("name"), instant(rs.getTimestamp("created_at")),
                        rs.getLong("members"), rs.getLong("users"), instant(rs.getTimestamp("last_sign_in"))));
    }

    @Transactional(readOnly = true)
    public List<InviteView> invites() {
        return invites.findTop100ByOrderByIdDesc().stream().map(PlatformService::view).toList();
    }

    @Transactional
    public CreatedInvite createInvite(CreateInviteRequest req) {
        int days = req == null || req.validDays() == null ? DEFAULT_INVITE_DAYS : req.validDays();
        if (days < 1 || days > MAX_INVITE_DAYS) throw new BusinessRuleException("INVALID_VALIDITY", "An invite can be valid for 1 to " + MAX_INVITE_DAYS + " days");
        String raw = TokenHasher.newToken();
        String note = req == null || req.note() == null || req.note().isBlank() ? null : req.note().strip();
        HouseholdInvite inv = invites.save(new HouseholdInvite(TokenHasher.sha256(raw), note, CurrentUser.get().userId(),
                Instant.now().plus(Duration.ofDays(days))));
        audit.record("HOUSEHOLD_INVITE", inv.getId(), "CREATE", null, Map.of("expiresAt", inv.getExpiresAt().toString()), note);
        String base = props.frontendUrl() == null ? "" : props.frontendUrl().replaceAll("/+$", "");
        return new CreatedInvite(view(inv), raw, base + "/join/" + raw);
    }

    @Transactional
    public InviteView revoke(Long id) {
        HouseholdInvite inv = invites.findById(id).orElseThrow(() -> new NotFoundException("Invite", id));
        if (inv.getUsedAt() != null) throw new BusinessRuleException("INVITE_USED", "This invite has already been used");
        inv.revoke();
        audit.record("HOUSEHOLD_INVITE", id, "REVOKE", null, null, null);
        return view(inv);
    }

    @Transactional(readOnly = true)
    public SignupSetting signup() {
        return new SignupSetting(normal(settings.signupMode()), !settings.isSet());
    }

    @Transactional
    public SignupSetting setSignup(SignupSettingRequest req) {
        var mode = normal(req.mode());
        var before = signup().mode();
        settings.setSignupMode(mode, CurrentUser.get().userId());
        audit.record("PLATFORM_SETTING", PlatformSettings.SIGNUP_MODE, "UPDATE", Map.of("mode", before), Map.of("mode", mode), null);
        return signup();
    }

    /** FIRST_USER_ONLY is the old name for invite-only. */
    static AppProperties.RegistrationMode normal(AppProperties.RegistrationMode m) {
        return m == AppProperties.RegistrationMode.OPEN ? m : AppProperties.RegistrationMode.INVITE_ONLY;
    }

    static InviteView view(HouseholdInvite i) {
        Instant now = Instant.now();
        String status = i.getUsedAt() != null ? "USED" : i.getRevokedAt() != null ? "REVOKED" : now.isAfter(i.getExpiresAt()) ? "EXPIRED" : "OPEN";
        return new InviteView(i.getId(), i.getNote(), i.getCreatedAt(), i.getExpiresAt(), i.getUsedAt(), i.getHouseholdId(), i.getRevokedAt(), status);
    }

    private static Instant instant(Timestamp t) { return t == null ? null : t.toInstant(); }
}
