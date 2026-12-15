package com.flowforge.auth;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

class AuthDtos {

    record Login(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 72) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password) {
        @Override
        public String toString() { return "Login[credentials redacted]"; }
    }

    record Refresh(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}")
                   @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String refreshToken) {
        @Override
        public String toString() { return "Refresh[credentials redacted]"; }
    }

    record ChangePassword(
            @NotBlank @Size(max = 72) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String currentPassword,
            @NotBlank @Size(min = 12, max = 72)
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String newPassword) {
        @Override
        public String toString() { return "ChangePassword[credentials redacted]"; }
    }

    record Tokens(String tokenType, String accessToken, Instant accessExpiresAt,
                  String refreshToken, Instant refreshExpiresAt) {
        @Override
        public String toString() { return "Tokens[credentials redacted]"; }
    }
}
