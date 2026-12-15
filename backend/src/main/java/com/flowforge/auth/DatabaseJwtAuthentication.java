package com.flowforge.auth;

import java.util.Objects;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class DatabaseJwtAuthentication implements Converter<Jwt, AbstractAuthenticationToken> {

    private final AuthSessions sessions;

    public DatabaseJwtAuthentication(AuthSessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        var roleRows = sessions.activeRoleRows(CurrentActor.from(jwt));
        if (roleRows.isEmpty()) {
            throw new InvalidBearerTokenException("Session unavailable");
        }
        var authorities = roleRows.stream().filter(Objects::nonNull)
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
        return new JwtAuthenticationToken(jwt, authorities);
    }
}
