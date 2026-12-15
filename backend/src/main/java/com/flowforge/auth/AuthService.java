package com.flowforge.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.identity.IdentityService;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthService {

    @org.springframework.beans.factory.annotation.Value("${FLOWFORGE_REMEMBER_TTL:P30D}")
    private java.time.Duration rememberTtl;

    private final IdentityService identity;
    private final AuthSessions sessions;
    private final SecurityAudit audit;
    private final AuthProperties properties;
    private final JwtEncoder encoder;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    AuthService(IdentityService identity, AuthSessions sessions, SecurityAudit audit,
                AuthProperties properties, JwtEncoder encoder, Clock clock) {
        this.identity = identity;
        this.sessions = sessions;
        this.audit = audit;
        this.properties = properties;
        this.encoder = encoder;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = AuthRejected.class)
    public AuthDtos.Tokens login(AuthDtos.Login input) {
        return login(input,false);
    }

    @Transactional(noRollbackFor = AuthRejected.class)
    public AuthDtos.Tokens login(AuthDtos.Login input,boolean remember) {
        UUID user = identity.verifyAndLock(input.email(), input.password());
        if (user == null) {
            audit.record("LOGIN_FAILED", null, "AUTHENTICATION", null);
            throw new AuthRejected();
        }

        UUID session = UUID.randomUUID();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        if (remember && (rememberTtl.compareTo(properties.refreshTtl())<0 ||
                rememberTtl.compareTo(java.time.Duration.ofDays(90))>0)) throw new IllegalStateException("Invalid remember TTL");
        Instant expiry = now.plus(remember ? rememberTtl : properties.refreshTtl());
        sessions.insert(session, user, now, expiry);
        AuthDtos.Tokens result = issue(user, session, now, expiry);
        audit.record("LOGIN_SUCCEEDED", user, "AUTH_SESSION", session);
        return result;
    }

    @Transactional(noRollbackFor = AuthRejected.class)
    public AuthDtos.Tokens refresh(String refreshToken) {
        String hash = hash(refreshToken);
        UUID user = sessions.ownerOf(hash).orElseThrow(AuthRejected::new);
        // Serialize all session mutations for an account before re-reading token state.
        if (!identity.lockActive(user)) {
            throw new AuthRejected();
        }
        var state = sessions.refreshState(hash).orElseThrow(AuthRejected::new);
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        if (state.revoked() || !now.isBefore(state.expiry())) {
            throw new AuthRejected();
        }
        if (state.consumed()) {
            sessions.revoke(state.sessionId(), now);
            audit.record("REFRESH_REUSE_DETECTED", user, "AUTH_SESSION", state.sessionId());
            throw new AuthRejected();
        }
        sessions.consume(hash, now);
        return issue(user, state.sessionId(), now, state.expiry());
    }

    @Transactional
    public void logout(CurrentActor actor) {
        if (!identity.lockActive(actor.userId()) || !sessions.isActive(actor)) {
            throw new AuthRejected();
        }
        sessions.revoke(actor.sessionId(), clock.instant());
        audit.record("LOGOUT", actor.userId(), "AUTH_SESSION", actor.sessionId());
    }

    @Transactional
    public void endBrowser(String credential) {
        String hash = hash(credential);
        sessions.ownerOf(hash).filter(identity::lockActive).ifPresent(user ->
            sessions.refreshState(hash).filter(s -> !s.revoked()).ifPresent(s -> {
                sessions.revoke(s.sessionId(),clock.instant());
                audit.record("LOGOUT",user,"AUTH_SESSION",s.sessionId());
            }));
    }

    private AuthDtos.Tokens issue(UUID user, UUID session, Instant now, Instant sessionExpiry) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.insertCredential(hash(refresh), session, now);

        Instant accessExpiry = now.plus(properties.accessTtl());
        if (accessExpiry.isAfter(sessionExpiry)) {
            accessExpiry = sessionExpiry;
        }
        var claims = JwtClaimsSet.builder().issuer(properties.issuer()).audience(List.of(properties.audience()))
                .subject(user.toString()).id(UUID.randomUUID().toString()).issuedAt(now).expiresAt(accessExpiry)
                .claim("sid", session.toString()).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        String access = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new AuthDtos.Tokens("Bearer", access, accessExpiry, refresh, sessionExpiry);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable.", ex);
        }
    }
}
