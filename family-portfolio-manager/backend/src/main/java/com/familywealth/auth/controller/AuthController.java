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

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserView register(@Valid @RequestBody RegisterRequest req) {
        return auth.register(req);
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest req, HttpServletRequest http, HttpServletResponse res) {
        var issued = auth.login(req, http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
        setRefreshCookie(res, issued.refreshToken(), props.security().refreshTokenTtl());
        return issued.response();
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
                                 HttpServletRequest http, HttpServletResponse res) {
        var issued = auth.refresh(refreshToken, http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
        setRefreshCookie(res, issued.refreshToken(), props.security().refreshTokenTtl());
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

    @PutMapping("/me")
    public UserView updateMe(@Valid @RequestBody UpdateProfileRequest req) {
        return auth.updateProfile(CurrentUser.get().userId(), req);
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
