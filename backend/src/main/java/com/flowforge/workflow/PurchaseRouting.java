package com.flowforge.workflow;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.flowforge.common.web.ApiFailure;
import com.flowforge.common.web.BusinessJson;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

@Service
public class PurchaseRouting {
    public record Stage(UUID stageId, int sequence, String name, UUID roleId, String role, UUID assignmentUserId,
                        Integer slaSeconds, PurchasePolicy.Scope scope, UUID departmentId) {}

    public record Evaluation(UUID stageId, int sequence, String role, boolean selected) {}

    public record Route(UUID workflowVersionId, List<Stage> stages, List<Evaluation> evaluations) {}

    private record StoredStage(Stage stage, JsonNode policy) {}

    private final JdbcTemplate jdbc;
    private final BusinessJson json;

    public PurchaseRouting(JdbcTemplate jdbc, BusinessJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public Route preview(UUID workflowId, UUID versionId, PurchaseInput input) {
        boolean belongs = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM flowforge.workflow_version
                    WHERE id = ? AND workflow_definition_id = ? AND published_at IS NOT NULL)
                """, Boolean.class, versionId, workflowId));
        if (!belongs) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "WORKFLOW_NOT_FOUND", "Published version was not found.");
        }
        return evaluate(versionId, input);
    }

    // The enclosing submit transaction holds this definition lock through persistence.
    public UUID activeVersion(String code) {
        var definition = jdbc.queryForList("""
                SELECT id, status FROM flowforge.workflow_definition WHERE code = ? FOR SHARE
                """, code).stream().findFirst().orElseThrow(PurchaseRouting::noActiveVersion);
        if (!"ACTIVE".equals(definition.get("status"))) {
            throw noActiveVersion();
        }
        return jdbc.query("""
                SELECT id FROM flowforge.workflow_version WHERE workflow_definition_id = ?
                AND published_at IS NOT NULL ORDER BY version_number DESC LIMIT 1
                """, (rs, row) -> rs.getObject(1, UUID.class), definition.get("id"))
                .stream().findFirst().orElseThrow(PurchaseRouting::noActiveVersion);
    }

    public Route evaluate(UUID versionId, PurchaseInput input) {
        List<StoredStage> stored = jdbc.query("""
                SELECT s.id, s.sequence_no, s.name, s.assignment_role_id, r.code, s.assignment_user_id,
                       s.sla_duration_seconds, v.policy_json::text
                FROM flowforge.workflow_version v
                JOIN flowforge.workflow_stage s ON s.workflow_version_id = v.id
                JOIN flowforge.app_role r ON r.id = s.assignment_role_id
                WHERE v.id = ? AND v.published_at IS NOT NULL
                ORDER BY s.sequence_no
                """, (rs, row) -> new StoredStage(new Stage(rs.getObject(1, UUID.class), rs.getInt(2),
                rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5), rs.getObject(6, UUID.class),
                rs.getObject(7, Integer.class),null,null), json.read(rs.getString(8))), versionId);
        if (stored.isEmpty()) {
            throw PurchasePolicy.invalid("A published policy with configured stages is required.");
        }

        JsonNode configured = stored.getFirst().policy().path("stages");
        if (!configured.isArray() || configured.size() != stored.size()) {
            throw inconsistentPolicy();
        }
        List<PurchasePolicy.Stage> rules = new ArrayList<>(stored.size());
        for (int index = 0; index < stored.size(); index++) {
            var stage = stored.get(index).stage();
            var config = configured.get(index);
            // V1 demo fixtures used 'role' before the public authoring contract used 'assigneeRole'.
            var role = config.has("assigneeRole") ? config.path("assigneeRole") : config.path("role");
            if (!config.path("sequence").isIntegralNumber() || config.path("sequence").asInt() != stage.sequence()
                    || !stage.role().equals(role.asString())) {
                throw inconsistentPolicy();
            }
            var condition = config.get("when");
            if (condition == null || !condition.isObject()) {
                throw inconsistentPolicy();
            }
            try {
                rules.add(new PurchasePolicy.Stage(stage.sequence(), stage.name(), stage.role(), null,
                        json.decode(condition.toString(), PurchasePolicy.Condition.class),
                        config.hasNonNull("scope") ? PurchasePolicy.Scope.valueOf(config.get("scope").asString())
                                : PurchasePolicy.Scope.ORGANIZATION_WIDE,
                        config.hasNonNull("departmentId") ? UUID.fromString(config.get("departmentId").asString()) : null));
            } catch (JacksonException | IllegalArgumentException failure) {
                throw inconsistentPolicy();
            }
        }
        new PurchasePolicy(rules).validate();

        List<Stage> route = new ArrayList<>();
        List<Evaluation> trace = new ArrayList<>();
        for (int index = 0; index < stored.size(); index++) {
            var stage = stored.get(index).stage();
            boolean selected = rules.get(index).when().matches(input.amount());
            trace.add(new Evaluation(stage.stageId(), stage.sequence(), stage.role(), selected));
            if (selected) {
                var rule=rules.get(index);
                route.add(new Stage(stage.stageId(),stage.sequence(),stage.name(),stage.roleId(),stage.role(),
                        stage.assignmentUserId(),stage.slaSeconds(),rule.scope(),rule.departmentId()));
            }
        }
        return new Route(versionId, List.copyOf(route), List.copyOf(trace));
    }

    private static ApiFailure noActiveVersion() {
        return new ApiFailure(HttpStatus.CONFLICT, "NO_ACTIVE_WORKFLOW", "An active purchase workflow is required.");
    }

    private static ApiFailure inconsistentPolicy() {
        return PurchasePolicy.invalid("The published policy does not match its configured approval stages.");
    }
}
