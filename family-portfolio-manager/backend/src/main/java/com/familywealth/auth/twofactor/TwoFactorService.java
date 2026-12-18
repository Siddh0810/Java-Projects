package com.familywealth.auth.twofactor;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.entity.User;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.auth.service.TokenHasher;
import com.familywealth.common.exception.ApiException;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.config.AppProperties;
import com.familywealth.document.DocumentCrypto;
import com.familywealth.household.HouseholdRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Two-step sign-in. After the password, a user with two-step on must give a 6-digit code from their authenticator app,
 * or one of their one-time recovery codes. The secret is stored encrypted; recovery codes and challenge tickets only as
 * hashes. A code is never accepted twice, and wrong codes count towards the same lockout as wrong passwords.
 */
@Service
public class TwoFactorService {
    public static final String ISSUER = "Family Wealth";
    static final Duration CHALLENGE_TTL = Duration.ofMinutes(5);
    public static final long CHALLENGE_SECONDS = 300;
    static final int CHALLENGE_ATTEMPTS = 5;
    static final int RECOVERY_CODES = 10;
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";   // no 0/O, 1/I
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository users;
    private final HouseholdRepository households;
    private final NamedParameterJdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final DocumentCrypto crypto;
    private final AppProperties props;
    private final AuditService audit;

    public TwoFactorService(UserRepository users, HouseholdRepository households, NamedParameterJdbcTemplate jdbc, PasswordEncoder encoder,
                            DocumentCrypto crypto, AppProperties props, AuditService audit) {
        this.users = users;
        this.households = households;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.crypto = crypto;
        this.props = props;
        this.audit = audit;
    }

    public record Status(boolean enabled, Instant enabledAt, int recoveryCodesLeft, boolean requiredByFamily, boolean available, String problem) {}

    public record Setup(String secret, String otpauthUri, String account, String issuer) {}

    public record RecoveryCodes(List<String> codes) {}

    // ================================================================== status and setup

    @Transactional(readOnly = true)
    public Status status(Long userId) {
        User u = user(userId);
        return new Status(u.isTwoFactorEnabled(), u.getTotpEnabledAt(), u.isTwoFactorEnabled() ? recoveryLeft(userId) : 0,
                requiredFor(u), crypto.isConfigured(), crypto.isConfigured() ? null
                        : "Two-step sign-in needs DOCUMENT_ENCRYPTION_KEY to be set on the server (its secret is stored encrypted).");
    }

    public boolean familyRequires(Long householdId) {
        return households.findById(householdId).map(h -> h.isRequireTwoFactor()).orElse(false);
    }

    public boolean requiredFor(User u) {
        return households.findById(u.getHouseholdId()).map(h -> h.isRequireTwoFactor()).orElse(false);
    }

    /** Starts (or restarts) setup: a new secret, not in use until a code from it is confirmed. */
    @Transactional
    public Setup begin(Long userId, String password) {
        User u = user(userId);
        checkPassword(u, password);
        if (u.isTwoFactorEnabled()) throw new BusinessRuleException("TWO_FACTOR_ALREADY_ON", "Two-step sign-in is already on. Switch it off first to move it to a new phone.");
        requireCrypto();
        byte[] secret = Totp.newSecret();
        u.setTotpSecret(crypto.encrypt(secret, storageKey(u)));
        u.setTotpLastStep(null);
        return new Setup(Totp.base32(secret), Totp.otpauthUri(ISSUER, u.getEmail(), secret), u.getEmail(), ISSUER);
    }

    /** Confirms setup with a first code; returns the recovery codes, shown once. */
    @Transactional
    public RecoveryCodes enable(Long userId, String code) {
        User u = user(userId);
        if (u.isTwoFactorEnabled()) throw new BusinessRuleException("TWO_FACTOR_ALREADY_ON", "Two-step sign-in is already on.");
        if (u.getTotpSecret() == null) throw new BusinessRuleException("TWO_FACTOR_NOT_STARTED", "Start the setup first.");
        if (!acceptCode(u, code)) throw new BusinessRuleException("TWO_FACTOR_CODE", "That code is not right. Check the phone's time is set automatically and try the newest code.");
        u.setTotpEnabledAt(Instant.now());
        List<String> codes = newRecoveryCodes(userId);
        audit.record("USER", userId, "TWO_FACTOR_ON", null, null, null);
        return new RecoveryCodes(codes);
    }

