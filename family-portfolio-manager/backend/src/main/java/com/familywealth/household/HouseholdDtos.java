package com.familywealth.household;

import com.familywealth.config.AppProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public final class HouseholdDtos {
    private HouseholdDtos() {}

    /** What a family sees about its own space. */
    public record HouseholdView(Long id, String name, Instant createdAt, long members, long users) {}

    public record RenameRequest(@NotBlank @Size(max = 100) String name) {}

    /** What the platform administrator sees about a family: no financial data at all. */
    public record HouseholdSummary(Long id, String name, Instant createdAt, long members, long users, Instant lastSignIn) {}

    public record InviteView(Long id, String note, Instant createdAt, Instant expiresAt, Instant usedAt, Long householdId,
                             Instant revokedAt, String status) {}

    /** The raw token is returned exactly once, when the invite is created. */
    public record CreatedInvite(InviteView invite, String token, String link) {}

    public record CreateInviteRequest(@Size(max = 200) String note, Integer validDays) {}

    public record InviteCheckRequest(@NotBlank @Size(max = 200) String token) {}

    public record InviteCheck(boolean valid, Instant expiresAt) {}

    public record SignupSetting(AppProperties.RegistrationMode mode, boolean fromEnvironment) {}

    public record SignupSettingRequest(@NotNull AppProperties.RegistrationMode mode) {}
}
