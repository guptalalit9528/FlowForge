package com.flowforge.identity;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class IdentityDtos {

    private IdentityDtos() {
    }

    public record User(UUID id, String email, String displayName, boolean enabled, Instant createdAt,
                       List<RoleCode> roles, String firstName, String lastName, Instant verifiedAt, String status, DepartmentService.Option department, DepartmentService.Option requestedDepartment) {

        static User from(AppUser user) {
            return new User(user.id(), user.email(), user.displayName(), user.enabled(), user.createdAt(),
                    user.roleCodes().stream().sorted().toList(), null, null, null, user.enabled() ? "ACTIVE" : "DISABLED",null,null);
        }
    }

    public record UserPage(List<User> users, int page, int size, long totalElements, int totalPages) {
    }

    public record CreateUser(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 160) String displayName,
            @NotBlank @Size(min = 12, max = 72) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password,
            @NotNull @Size(max = 8) Set<@NotNull RoleCode> roles) {

        public CreateUser {
            email = email == null ? null : normalizeEmail(email);
            displayName = displayName == null ? null : displayName.strip();
        }

        @Override
        public String toString() { return "CreateUser[credentials redacted]"; }
    }

    public record ChangeRoles(@NotNull @Size(max = 8) Set<@NotNull RoleCode> roles) {
    }

    public record ChangeStatus(@NotNull Boolean enabled) {
    }

    static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
