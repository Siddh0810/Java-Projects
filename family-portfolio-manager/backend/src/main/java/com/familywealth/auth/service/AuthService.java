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
    private final String dummyHash;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordResetTokenRepository resetTokens,
                       LoginHistoryRepository loginHistory, PasswordEncoder encoder, JwtService jwt, AppProperties props,
                       MailGateway mail, AuditService audit, Environment env) {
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
        this.dummyHash = encoder.encode("timing-equalisation-dummy");
    }

    /** Access token + raw refresh token (the controller puts the latter in a cookie). */
    public record IssuedTokens(TokenResponse response, String refreshToken) {}

    public RegistrationStatus registrationStatus() {
        boolean bootstrap = users.count() == 0;
        boolean open = bootstrap || props.security().registrationMode() == AppProperties.RegistrationMode.OPEN;
        return new RegistrationStatus(open, bootstrap);
    }

    @Transactional
    public UserView register(RegisterRequest req) {
        boolean firstUser = users.count() == 0;
        if (!firstUser && props.security().registrationMode() != AppProperties.RegistrationMode.OPEN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REGISTRATION_CLOSED",
                    "Self-registration is disabled. Ask the family administrator to create your account.");
        }
        if (users.existsByEmailIgnoreCase(req.email())) {
            throw new ConflictException("EMAIL_IN_USE", "An account with this email already exists");
        }
        User u = new User();
        u.setEmail(req.email().trim().toLowerCase());
        u.setFullName(req.fullName().trim());
        u.setPasswordHash(encoder.encode(req.password()));
        // The first account bootstraps the household as ADMIN. Later self-registered users have no
        // data access until an admin grants per-member permissions.
        u.setRoles(firstUser ? EnumSet.of(Role.ADMIN) : EnumSet.of(Role.FAMILY_MEMBER));
        users.save(u);
        audit.record("USER", u.getId(), "REGISTER", null, view(u), firstUser ? "bootstrap admin" : null);
        return view(u);
    }

    @Transactional(noRollbackFor = BadCredentialsException.class)
    public IssuedTokens login(LoginRequest req, String ip, String userAgent) {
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
        u.setFailedLogins(0);
        u.setLockedUntil(null);
        loginHistory.save(new LoginHistory(u.getId(), u.getEmail(), true, null, ip, userAgent));
        return issue(u, UUID.randomUUID(), ip, userAgent);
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
        User u = users.findById(token.getUserId()).filter(User::isEnabled).orElseThrow(this::invalidRefresh);
        IssuedTokens issued = issue(u, token.getFamilyId(), ip, userAgent);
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
            boolean sent = mail.send(u.getEmail(), "Reset your Family Wealth Manager password",
                    "A password reset was requested for your account.\n\nOpen this link within "
                            + props.security().passwordResetTtl().toMinutes() + " minutes to choose a new password:\n" + link
                            + "\n\nIf you did not request this, you can ignore this email.");
            if (!sent && env.acceptsProfiles(Profiles.of("dev"))) {
                log.warn("[DEV ONLY] SMTP not configured; password reset link for {}: {}", u.getEmail(), link);
            }
        });
    }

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
        return view(users.findById(userId).orElseThrow());
    }

    private void setPassword(User u, String raw) {
        u.setPasswordHash(encoder.encode(raw));
        u.setPasswordChangedAt(Instant.now());
        refreshTokens.revokeAllForUser(u.getId());
    }

    private IssuedTokens issue(User u, UUID family, String ip, String userAgent) {
        String raw = TokenHasher.newToken();
        refreshTokens.save(new RefreshToken(u.getId(), TokenHasher.sha256(raw), family,
                Instant.now().plus(props.security().refreshTokenTtl()), userAgent, ip));
        var resp = new TokenResponse(jwt.issueAccessToken(u), "Bearer", jwt.accessTokenTtlSeconds(), view(u));
        return new IssuedTokens(resp, raw);
    }

    private ApiException invalidRefresh() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Session expired. Please log in again.");
    }

    public static UserView view(User u) {
        return new UserView(u.getId(), u.getEmail(), u.getFullName(), u.getRoles(), u.getLinkedMemberId(), u.isEnabled());
    }
}
