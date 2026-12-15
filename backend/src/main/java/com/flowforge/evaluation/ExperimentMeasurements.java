package com.flowforge.evaluation;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.common.web.ApiFailure;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ExperimentMeasurements {
    record Input(@NotNull @Pattern(regexp = "[A-Za-z0-9._-]{1,80}") String experimentId,
                 @NotNull @Pattern(regexp = "[A-Za-z0-9._-]{1,80}") String scenarioId,
                 @Pattern(regexp = "[A-Za-z0-9._-]{1,80}") String pairKey,
                 @NotNull EvidenceClass evidenceClass, UUID workflowVersionId,
                 @NotNull @Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}") String requestType,
                 @NotNull @Min(1) @Max(30) Integer approvalLevels,
                 @DecimalMin("0") @Digits(integer = 12, fraction = 6) BigDecimal elapsedSeconds,
                 @DecimalMin("0") @Digits(integer = 12, fraction = 6) BigDecimal activeHandlingMinutes,
                 @Min(0) Integer manualFollowups, Boolean routingCorrect, @Min(0) Integer dataEntryErrors,
                 Boolean slaCompliant, @DecimalMin("0") @DecimalMax("100") BigDecimal auditCompletenessPercent,
                 @Min(1) @Max(5) Integer userFeedbackRating, @NotBlank @Size(max = 512) String source) {}

    private final JdbcTemplate jdbc;
    private final SecurityAudit audit;

    ExperimentMeasurements(JdbcTemplate jdbc, SecurityAudit audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional
    public UUID record(Input input, UUID actor) {
        if (input.evidenceClass().controlled() && (input.pairKey() == null || input.workflowVersionId() == null)) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, "MISSING_EXPERIMENT_MATCH",
                    "Controlled observations require a pair key and a published policy version.");
        }
        if (input.workflowVersionId() != null && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM flowforge.workflow_version WHERE id = ? AND published_at IS NOT NULL)
                """, Boolean.class, input.workflowVersionId()))) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_EXPERIMENT_VERSION",
                    "Select an existing published policy version.");
        }
        UUID id = UUID.randomUUID();
        int written = jdbc.update("""
                INSERT INTO flowforge.experiment_measurement
                    (id, experiment_id, scenario_id, pair_key, evidence_class, workflow_version_id, request_type,
                     approval_levels, elapsed_seconds, active_handling_minutes, manual_followups, routing_correct,
                     data_entry_errors, sla_compliant, audit_completeness_percent, user_feedback_rating, source, recorded_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, id, input.experimentId(), input.scenarioId(), input.pairKey(), input.evidenceClass().name(),
                input.workflowVersionId(), input.requestType(), input.approvalLevels(), input.elapsedSeconds(),
                input.activeHandlingMinutes(), input.manualFollowups(), input.routingCorrect(), input.dataEntryErrors(),
                input.slaCompliant(), input.auditCompletenessPercent(), input.userFeedbackRating(), input.source().strip(),
                actor);
        if (written == 0) {
            throw new ApiFailure(HttpStatus.CONFLICT, "MEASUREMENT_ALREADY_RECORDED",
                    "This controlled pair already contains an observation from this arm.");
        }
        audit.record("EXPERIMENT_MEASUREMENT_RECORDED", actor, "EXPERIMENT_MEASUREMENT", id);
        return id;
    }

    List<Map<String, Object>> list(String experiment, EvidenceClass evidence, int size, long offset) {
        return jdbc.queryForList("""
                SELECT id, experiment_id, scenario_id, pair_key, evidence_class, workflow_version_id, request_type,
                    approval_levels, elapsed_seconds, active_handling_minutes, manual_followups, routing_correct,
                    data_entry_errors, sla_compliant, audit_completeness_percent, user_feedback_rating, source, recorded_at
                FROM flowforge.experiment_measurement
                WHERE experiment_id = ? AND (CAST(? AS varchar) IS NULL OR evidence_class = ?)
                ORDER BY recorded_at, id LIMIT ? OFFSET ?
                """, experiment, evidence == null ? null : evidence.name(), evidence == null ? null : evidence.name(),
                size, offset);
    }

    List<Map<String, Object>> compare(String experiment) {
        return jdbc.queryForList("""
                SELECT m.scenario_id AS "scenarioId", m.workflow_version_id AS "workflowVersionId",
                       m.request_type AS "requestType", m.approval_levels AS "approvalLevels",
                       count(*) AS "matchedPairs",
                       count(m.elapsed_seconds - f.elapsed_seconds) AS "elapsedPairs",
                       avg(m.elapsed_seconds - f.elapsed_seconds) AS "meanElapsedDifferenceSeconds",
                       count(m.active_handling_minutes - f.active_handling_minutes) AS "activeHandlingPairs",
                       avg(m.active_handling_minutes - f.active_handling_minutes) AS "meanActiveDifferenceMinutes",
                       count(m.manual_followups - f.manual_followups) AS "followupPairs",
                       avg(m.manual_followups - f.manual_followups) AS "meanFollowupDifference"
                FROM flowforge.experiment_measurement m JOIN flowforge.experiment_measurement f
                  ON (m.experiment_id,m.scenario_id,m.pair_key,m.workflow_version_id,m.request_type,m.approval_levels)
                   = (f.experiment_id,f.scenario_id,f.pair_key,f.workflow_version_id,f.request_type,f.approval_levels)
                WHERE m.experiment_id = ? AND m.evidence_class = 'CONTROLLED_MANUAL_EXPERIMENT'
                  AND f.evidence_class = 'CONTROLLED_FLOWFORGE_EXPERIMENT'
                GROUP BY m.scenario_id, m.workflow_version_id, m.request_type, m.approval_levels
                ORDER BY m.scenario_id, m.workflow_version_id, m.request_type, m.approval_levels
                """, experiment);
    }
}
