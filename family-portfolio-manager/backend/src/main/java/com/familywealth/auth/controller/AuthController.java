package com.familywealth.auth.controller;

import com.familywealth.auth.dto.AuthDtos.*;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.auth.service.AuthService;
import com.familywealth.config.AppProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    static final String REFRESH_COOKIE = "fw_refresh";
    private final AuthService auth;
    private final AppProperties props;

    public AuthController(AuthService auth, AppProperties props) {
        this.auth = auth;
        this.props = props;
    }

    @GetMapping("/registration-status")
    public RegistrationStatus registrationStatus() {
        return auth.registrationStatus();
    }

    /** Whether an invite link can still be used (the join page checks before showing the form). */
    @PostMapping("/invite-check")
    public com.familywealth.household.HouseholdDtos.InviteCheck inviteCheck(@Valid @RequestBody com.familywealth.household.HouseholdDtos.InviteCheckRequest req) {
        return auth.inviteCheck(req.token());
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserView register(@Valid @RequestBody RegisterRequest req) {
        return auth.register(req);
    }

    /** A session (TokenResponse), or for two-step sign-in a {@link TwoFactorChallenge} to answer at /login/verify. */
    @PostMapping("/login")
    public Object login(@Valid @RequestBody LoginRequest req, HttpServletRequest http, HttpServletResponse res) {
        var outcome = auth.login(req, http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
        if (outcome.challenge() != null) {
            return new TwoFactorChallenge(true, outcome.challenge(), com.familywealth.auth.twofactor.TwoFactorService.CHALLENGE_SECONDS);
        }
        setRefreshCookie(res, outcome.tokens().refreshToken(), untilSessionEnds(outcome.tokens()));
        return outcome.tokens().response();
    }

    @PostMapping("/login/verify")
    public TokenResponse verify(@Valid @RequestBody VerifyCodeRequest req, HttpServletRequest http, HttpServletResponse res) {
        var issued = auth.verifyCode(req, http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
        setRefreshCookie(res, issued.refreshToken(), untilSessionEnds(issued));
        return issued.response();
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
                                 HttpServletRequest http, HttpServletResponse res) {
        var issued = auth.refresh(refreshToken, http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
        setRefreshCookie(res, issued.refreshToken(), untilSessionEnds(issued));
        return issued.response();
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken, HttpServletResponse res) {
        auth.logout(refreshToken);
        setRefreshCookie(res, "", Duration.ZERO);
    }

    @PostMapping("/forgot-password")
    public MessageResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest req) {
        auth.forgotPassword(req);
        return new MessageResponse("If an account exists for that email, a reset link has been sent.");
    }

    @PostMapping("/reset-password")
    public MessageResponse resetPassword(@Valid @RequestBody ResetPasswordRequest req) {
        auth.resetPassword(req);
        return new MessageResponse("Password updated. Please log in.");
    }

    @PostMapping("/change-password")
    public MessageResponse changePassword(@Valid @RequestBody ChangePasswordRequest req, HttpServletResponse res) {
        auth.changePassword(CurrentUser.get().userId(), req);
        setRefreshCookie(res, "", Duration.ZERO);
        return new MessageResponse("Password changed. Please log in again on your other devices.");
    }

    @GetMapping("/me")
    public UserView me() {
        return auth.me(CurrentUser.get().userId());
    }

    @PutMapping("/me/tour")
    public UserView tour(@RequestBody TourRequest req) {
        return auth.setTour(CurrentUser.get().userId(), req.completed());
    }

    @PutMapping("/me")
    public UserView updateMe(@Valid @RequestBody UpdateProfileRequest req) {
        return auth.updateProfile(CurrentUser.get().userId(), req);
    }

    /** The refresh cookie lasts as long as the token behind it: never past the session's maximum age. */
    private Duration untilSessionEnds(AuthService.IssuedTokens issued) {
        Duration left = Duration.between(java.time.Instant.now(), issued.response().sessionExpiresAt());
        Duration ttl = props.security().refreshTokenTtl();
        return left.compareTo(ttl) < 0 ? (left.isNegative() ? Duration.ZERO : left) : ttl;
    }

    private void setRefreshCookie(HttpServletResponse res, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(props.security().refreshCookieSecure())
                .sameSite("Strict")
                .path("/api/v1/auth")
                .maxAge(maxAge)
                .build();
        res.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
