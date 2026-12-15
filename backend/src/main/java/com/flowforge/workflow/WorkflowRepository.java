package com.flowforge.workflow;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.flowforge.common.web.BusinessJson;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;

@Repository
public class WorkflowRepository {
    private static final String DEFINITION = """
            SELECT d.id, d.code, d.name, d.status, d.draft_json, d.version,
                   CASE WHEN d.status = 'ACTIVE' THEN (
                       SELECT v.id FROM flowforge.workflow_version v
                       WHERE v.workflow_definition_id = d.id AND v.published_at IS NOT NULL
                       ORDER BY v.version_number DESC LIMIT 1
                   ) END AS active_version
            FROM flowforge.workflow_definition d
            """;

    public record Definition(UUID id, String code, String name, String status, JsonNode draft,
                             long draftVersion, UUID activeVersionId) {}

    public record PublishedDefinition(UUID id, String code, String name, String status) {}

    public record Version(UUID workflowVersionId, int versionNumber, OffsetDateTime publishedAt,
                          UUID publishedBy, String checksum, JsonNode policy) {}

    private final JdbcTemplate jdbc;
    private final BusinessJson json;

    public WorkflowRepository(JdbcTemplate jdbc, BusinessJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    boolean activeDepartment(UUID id) {
        return !jdbc.queryForList("SELECT id FROM flowforge.department WHERE id=? AND active FOR SHARE",id).isEmpty();
    }

    List<Definition> list(int size, long offset) {
        return jdbc.query(DEFINITION + " ORDER BY d.code LIMIT ? OFFSET ?", this::definition, size, offset);
    }

    List<PublishedDefinition> publishedDefinitions(int size, long offset) {
        return jdbc.query("""
                SELECT d.id, d.code, d.name, d.status FROM flowforge.workflow_definition d
                WHERE EXISTS (SELECT 1 FROM flowforge.workflow_version v
                    WHERE v.workflow_definition_id = d.id AND v.published_at IS NOT NULL)
                ORDER BY d.code LIMIT ? OFFSET ?
                """, (rs, row) -> new PublishedDefinition(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getString(4)), size, offset);
    }

    Optional<Definition> find(UUID id, boolean lock) {
        return jdbc.query(DEFINITION + " WHERE d.id = ?" + (lock ? " FOR UPDATE OF d" : ""),
                this::definition, id).stream().findFirst();
    }

    boolean insert(UUID id, String code, String name, UUID actor) {
        return jdbc.update("""
                INSERT INTO flowforge.workflow_definition (id, code, name, created_by)
                VALUES (?, ?, ?, ?) ON CONFLICT (code) DO NOTHING
                """, id, code, name, actor) == 1;
    }

    void saveDraft(UUID id, String draft) {
        jdbc.update("""
                UPDATE flowforge.workflow_definition SET draft_json = CAST(? AS jsonb), version = version + 1
                WHERE id = ?
                """, draft, id);
    }

    void status(UUID id, String status) {
        jdbc.update("UPDATE flowforge.workflow_definition SET status = ?, version = version + 1 WHERE id = ?",
                status, id);
    }

    UUID role(String code) {
        return jdbc.query("SELECT id FROM flowforge.app_role WHERE code = ?",
                (rs, row) -> rs.getObject(1, UUID.class), code).stream().findFirst().orElse(null);
    }

    Version publish(UUID definition, PurchasePolicy policy, UUID actor) {
        UUID version = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO flowforge.workflow_version (id, workflow_definition_id, version_number, policy_json, checksum)
                SELECT ?, ?, COALESCE(MAX(version_number), 0) + 1, CAST(? AS jsonb), ?
                FROM flowforge.workflow_version WHERE workflow_definition_id = ?
                """, version, definition, json.write(policy), json.hash(policy), definition);
        for (var stage : policy.stages()) {
            Integer seconds = stage.slaHours() == null ? null : stage.slaHours() * 3600;
            jdbc.update("""
                    INSERT INTO flowforge.workflow_stage
                        (workflow_version_id, sequence_no, name, assignment_role_id, sla_duration_seconds, config_json)
                    VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb))
                    """, version, stage.sequence(), stage.name(), role(stage.assigneeRole()), seconds,
                    json.write(stage.when()));
        }
        jdbc.update("""
                UPDATE flowforge.workflow_version SET published_at = clock_timestamp(), published_by = ? WHERE id = ?
                """, actor, version);
        jdbc.update("""
                UPDATE flowforge.workflow_definition SET draft_json = '{}', version = version + 1, status = 'ACTIVE'
                WHERE id = ?
                """, definition);
        return version(definition, version).orElseThrow();
    }

    List<Version> versions(UUID definition, int size, long offset) {
        return jdbc.query("""
                SELECT * FROM flowforge.workflow_version WHERE workflow_definition_id = ?
                AND published_at IS NOT NULL ORDER BY version_number DESC LIMIT ? OFFSET ?
                """, this::versionRow, definition, size, offset);
    }

    Optional<Version> version(UUID definition, UUID version) {
        return jdbc.query("""
                SELECT * FROM flowforge.workflow_version WHERE workflow_definition_id = ?
                AND published_at IS NOT NULL AND id = ?
                """, this::versionRow, definition, version).stream().findFirst();
    }

    private Definition definition(ResultSet rs, int row) throws SQLException {
        return new Definition(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("status"), json.read(rs.getString("draft_json")), rs.getLong("version"),
                rs.getObject("active_version", UUID.class));
    }

    private Version versionRow(ResultSet rs, int row) throws SQLException {
        return new Version(rs.getObject("id", UUID.class), rs.getInt("version_number"),
                rs.getObject("published_at", OffsetDateTime.class), rs.getObject("published_by", UUID.class),
                rs.getString("checksum"), json.read(rs.getString("policy_json")));
    }
}
