package com.flowforge.auth;

import java.time.*;
import java.util.*;
import com.flowforge.audit.SecurityAudit;
import com.flowforge.common.web.ApiFailure;
import com.flowforge.identity.IdentityService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class BrowserSessions {
    private final AuthService auth;
    private final LoginRateLimiter attempts;
    private final JdbcTemplate db;
    private final IdentityService identity;
    private final AuthSessions sessions;
    private final SecurityAudit audit;
    private final boolean secure;

    BrowserSessions(AuthService auth,LoginRateLimiter attempts,JdbcTemplate db,IdentityService identity,
            AuthSessions sessions,SecurityAudit audit,Environment env,
            @Value("${FLOWFORGE_COOKIE_SECURE:true}") boolean secure) {
        this.auth=auth;
        this.attempts=attempts;
        this.db=db;
        this.identity=identity;
        this.sessions=sessions;
        this.audit=audit;
        if (!secure && !env.matchesProfiles("demo","local")) throw new IllegalStateException("HTTPS cookies required");
        this.secure=secure;
    }

    private void csrf(HttpServletRequest request) {
        String site=request.getHeader("Sec-Fetch-Site");
        if (!"1".equals(request.getHeader("X-FlowForge-Browser")) || (site!=null && !site.equals("same-origin")))
            throw new ApiFailure(HttpStatus.FORBIDDEN,"ORIGIN_DENIED","Use the same-origin browser client.");
    }

    private String cookie(String value,long age) {
        return ResponseCookie.from("ff_refresh",value).httpOnly(true).sameSite("Strict").secure(secure)
                .path("/api/v1/auth/browser").maxAge(age).build().toString();
    }

    private ResponseEntity<?> access(AuthDtos.Tokens tokens,boolean remember) {
        long age=remember ? Math.max(0,Duration.between(Instant.now(),tokens.refreshExpiresAt()).toSeconds()) : -1;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE,cookie((remember?"p.":"s.")+tokens.refreshToken(),age))
                .body(Map.of("accessToken",tokens.accessToken()));
    }

    @PostMapping("/auth/browser/login")
    ResponseEntity<?> login(@Valid @RequestBody AuthDtos.Login body,HttpServletRequest req,
            @RequestParam(defaultValue="false") boolean remember) {
        csrf(req);
        if (!attempts.allow(req.getRemoteAddr()))
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS,"LOGIN_RATE_LIMITED","Try again in a minute.");
        return access(auth.login(body,remember),remember);
    }

    @PostMapping("/auth/browser/refresh")
    ResponseEntity<?> refresh(@CookieValue(name="ff_refresh",defaultValue="") String value,HttpServletRequest req,HttpServletResponse res) {
        csrf(req);
        if (value.isEmpty()) return ResponseEntity.noContent().build();
        if (!value.matches("[ps]\\.[A-Za-z0-9_-]{43}")) throw new AuthRejected();
        try {
            return access(auth.refresh(value.substring(2)),value.startsWith("p."));
        } catch (AuthRejected revoked) {
            res.addHeader(HttpHeaders.SET_COOKIE,cookie("",0));
            throw revoked;
        }
    }

    @PostMapping("/auth/browser/logout")
    ResponseEntity<Void> logout(@CookieValue(name="ff_refresh",defaultValue="") String value,HttpServletRequest req) {
        csrf(req);
        if (value.length()==45) auth.endBrowser(value.substring(2));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE,cookie("",0)).build();
    }

    record Device(UUID id,Instant createdAt,Instant expiresAt,boolean current) {}

    @GetMapping("/auth/sessions")
    List<Device> devices(@AuthenticationPrincipal Jwt jwt) {
        CurrentActor actor=CurrentActor.from(jwt);
        return db.query("""
                SELECT id,created_at,expires_at FROM flowforge.auth_session
                WHERE user_id=? AND revoked_at IS NULL AND expires_at>clock_timestamp() ORDER BY created_at DESC
                """,(rs,n)->new Device(rs.getObject(1,UUID.class),rs.getTimestamp(2).toInstant(),
                rs.getTimestamp(3).toInstant(),actor.sessionId().equals(rs.getObject(1))),actor.userId());
    }

    @DeleteMapping("/auth/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void revoke(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {
        CurrentActor actor=CurrentActor.from(jwt);
        if (!identity.lockActive(actor.userId()) || !sessions.isActive(actor)) throw new AuthRejected();
        if (db.update("""
                UPDATE flowforge.auth_session SET revoked_at=clock_timestamp()
                WHERE id=? AND user_id=? AND revoked_at IS NULL
                """,id,actor.userId())==1) audit.record("SESSION_REVOKED",actor.userId(),"AUTH_SESSION",id);
    }

    @PostMapping("/auth/logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void logoutAll(@AuthenticationPrincipal Jwt jwt) {
        CurrentActor actor=CurrentActor.from(jwt);
        if (!identity.lockActive(actor.userId()) || !sessions.isActive(actor)) throw new AuthRejected();
        sessions.revokeAll(actor.userId(),Instant.now());
        audit.record("LOGOUT_ALL",actor.userId(),"USER",actor.userId());
    }

    @DeleteMapping("/admin/users/{id}/sessions")
    @PreAuthorize("hasRole('IDENTITY_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void adminRevoke(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {
        if (!identity.lockActive(id)) throw new ApiFailure(HttpStatus.CONFLICT,"NOT_ACTIVE","Account is inactive.");
        sessions.revokeAll(id,Instant.now());
        audit.record("ADMIN_REVOKED_SESSIONS",CurrentActor.from(jwt).userId(),"USER",id);
    }
}
