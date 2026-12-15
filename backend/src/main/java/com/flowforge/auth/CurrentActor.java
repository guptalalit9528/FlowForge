package com.flowforge.auth;

import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

public record CurrentActor(UUID userId, UUID sessionId) {

    public static CurrentActor from(Jwt jwt) {
        return new CurrentActor(UUID.fromString(jwt.getSubject()), UUID.fromString(jwt.getClaimAsString("sid")));
    }
}
