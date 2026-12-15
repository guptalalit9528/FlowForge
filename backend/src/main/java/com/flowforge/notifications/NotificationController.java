package com.flowforge.notifications;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.flowforge.auth.CurrentActor;
import com.flowforge.authorization.RecordAuthorization;
import com.flowforge.common.web.ApiFailure;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    public record Notification(UUID id, UUID requestId, UUID taskId, String purpose, String title,
                               String message, OffsetDateTime createdAt, OffsetDateTime readAt) {}

    private static final String SELECT = """
            SELECT n.id, CASE WHEN visible.allowed THEN n.request_id END,
                   CASE WHEN visible.allowed THEN n.task_id END,
                   n.purpose, n.title, n.message, n.created_at, n.read_at
            FROM flowforge.notification n
            JOIN flowforge.approval_request q ON q.id = n.request_id
            CROSS JOIN LATERAL (SELECT %s AS allowed) visible
            WHERE n.recipient_id = ?
            """.formatted(RecordAuthorization.REQUEST_VISIBILITY);

    private final JdbcTemplate jdbc;
    private final RecordAuthorization authorization;

    NotificationController(JdbcTemplate jdbc, RecordAuthorization authorization) {
        this.jdbc = jdbc;
        this.authorization = authorization;
    }

    @Operation(summary = "List your in-app notifications, newest first")
    @GetMapping
    public List<Notification> list(JwtAuthenticationToken actor, @RequestParam(defaultValue = "false") boolean unread,
            @RequestParam(defaultValue = "0") @Min(0) int page, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        var scope = authorization.requestScope(actor);
        return jdbc.query(SELECT + """
                 AND (NOT ? OR n.read_at IS NULL) ORDER BY n.created_at DESC, n.id DESC LIMIT ? OFFSET ?
                """, this::notification, scope.auditor(), scope.requester(), scope.user(), scope.approver(),
                scope.user(), scope.user(), unread, size, (long) page * size);
    }

    @Operation(summary = "Count your unread notifications")
    @GetMapping("/unread-count")
    public Map<String, Long> unread(JwtAuthenticationToken actor) {
        return Map.of("unread", jdbc.queryForObject("""
                SELECT count(*) FROM flowforge.notification WHERE recipient_id = ? AND read_at IS NULL
                """, Long.class, user(actor)));
    }

    @Operation(summary = "Read a notification owned by your account")
    @GetMapping("/{id}")
    public Notification get(JwtAuthenticationToken actor, @PathVariable UUID id) {
        var scope = authorization.requestScope(actor);
        return jdbc.query(SELECT + " AND n.id = ?", this::notification, scope.auditor(), scope.requester(),
                scope.user(), scope.approver(), scope.user(), scope.user(), id).stream().findFirst()
                .orElseThrow(() -> new ApiFailure(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND",
                        "Notification was not found."));
    }

    @Operation(summary = "Mark your notification as read")
    @PatchMapping("/{id}/read")
    @Transactional
    public Notification read(JwtAuthenticationToken actor, @PathVariable UUID id) {
        jdbc.update("""
                UPDATE flowforge.notification SET read_at = clock_timestamp()
                WHERE id = ? AND recipient_id = ? AND read_at IS NULL
                """, id, user(actor));
        return get(actor, id);
    }

    @Operation(summary = "Mark all currently unread notifications owned by your account")
    @PostMapping("/read-all")
    public Map<String, Integer> readAll(JwtAuthenticationToken actor) {
        return Map.of("markedRead", jdbc.update("""
                UPDATE flowforge.notification SET read_at = clock_timestamp()
                WHERE recipient_id = ? AND read_at IS NULL
                """, user(actor)));
    }

    private Notification notification(ResultSet rs, int row) throws SQLException {
        return new Notification(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getObject(7, OffsetDateTime.class),
                rs.getObject(8, OffsetDateTime.class));
    }

    private static UUID user(JwtAuthenticationToken actor) {
        return CurrentActor.from(actor.getToken()).userId();
    }
}
