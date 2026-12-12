package com.familywealth.auth.dto;

import com.familywealth.auth.entity.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;
import java.util.Set;

public final class UserAdminDtos {
    private UserAdminDtos() {}

    public record CreateUserRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(max = 150) String fullName,
            @NotBlank @Pattern(regexp = AuthDtos.PASSWORD_RULE, message = AuthDtos.PASSWORD_MESSAGE) String temporaryPassword,
            @NotEmpty Set<Role> roles,
            Long linkedMemberId) {}

    public record UpdateUserRequest(@NotEmpty Set<Role> roles, boolean enabled, Long linkedMemberId) {}

    public record MemberPermission(@NotNull Long familyMemberId, boolean canView, boolean canEdit) {}

    public record PermissionsRequest(@NotNull @Valid List<MemberPermission> permissions) {}
}
