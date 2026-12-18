package com.familywealth.auth.dto;

import com.familywealth.auth.entity.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

public final class AuthDtos {
    private AuthDtos() {}

    /** At least 10 chars with upper, lower, digit. */
    public static final String PASSWORD_RULE = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).{10,128}$";
    public static final String PASSWORD_MESSAGE = "Password must be 10-128 characters and include upper-case, lower-case and a digit";

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE) String password,
            @NotBlank @Size(max = 150) String fullName,
            /** Name of the new family space (e.g. "Shah family"); defaults to "My Family". */
            @Size(max = 100) String householdName,
            /** The token from an invite link, needed unless sign-up is open. */
            @Size(max = 200) String inviteToken,
            /** The person accepted the terms and privacy notice. */
            Boolean acceptTerms) {
        public RegisterRequest { email = email == null ? null : email.strip(); }
    }

    /** Phone keyboards often add a space after an e-mail address; it is removed before validation. */
    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {
        public LoginRequest { email = email == null ? null : email.strip(); }
    }

    public record ForgotPasswordRequest(@NotBlank @Email String email) {
        public ForgotPasswordRequest { email = email == null ? null : email.strip(); }
    }

    public record ResetPasswordRequest(
            @NotBlank String token,
            @NotBlank @Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE) String newPassword) {}

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE) String newPassword) {}

    public record UpdateProfileRequest(@NotBlank @Size(max = 150) String fullName) {}

    public record UserView(Long id, String email, String fullName, Set<Role> roles, Long linkedMemberId, boolean enabled,
                           /** Signs in with a code from an authenticator app as well as the password. */ boolean twoFactorEnabled,
                           /** The family requires two-step sign-in (so until it is on, only setting it up is allowed). */ boolean twoFactorRequired,
                           /** Has finished or skipped the first-time tour. */ boolean tourCompleted) {}

    public record TourRequest(boolean completed) {}

    /** Password was right; a code is needed. The challenge is exchanged for a session at /auth/login/verify. */
    public record TwoFactorChallenge(boolean twoFactorRequired, String challenge, long expiresIn) {}

    public record VerifyCodeRequest(@NotBlank @Size(max = 200) String challenge, @NotBlank @Size(max = 20) String code) {}

    /** The refresh token is never returned in the body; it is set as an HttpOnly cookie. */
    public record TokenResponse(String accessToken, String tokenType, long expiresIn, UserView user,
                                /** Seconds without activity before the app signs the user out. */ long sessionIdleSeconds,
                                /** When this sign-in ends however active the user is. */ java.time.Instant sessionExpiresAt) {}

    public record RegistrationStatus(boolean registrationOpen, boolean bootstrapRequired, boolean inviteRequired) {}

    public record MessageResponse(String message) {}
}
