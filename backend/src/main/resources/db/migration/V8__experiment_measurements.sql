CREATE TABLE experiment_measurement (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    experiment_id varchar(80) NOT NULL,
    scenario_id varchar(80) NOT NULL,
    pair_key varchar(80),
    evidence_class varchar(42) NOT NULL CHECK (evidence_class IN (
        'HISTORICAL_OBSERVATION', 'SYNTHETIC_BENCHMARK', 'CONTROLLED_MANUAL_EXPERIMENT',
        'CONTROLLED_FLOWFORGE_EXPERIMENT', 'REAL_WORLD_PILOT_MEASUREMENT', 'ASSUMPTION', 'PROPOSED_TARGET')),
    workflow_version_id uuid REFERENCES workflow_version(id),
    request_type varchar(32) NOT NULL,
    approval_levels integer NOT NULL CHECK (approval_levels BETWEEN 1 AND 30),
    elapsed_seconds numeric CHECK (elapsed_seconds >= 0),
    active_handling_minutes numeric CHECK (active_handling_minutes >= 0),
    manual_followups integer CHECK (manual_followups >= 0),
    routing_correct boolean,
    data_entry_errors integer CHECK (data_entry_errors >= 0),
    sla_compliant boolean,
    audit_completeness_percent numeric CHECK (audit_completeness_percent BETWEEN 0 AND 100),
    user_feedback_rating integer CHECK (user_feedback_rating BETWEEN 1 AND 5),
    source varchar(512) NOT NULL CHECK (btrim(source) <> ''),
    recorded_by uuid NOT NULL REFERENCES app_user(id),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (evidence_class NOT IN ('CONTROLLED_MANUAL_EXPERIMENT','CONTROLLED_FLOWFORGE_EXPERIMENT')
        OR (pair_key IS NOT NULL AND workflow_version_id IS NOT NULL))
);
CREATE INDEX experiment_measurement_lookup_idx ON experiment_measurement (experiment_id, evidence_class, recorded_at, id);
CREATE UNIQUE INDEX experiment_measurement_pair_idx ON experiment_measurement
    (experiment_id, scenario_id, pair_key, evidence_class, workflow_version_id, request_type, approval_levels)
    WHERE evidence_class IN ('CONTROLLED_MANUAL_EXPERIMENT','CONTROLLED_FLOWFORGE_EXPERIMENT');

GRANT SELECT, INSERT ON experiment_measurement TO flowforge_runtime;
