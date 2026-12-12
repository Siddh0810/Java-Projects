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
            @NotBlank @Size(max = 150) String fullName) {}

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}

    public record ForgotPasswordRequest(@NotBlank @Email String email) {}

    public record ResetPasswordRequest(
            @NotBlank String token,
            @NotBlank @Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE) String newPassword) {}

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE) String newPassword) {}

    public record UpdateProfileRequest(@NotBlank @Size(max = 150) String fullName) {}

    public record UserView(Long id, String email, String fullName, Set<Role> roles, Long linkedMemberId, boolean enabled) {}

    /** The refresh token is never returned in the body; it is set as an HttpOnly cookie. */
    public record TokenResponse(String accessToken, String tokenType, long expiresIn, UserView user) {}

    public record RegistrationStatus(boolean registrationOpen, boolean bootstrapRequired) {}

    public record MessageResponse(String message) {}
}