    @Transactional
    public void disable(Long userId, String password, String code) {
        User u = user(userId);
        checkPassword(u, password);
        if (!u.isTwoFactorEnabled()) return;
        if (requiredFor(u)) throw new BusinessRuleException("TWO_FACTOR_REQUIRED", "Your family requires two-step sign-in, so it cannot be switched off.");
        if (!acceptCode(u, code) && !useRecoveryCode(u, code)) throw new BusinessRuleException("TWO_FACTOR_CODE", "That code is not right.");
        clear(u);
        audit.record("USER", userId, "TWO_FACTOR_OFF", null, null, null);
    }

    @Transactional
    public RecoveryCodes regenerate(Long userId, String password, String code) {
        User u = user(userId);
        checkPassword(u, password);
        if (!u.isTwoFactorEnabled()) throw new BusinessRuleException("TWO_FACTOR_OFF", "Two-step sign-in is not on.");
        if (!acceptCode(u, code)) throw new BusinessRuleException("TWO_FACTOR_CODE", "That code is not right.");
        List<String> codes = newRecoveryCodes(userId);
        audit.record("USER", userId, "TWO_FACTOR_RECOVERY_CODES", null, null, null);
        return new RecoveryCodes(codes);
    }

    /** For a family administrator when someone lost their phone and recovery codes: they set it up again at next sign-in. */
    @Transactional
    public void adminReset(Long targetUserId, Long householdId, Long adminId) {
        // Your own two-step sign-in is switched off only with your password and a code (Settings), never by this shortcut.
        if (targetUserId.equals(adminId)) {
            throw new BusinessRuleException("TWO_FACTOR_SELF_RESET", "To switch off your own two-step sign-in, use Settings (it needs your password and a code).");
        }
        User u = users.findById(targetUserId).filter(x -> x.getHouseholdId().equals(householdId)).orElseThrow(() -> new NotFoundException("User", targetUserId));
        clear(u);
        jdbc.update("update refresh_tokens set revoked_at = now() where user_id = :u and revoked_at is null", new MapSqlParameterSource("u", targetUserId));
        audit.record("USER", targetUserId, "TWO_FACTOR_RESET", null, null, null);
    }

    @Transactional
    public void setFamilyRequirement(Long householdId, Long adminId, boolean required) {
        User admin = user(adminId);
        if (required && !admin.isTwoFactorEnabled()) {
            throw new BusinessRuleException("TWO_FACTOR_ADMIN_FIRST", "Switch on two-step sign-in for yourself first, so you are not locked out.");
        }
        var h = households.findById(householdId).orElseThrow(() -> new NotFoundException("Household", householdId));
        h.setRequireTwoFactor(required);
        audit.record("HOUSEHOLD", householdId, required ? "REQUIRE_TWO_FACTOR" : "ALLOW_WITHOUT_TWO_FACTOR", null, null, null);
    }

    // ================================================================== sign-in

    /** After a correct password: a ticket the browser exchanges for a session with a code. Only its hash is kept. */
    @Transactional
    public String challenge(User u) {
        String raw = TokenHasher.newToken();
        jdbc.update("insert into login_challenges (user_id, token_hash, expires_at) values (:u, :h, :e)",
                new MapSqlParameterSource("u", u.getId()).addValue("h", TokenHasher.sha256(raw))
                        .addValue("e", java.sql.Timestamp.from(Instant.now().plus(CHALLENGE_TTL))));
        jdbc.update("delete from login_challenges where expires_at < now() - interval '1 day'", Map.of());
        return raw;
    }

