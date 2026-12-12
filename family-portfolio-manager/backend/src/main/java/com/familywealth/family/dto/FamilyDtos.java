package com.familywealth.family.dto;

import com.familywealth.family.entity.Relationship;
import jakarta.validation.constraints.*;

import java.time.LocalDate;
import java.util.Set;

public final class FamilyDtos {
    private FamilyDtos() {}

    public record FamilyMemberRequest(
            @NotBlank @Size(max = 150) String fullName,
            @NotNull Relationship relationship,
            @Past LocalDate dateOfBirth,
            @Email @Size(max = 254) String email,
            @Size(max = 30) @Pattern(regexp = "^[0-9+()\\-\\s]*$", message = "Invalid phone number") String phone,
            @Pattern(regexp = "^([A-Z0-9]{4})?$", message = "Only the last 4 characters of PAN may be stored") String panLast4,
            @Size(max = 2000) String notes) {}

    public record FamilyMemberView(Long id, String fullName, Relationship relationship, LocalDate dateOfBirth,
                                   String email, String phone, String panLast4, String notes, boolean canEdit) {}

    public record FamilyGroupRequest(@NotBlank @Size(max = 100) String name, @Size(max = 500) String description,
                                     @NotEmpty Set<Long> memberIds) {}

    public record FamilyGroupView(Long id, String name, String description, Set<Long> memberIds) {}
}
