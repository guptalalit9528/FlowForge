package com.flowforge.auth;

import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
class TokenConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecretKey flowForgeSigningKey(AuthProperties properties) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(properties.signingKey());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("JWT signing key must be Base64.");
        }
        if (key.length < 32) {
            throw new IllegalStateException("JWT signing key must contain at least 32 bytes.");
        }
        if (properties.accessTtl().compareTo(Duration.ofSeconds(1)) < 0
                || properties.accessTtl().compareTo(Duration.ofHours(1)) > 0
                || properties.refreshTtl().compareTo(properties.accessTtl()) <= 0
                || properties.refreshTtl().compareTo(Duration.ofDays(30)) > 0) {
            throw new IllegalStateException("Invalid access or refresh token lifetimes.");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey key) {
        return NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey key, AuthProperties properties, Clock clock) {
        var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                timestamps, new JwtIssuerValidator(properties.issuer()), jwt -> {
                    boolean valid = jwt.getAudience() != null && jwt.getAudience().contains(properties.audience())
                            && jwt.getExpiresAt() != null && clock.instant().isBefore(jwt.getExpiresAt())
                            && jwt.getIssuedAt() != null && !jwt.getIssuedAt().isAfter(clock.instant())
                            && jwt.getIssuedAt().isBefore(jwt.getExpiresAt())
                            && isUuid(jwt.getSubject()) && isUuid(jwt.getId())
                            && isUuid(jwt.getClaims().get("sid"));
                    return valid ? OAuth2TokenValidatorResult.success()
                            : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
                }));
        return decoder;
    }

    private static boolean isUuid(Object value) {
        if (!(value instanceof String text) || text.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(text).toString().equals(text);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
