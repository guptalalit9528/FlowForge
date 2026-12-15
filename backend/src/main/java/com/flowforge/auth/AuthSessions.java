package com.flowforge.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AuthSessions {

    private final JdbcTemplate jdbc;

    AuthSessions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID id, UUID user, Instant created, Instant expires) {
        jdbc.update("INSERT INTO flowforge.auth_session (id, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)",
                id, user, utc(created), utc(expires));
    }

    void insertCredential(String hash, UUID session, Instant issued) {
        jdbc.update("INSERT INTO flowforge.refresh_credential (token_hash, session_id, issued_at) VALUES (?, ?, ?)",
                hash, session, utc(issued));
    }

    Optional<UUID> ownerOf(String hash) {
        return jdbc.query("""
                SELECT s.user_id FROM flowforge.refresh_credential r
                JOIN flowforge.auth_session s ON s.id = r.session_id WHERE r.token_hash = ?
                """, (rs, row) -> rs.getObject(1, UUID.class), hash).stream().findFirst();
    }

    Optional<RefreshState> refreshState(String hash) {
        return jdbc.query("""
                SELECT s.id, s.expires_at, s.revoked_at, r.consumed_at
                FROM flowforge.refresh_credential r JOIN flowforge.auth_session s ON s.id = r.session_id
                WHERE r.token_hash = ?
                """, (rs, row) -> new RefreshState(rs.getObject("id", UUID.class), instant(rs, "expires_at"),
                        instant(rs, "revoked_at") != null, instant(rs, "consumed_at") != null),
                hash).stream().findFirst();
    }

    void consume(String hash, Instant now) {
        jdbc.update("UPDATE flowforge.refresh_credential SET consumed_at = ? WHERE token_hash = ?", utc(now), hash);
    }

    void revoke(UUID session, Instant now) {
        jdbc.update("UPDATE flowforge.auth_session SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
                utc(now), session);
    }

    public void revokeAll(UUID user, Instant now) {
        jdbc.update("UPDATE flowforge.auth_session SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                utc(now), user);
    }

    public boolean isActive(CurrentActor actor) {
        return !activeRoleRows(actor).isEmpty();
    }

    List<String> activeRoleRows(CurrentActor actor) {
        return jdbc.query("""
                SELECT role.code FROM flowforge.auth_session s
                JOIN flowforge.app_user u ON u.id = s.user_id
                LEFT JOIN flowforge.user_role ur ON ur.user_id = u.id
                LEFT JOIN flowforge.app_role role ON role.id = ur.role_id
                WHERE s.id = ? AND u.id = ? AND u.enabled AND s.revoked_at IS NULL
                  AND s.expires_at > clock_timestamp()
                """, (rs, row) -> rs.getString("code"), actor.sessionId(), actor.userId());
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    record RefreshState(UUID sessionId, Instant expiry, boolean revoked, boolean consumed) {
    }
}
