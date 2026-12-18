package com.familywealth.auth.service;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.dto.AuthDtos.*;
import com.familywealth.auth.entity.*;
import com.familywealth.auth.repository.*;
import com.familywealth.common.exception.ApiException;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.config.AppProperties;
import com.familywealth.notification.MailGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String GENERIC_LOGIN_ERROR = "Invalid email or password";

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordResetTokenRepository resetTokens;
    private final LoginHistoryRepository loginHistory;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AppProperties props;
    private final MailGateway mail;
    private final AuditService audit;
    private final Environment env;
    private final com.familywealth.household.HouseholdService households;
    private final com.familywealth.household.PlatformSettings platformSettings;
    private final String dummyHash;
    private final com.familywealth.auth.twofactor.TwoFactorService twoFactor;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordResetTokenRepository resetTokens,
                       LoginHistoryRepository loginHistory, PasswordEncoder encoder, JwtService jwt, AppProperties props,
                       MailGateway mail, AuditService audit, Environment env,
                       com.familywealth.household.HouseholdService households, com.familywealth.household.PlatformSettings platformSettings,
                       com.familywealth.auth.twofactor.TwoFactorService twoFactor) {
        this.twoFactor = twoFactor;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.resetTokens = resetTokens;
        this.loginHistory = loginHistory;
        this.encoder = encoder;
        this.jwt = jwt;
        this.props = props;
        this.mail = mail;
        this.audit = audit;
        this.env = env;
        this.households = households;
        this.platformSettings = platformSettings;
        this.dummyHash = encoder.encode("timing-equalisation-dummy");
    }

    /** Access token + raw refresh token (the controller puts the latter in a cookie). */
    public record IssuedTokens(TokenResponse response, String refreshToken) {}

    /** Either a session, or (two-step sign-in) a challenge to answer with a code. */
    public record LoginOutcome(IssuedTokens tokens, String challenge) {}

    public RegistrationStatus registrationStatus() {
        boolean bootstrap = users.count() == 0;
        boolean open = bootstrap || platformSettings.signupMode() == AppProperties.RegistrationMode.OPEN;
        return new RegistrationStatus(open, bootstrap, !open);
    }

    public com.familywealth.household.HouseholdDtos.InviteCheck inviteCheck(String token) { return households.check(token); }

    @Transactional
    public UserView register(RegisterRequest req) {
        households.serializeSignups();
        boolean firstUser = users.count() == 0;
        // An invite works whatever the sign-up setting; without one, only the very first account or open sign-up.
        var invite = households.lockUsableInvite(req.inviteToken());
        if (req.inviteToken() != null && !req.inviteToken().isBlank() && invite.isEmpty()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "INVITE_INVALID", "This invite link is not valid any more (used, expired or withdrawn). Ask for a new one.");
        }
        if (!firstUser && invite.isEmpty() && platformSettings.signupMode() != AppProperties.RegistrationMode.OPEN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REGISTRATION_CLOSED",
                    "Sign-up needs an invite link. If you belong to a family already using the app, ask its administrator to add you.");
        }
        if (!Boolean.TRUE.equals(req.acceptTerms())) {
            throw new BusinessRuleException("TERMS_REQUIRED", "Please accept the terms and privacy notice to create your family space");
        }
        if (users.existsByEmailIgnoreCase(req.email())) {
            throw new ConflictException("EMAIL_IN_USE", "An account with this email already exists");
        }
        // Every sign-up creates a new, private family space with this person as its administrator.
        var household = households.create(req.householdName(), Instant.now());
        invite.ifPresent(i -> i.use(household.getId()));
        User u = new User();
        u.setEmail(req.email().trim().toLowerCase());
        u.setFullName(req.fullName().trim());
        u.setPasswordHash(encoder.encode(req.password()));
        // The first account ever also runs the installation (prices, invites, health) as PLATFORM_ADMIN.
        u.setRoles(firstUser ? EnumSet.of(Role.ADMIN, Role.PLATFORM_ADMIN) : EnumSet.of(Role.ADMIN));
        u.setHouseholdId(household.getId());
        users.save(u);
        audit.recordFor(household.getId(), u.getId(), "USER", u.getId(), "REGISTER", view(u));
        audit.recordFor(household.getId(), u.getId(), "HOUSEHOLD", household.getId(), "CREATE",
                java.util.Map.of("name", household.getName(), "via", firstUser ? "first account" : invite.isPresent() ? "invite" : "open sign-up"));
        return view(u);
    }

    @Transactional(noRollbackFor = BadCredentialsException.class)
    public LoginOutcome login(LoginRequest req, String ip, String userAgent) {
        User u = users.findByEmailIgnoreCase(req.email().trim()).orElse(null);
        if (u == null) {
            // Spend comparable time to avoid user enumeration through timing.
            encoder.matches(req.password(), dummyHash);
            loginHistory.save(new LoginHistory(null, req.email(), false, "UNKNOWN_USER", ip, userAgent));
            throw new BadCredentialsException(GENERIC_LOGIN_ERROR);
        }
        if (u.getLockedUntil() != null && u.getLockedUntil().isAfter(Instant.now())) {
            loginHistory.save(new LoginHistory(u.getId(), u.getEmail(), false, "LOCKED", ip, userAgent));
            throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "Too many failed attempts. Try again later.");
        }
        if (!encoder.matches(req.password(), u.getPasswordHash())) {
            u.setFailedLogins(u.getFailedLogins() + 1);
            if (u.getFailedLogins() >= props.security().maxFailedLogins()) {
                u.setLockedUntil(Instant.now().plus(props.security().lockoutDuration()));
                u.setFailedLogins(0);
            }
            loginHistory.save(new LoginHistory(u.getId(), u.getEmail(), false, "BAD_PASSWORD", ip, userAgent));
            throw new BadCredentialsException(GENERIC_LOGIN_ERROR);
        }
        if (!u.isEnabled()) {
            loginHistory.save(new LoginHistory(u.getId(), u.getEmail(), false, "DISABLED", ip, userAgent));
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "This account is disabled");
        }
        if (u.isTwoFactorEnabled()) {
            // The failed-attempt count is NOT reset here: with the password known, wrong codes must still lead to a lockout.
            loginHistory.save(new LoginHistory(u.getId(), u.getEmail(), false, "AWAITING_CODE", ip, userAgent));
            return new LoginOutcome(null, twoFactor.challenge(u));
        }
        u.setFailedLogins(0);
        u.setLockedUntil(null);
        loginHistory.save(new LoginHistory(u.getId(), u.getEmail(), true, null, ip, userAgent));
        return new LoginOutcome(issue(u, UUID.randomUUID(), Instant.now(), ip, userAgent), null);
    }

    /** Second step: a code from the authenticator app (or a recovery code) for the challenge from {@link #login}. */
    @Transactional(noRollbackFor = ApiException.class)
    public IssuedTokens verifyCode(VerifyCodeRequest req, String ip, String userAgent) {
        User u;
        try {
            u = twoFactor.verify(req.challenge(), req.code());
        } catch (ApiException e) {
            loginHistory.save(new LoginHistory(null, "(code step)", false, e.getCode(), ip, userAgent));
            throw e;
        }
        loginHistory.save(new LoginHistory(u.getId(), u.getEmail(), true, null, ip, userAgent));
        return issue(u, UUID.randomUUID(), Instant.now(), ip, userAgent);
    }

    /**
     * Rotates the refresh token. Presenting an already-rotated token indicates theft: the whole
     * token family is revoked and the user must log in again.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public IssuedTokens refresh(String rawRefreshToken, String ip, String userAgent) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) throw invalidRefresh();
        RefreshToken token = refreshTokens.findByTokenHash(TokenHasher.sha256(rawRefreshToken)).orElseThrow(this::invalidRefresh);
        if (token.getRevokedAt() != null) {
            refreshTokens.revokeFamily(token.getFamilyId());
            log.warn("Refresh token reuse detected for user {}; token family revoked", token.getUserId());
            throw invalidRefresh();
        }
        if (!token.isActive()) throw invalidRefresh();
        Instant now = Instant.now();
        // The whole sign-in has a maximum age: after it, the password is needed again however active the user was.
        if (now.isAfter(token.getSessionStartedAt().plus(props.security().maxAge()))) {
            token.revoke(null);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_EXPIRED", "Your sign-in has expired. Please sign in again.");
        }
        // An active app renews well within the idle limit; a renewal after it means nobody used the app meanwhile.
        if (now.isAfter(token.getCreatedAt().plus(props.security().idleTimeout()))) {
            token.revoke(null);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_IDLE", "You were signed out after a period of inactivity. Please sign in again.");
        }
        User u = users.findById(token.getUserId()).filter(User::isEnabled).orElseThrow(this::invalidRefresh);
        IssuedTokens issued = issue(u, token.getFamilyId(), token.getSessionStartedAt(), ip, userAgent);
        token.revoke(TokenHasher.sha256(issued.refreshToken()));
        return issued;
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null) return;
        refreshTokens.findByTokenHash(TokenHasher.sha256(rawRefreshToken))
                .ifPresent(t -> refreshTokens.revokeFamily(t.getFamilyId()));
    }

    /** Always succeeds from the caller's perspective to avoid revealing which emails exist. */
    @Transactional
    public void forgotPassword(ForgotPasswordRequest req) {
        users.findByEmailIgnoreCase(req.email().trim()).filter(User::isEnabled).ifPresent(u -> {
            String raw = TokenHasher.newToken();
            resetTokens.save(new PasswordResetToken(u.getId(), TokenHasher.sha256(raw),
                    Instant.now().plus(props.security().passwordResetTtl())));
            String link = props.frontendUrl() + "/reset-password?token=" + raw;
            String to = u.getEmail();
            boolean dev = env.acceptsProfiles(Profiles.of("dev")) && !env.acceptsProfiles(Profiles.of("prod"));
            // Sent in the background once the token is saved: a reply that waited for the mail server would take
            // seconds longer for real accounts, which would tell an attacker which emails exist.
            Runnable send = () -> {
                boolean sent = mail.send(to, "Reset your Family Wealth Manager password",
                        "A password reset was requested for your account.\n\nOpen this link within "
                                + props.security().passwordResetTtl().toMinutes() + " minutes to choose a new password:\n" + link
                                + "\n\nIf you did not request this, you can ignore this email.");
                if (!sent && dev) log.warn("[DEV ONLY] SMTP not configured; password reset link for {}: {}", to, link);
            };
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override public void afterCommit() { MAIL_SENDER.execute(send); }
                        });
            } else {
                MAIL_SENDER.execute(send);
            }
        });
    }

    /** One background thread for reset emails; a daemon so it never keeps the app from stopping. */
    private static final java.util.concurrent.Executor MAIL_SENDER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "reset-mail");
        t.setDaemon(true);
        return t;
    });

    @Transactional
    public void resetPassword(ResetPasswordRequest req) {
        PasswordResetToken t = resetTokens.findByTokenHash(TokenHasher.sha256(req.token()))
                .filter(PasswordResetToken::isUsable)
                .orElseThrow(() -> new BusinessRuleException("INVALID_RESET_TOKEN", "This reset link is invalid or has expired"));
        User u = users.findById(t.getUserId()).orElseThrow(() -> new BusinessRuleException("INVALID_RESET_TOKEN", "Invalid reset link"));
        setPassword(u, req.newPassword());
        t.markUsed();
        audit.record("USER", u.getId(), "PASSWORD_RESET", null, null, null);
    }

    @Transactional
    public void changePassword(Long userId, ChangePasswordRequest req) {
        User u = users.findById(userId).orElseThrow();
        if (!encoder.matches(req.currentPassword(), u.getPasswordHash())) {
            throw new BusinessRuleException("WRONG_PASSWORD", "Current password is incorrect");
        }
        if (encoder.matches(req.newPassword(), u.getPasswordHash())) {
            throw new BusinessRuleException("SAME_PASSWORD", "Choose a password different from the current one");
        }
        setPassword(u, req.newPassword());
        audit.record("USER", u.getId(), "PASSWORD_CHANGE", null, null, null);
    }

    @Transactional
    public UserView updateProfile(Long userId, UpdateProfileRequest req) {
        User u = users.findById(userId).orElseThrow();
        u.setFullName(req.fullName().trim());
        return view(u);
    }

    @Transactional(readOnly = true)
    public UserView me(Long userId) {
        return viewFor(users.findById(userId).orElseThrow());
    }

    /** The user as the app needs it at sign-in: including whether the family requires two-step sign-in. */
    public UserView viewFor(User u) {
        return new UserView(u.getId(), u.getEmail(), u.getFullName(), u.getRoles(), u.getLinkedMemberId(), u.isEnabled(),
                u.isTwoFactorEnabled(), twoFactor.requiredFor(u), u.getTourCompletedAt() != null);
    }

    /** Finished or skipped the first-time tour (or asked to see it again). */
    @Transactional
    public UserView setTour(Long userId, boolean completed) {
        User u = users.findById(userId).orElseThrow();
        u.setTourCompletedAt(completed ? Instant.now() : null);
        return viewFor(u);
    }

    private void setPassword(User u, String raw) {
        u.setPasswordHash(encoder.encode(raw));
        u.setPasswordChangedAt(Instant.now());
        refreshTokens.revokeAllForUser(u.getId());
    }

    private IssuedTokens issue(User u, UUID family, Instant sessionStartedAt, String ip, String userAgent) {
        String raw = TokenHasher.newToken();
        Instant sessionEnds = sessionStartedAt.plus(props.security().maxAge());
        Instant expires = Instant.now().plus(props.security().refreshTokenTtl());
        if (expires.isAfter(sessionEnds)) expires = sessionEnds;
        refreshTokens.save(new RefreshToken(u.getId(), TokenHasher.sha256(raw), family, expires, userAgent, ip, sessionStartedAt));
        var resp = new TokenResponse(jwt.issueAccessToken(u), "Bearer", jwt.accessTokenTtlSeconds(), viewFor(u),
                props.security().idleTimeout().toSeconds(), sessionEnds);
        return new IssuedTokens(resp, raw);
    }

    private ApiException invalidRefresh() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Session expired. Please log in again.");
    }

    public static UserView view(User u) {
        return new UserView(u.getId(), u.getEmail(), u.getFullName(), u.getRoles(), u.getLinkedMemberId(), u.isEnabled(), u.isTwoFactorEnabled(), false,
                u.getTourCompletedAt() != null);
    }
}