    /**
     * Checks a code against a ticket. Returns the user when right. A wrong code uses one of the ticket's attempts and
     * counts as a failed sign-in (lockout after the usual number). Never says whether the ticket or the code was wrong.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public User verify(String rawChallenge, String code) {
        if (rawChallenge == null || rawChallenge.isBlank()) throw expired();
        var p = new MapSqlParameterSource("h", TokenHasher.sha256(rawChallenge));
        List<Object[]> rows = jdbc.query("select id, user_id, expires_at, attempts, used_at from login_challenges where token_hash = :h for update", p,
                (rs, n) -> new Object[]{rs.getLong(1), rs.getLong(2), rs.getTimestamp(3).toInstant(), rs.getInt(4), rs.getTimestamp(5)});
        if (rows.isEmpty()) throw expired();
        Object[] r = rows.getFirst();
        long id = (Long) r[0];
        if (r[4] != null || ((Instant) r[2]).isBefore(Instant.now()) || (Integer) r[3] >= CHALLENGE_ATTEMPTS) throw expired();
        User u = user((Long) r[1]);
        if (u.getLockedUntil() != null && u.getLockedUntil().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "Too many failed attempts. Try again later.");
        }
        if (!u.isEnabled() || !u.isTwoFactorEnabled()) throw expired();
        boolean ok = acceptCode(u, code) || useRecoveryCode(u, code);
        if (!ok) {
            jdbc.update("update login_challenges set attempts = attempts + 1 where id = :id", new MapSqlParameterSource("id", id));
            u.setFailedLogins(u.getFailedLogins() + 1);
            if (u.getFailedLogins() >= props.security().maxFailedLogins()) {
                u.setLockedUntil(Instant.now().plus(props.security().lockoutDuration()));
                u.setFailedLogins(0);
            }
            throw new ApiException(HttpStatus.UNAUTHORIZED, "TWO_FACTOR_CODE", "That code is not right.");
        }
        jdbc.update("update login_challenges set used_at = now() where id = :id", new MapSqlParameterSource("id", id));
        u.setFailedLogins(0);
        u.setLockedUntil(null);
        return u;
    }

    // ================================================================== internals

    private boolean acceptCode(User u, String code) {
        if (u.getTotpSecret() == null || code == null) return false;
        byte[] secret = crypto.decrypt(u.getTotpSecret(), storageKey(u));
        long step = Totp.matchingStep(secret, code, Totp.step(Instant.now().getEpochSecond()));
        if (step < 0) return false;
        if (u.getTotpLastStep() != null && step <= u.getTotpLastStep()) return false;       // already used
        u.setTotpLastStep(step);
        return true;
    }

    private boolean useRecoveryCode(User u, String code) {
        if (code == null) return false;
        String normal = code.toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (normal.length() != 12) return false;
        return jdbc.update("update user_recovery_codes set used_at = now() where user_id = :u and code_hash = :h and used_at is null",
                new MapSqlParameterSource("u", u.getId()).addValue("h", TokenHasher.sha256(normal))) == 1;
    }

    private List<String> newRecoveryCodes(Long userId) {
        jdbc.queryForObject("select id from users where id = :u for update", new MapSqlParameterSource("u", userId), Long.class);   // one set at a time
        jdbc.update("delete from user_recovery_codes where user_id = :u", new MapSqlParameterSource("u", userId));
        List<String> shown = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < 12; k++) sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            String c = sb.toString();
            jdbc.update("insert into user_recovery_codes (user_id, code_hash) values (:u, :h)",
                    new MapSqlParameterSource("u", userId).addValue("h", TokenHasher.sha256(c)));
            shown.add(c.substring(0, 4) + "-" + c.substring(4, 8) + "-" + c.substring(8));
        }
        return shown;
    }

    private int recoveryLeft(Long userId) {
        Integer n = jdbc.queryForObject("select count(*) from user_recovery_codes where user_id = :u and used_at is null",
                new MapSqlParameterSource("u", userId), Integer.class);
        return n == null ? 0 : n;
    }

    private void clear(User u) {
        u.setTotpSecret(null);
        u.setTotpEnabledAt(null);
        u.setTotpLastStep(null);
        jdbc.update("delete from user_recovery_codes where user_id = :u", new MapSqlParameterSource("u", u.getId()));
    }

    private void checkPassword(User u, String password) {
        if (password == null || !encoder.matches(password, u.getPasswordHash())) {
            throw new BusinessRuleException("WRONG_PASSWORD", "Your password is not right.");
        }
    }

    private void requireCrypto() {
        if (!crypto.isConfigured()) {
            throw new BusinessRuleException("TWO_FACTOR_NOT_CONFIGURED", "Two-step sign-in needs DOCUMENT_ENCRYPTION_KEY to be set on the server.");
        }
    }

    private User user(Long id) { return users.findById(id).orElseThrow(() -> new NotFoundException("User", id)); }

    private static String storageKey(User u) { return "totp:" + u.getId(); }

    private static ApiException expired() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "TWO_FACTOR_EXPIRED", "This sign-in has expired. Please enter your password again.");
    }
}
