package com.flowforge.auth;

import java.time.Duration;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("flowforge.auth")
public record AuthProperties(
        @NotBlank String signingKey,
        @NotBlank String issuer,
        @NotBlank String audience,
        @NotNull Duration accessTtl,
        @NotNull Duration refreshTtl,
        List<String> allowedOrigins) {

    @Override
    public String toString() {
        return "AuthProperties[credentials redacted]";
    }
}
