package com.flowforge.requests;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.flowforge.authorization.RecordAuthorization;
import com.flowforge.common.web.BusinessJson;
import com.flowforge.requests.PurchaseViews.Request;
import com.flowforge.requests.PurchaseViews.Revision;
import com.flowforge.requests.PurchaseViews.Status;
import com.flowforge.workflow.PurchaseInput;
import com.flowforge.workflow.PurchaseRouting.Route;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PurchaseRepository {
    private static final String HEADER = """
            SELECT q.*, coalesce(d.name,draft.name) workflow_name,v.version_number,
                   (SELECT submitted_at FROM flowforge.approval_request_revision rev WHERE rev.request_id=q.id AND rev.revision_no=1) submitted_at,
                   pd.department_id,pd.code AS department_code,pd.name AS department_name, COALESCE(q.draft_workflow_code, d.code) AS workflow_code,
                   (SELECT id FROM flowforge.approval_task t
                    WHERE t.request_id = q.id AND t.revision_no = q.current_revision_no AND t.status = 'OPEN')
                    AS current_task_id
            FROM flowforge.approval_request q
            LEFT JOIN flowforge.purchase_department pd ON pd.request_id=q.id
            LEFT JOIN flowforge.workflow_version v ON v.id = q.workflow_version_id
            LEFT JOIN flowforge.workflow_definition d ON d.id = v.workflow_definition_id
            LEFT JOIN flowforge.workflow_definition draft ON draft.code=q.draft_workflow_code
            """;

    private final JdbcTemplate jdbc;
    private final BusinessJson json;

    PurchaseRepository(JdbcTemplate jdbc, BusinessJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<Request> get(UUID request, boolean lock) {
        return jdbc.query(HEADER + " WHERE q.id = ?" + (lock ? " FOR UPDATE OF q" : ""),
                this::header, request).stream().findFirst();
    }

    List<Request> list(RecordAuthorization.RequestScope scope, int size, long offset, Status status) {
        return jdbc.query(HEADER + " WHERE " + RecordAuthorization.REQUEST_VISIBILITY
                        + " AND (CAST(? AS varchar) IS NULL OR q.status = ?)"
                        + " ORDER BY q.created_at DESC, q.id DESC LIMIT ? OFFSET ?", this::header,
                scope.auditor(), scope.requester(), scope.user(), scope.approver(), scope.user(),
                status == null ? null : status.name(), status == null ? null : status.name(), size, offset);
    }

    String payload(Request request) {
        if (request.status() == Status.DRAFT) {
            return jdbc.queryForObject("SELECT draft_payload::text FROM flowforge.approval_request WHERE id = ?",
                    String.class, request.requestId());
        }
        return jdbc.queryForObject("""
                SELECT payload_json::text FROM flowforge.approval_request_revision WHERE request_id = ? AND revision_no = ?
                """, String.class, request.requestId(), request.currentRevision());
    }

    boolean workflowExists(String code) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM flowforge.workflow_definition WHERE code = ?)
                """, Boolean.class, code));
    }

    void insertDraft(UUID request, UUID owner, String workflowCode, PurchaseInput input) {
        jdbc.update("""
                INSERT INTO flowforge.approval_request
                    (id, public_reference, requester_id, request_type, status, draft_workflow_code, draft_payload)
                VALUES (?, ?, ?, 'PURCHASE', 'DRAFT', ?, CAST(? AS jsonb))
                """, request, reference(request), owner, workflowCode, json.write(input));
    }

    void editDraft(UUID request, PurchaseInput input) {
        jdbc.update("""
                UPDATE flowforge.approval_request SET draft_payload = CAST(? AS jsonb),
                    updated_at = clock_timestamp(), version = version + 1 WHERE id = ?
                """, json.write(input), request);
    }

    void insertSubmitted(UUID request, UUID owner, UUID version) {
        jdbc.update("""
                INSERT INTO flowforge.approval_request
                    (id, public_reference, requester_id, workflow_version_id, request_type, status, current_revision_no)
                VALUES (?, ?, ?, ?, 'PURCHASE', 'PENDING_APPROVAL', 1)
                """, request, reference(request), owner, version);
    }

    void submitDraft(UUID request, UUID version) {
        jdbc.update("""
                UPDATE flowforge.approval_request SET workflow_version_id = ?, status = 'PENDING_APPROVAL',
                    current_revision_no = 1, draft_workflow_code = NULL, draft_payload = NULL,
                    updated_at = clock_timestamp(), version = version + 1 WHERE id = ?
                """, version, request);
    }

    void resubmit(UUID request, int revision) {
        jdbc.update("""
                UPDATE flowforge.approval_request SET status = 'PENDING_APPROVAL', current_revision_no = ?,
                    updated_at = clock_timestamp(), version = version + 1 WHERE id = ?
                """, revision, request);
    }

    void transition(UUID request, Status status) {
        jdbc.update("""
                UPDATE flowforge.approval_request SET status = ?, updated_at = clock_timestamp(), version = version + 1,
                    completed_at = CASE WHEN ? THEN clock_timestamp() ELSE NULL END
                WHERE id = ?
                """, status.name(), status == Status.APPROVED || status == Status.REJECTED, request);
    }

    UUID department(UUID request,int revision,UUID actor) {
        if (revision==1) {
            var memberships=jdbc.query("""
                    SELECT d.id,d.active FROM flowforge.department d JOIN flowforge.app_user u ON u.department_id=d.id
                    WHERE u.id=? FOR SHARE OF d
                    """,(rs,n)->{
                        if(!rs.getBoolean(2)) throw new com.flowforge.common.web.ApiFailure(
                                org.springframework.http.HttpStatus.CONFLICT,"DEPARTMENT_INACTIVE","Your department is inactive.");
                        return rs.getObject(1,UUID.class);
                    },actor);
            if(!memberships.isEmpty()) jdbc.update("""
                    INSERT INTO flowforge.purchase_department(request_id,department_id,code,name)
                    SELECT ?,id,department_code,name FROM flowforge.department WHERE id=?
                    """,request,memberships.getFirst());
        }
        return jdbc.query("SELECT department_id FROM flowforge.purchase_department WHERE request_id=?",
                (rs,n)->rs.getObject(1,UUID.class),request).stream().findFirst().orElse(null);
    }

    void insertRevision(UUID request, int revision, UUID actor, PurchaseInput input, Route route) {
        jdbc.update("""
                INSERT INTO flowforge.approval_request_revision
                   (request_id, revision_no, workflow_version_id, submitted_by, amount, currency,
                    payload_json, route_snapshot_json, decision_trace_json)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), CAST(? AS jsonb))
                """, request, revision, route.workflowVersionId(), actor, input.amount(), input.currency(),
                json.write(input), json.write(route.stages()), json.write(java.util.Map.of("stages", route.evaluations())));
    }

    List<Revision> revisions(UUID request, int size, long offset) {
        return jdbc.query("""
                SELECT revision_no, workflow_version_id, submitted_by, submitted_at, payload_json::text,
                       route_snapshot_json::text, decision_trace_json::text
                FROM flowforge.approval_request_revision WHERE request_id = ?
                ORDER BY revision_no LIMIT ? OFFSET ?
                """, (rs, row) -> new Revision(rs.getInt(1), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, OffsetDateTime.class), json.read(rs.getString(5)), json.read(rs.getString(6)),
                json.read(rs.getString(7))), request, size, offset);
    }

    private Request header(ResultSet rs, int row) throws SQLException {
        return new Request(rs.getObject("id", UUID.class), rs.getString("public_reference"),
                rs.getObject("requester_id", UUID.class), rs.getString("workflow_code"), rs.getString("request_type"),
                Status.valueOf(rs.getString("status")), rs.getObject("workflow_version_id", UUID.class),
                rs.getObject("current_revision_no", Integer.class), rs.getObject("current_task_id", UUID.class),
                rs.getLong("version"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class), rs.getObject("completed_at", OffsetDateTime.class),
                rs.getObject("department_id",UUID.class),rs.getString("department_code"),rs.getString("department_name"),
                rs.getString("workflow_name"),rs.getObject("version_number",Integer.class),rs.getObject("submitted_at",OffsetDateTime.class));
    }

    private static String reference(UUID request) {
        return "PUR-" + request.toString().toUpperCase(java.util.Locale.ROOT);
    }
}
