DO $$
BEGIN
    IF current_database() <> 'flowforge_demo' THEN
        RAISE EXCEPTION 'Demo data require the dedicated flowforge_demo database';
    END IF;
END;
$$;

INSERT INTO app_role (code) VALUES
    ('REQUESTER'), ('APPROVER'), ('WORKFLOW_ADMIN'), ('AUDITOR'),
    ('MANAGER'), ('FINANCE'), ('SENIOR_MANAGEMENT')
ON CONFLICT (code) DO NOTHING;

INSERT INTO app_user (email, display_name) VALUES
    ('requester@example.invalid', 'Demo Requester'),
    ('manager@example.invalid', 'Demo Manager'),
    ('finance@example.invalid', 'Demo Finance Reviewer'),
    ('senior@example.invalid', 'Demo Senior Manager'),
    ('workflow-admin@example.invalid', 'Demo Workflow Admin'),
    ('auditor@example.invalid', 'Demo Auditor')
ON CONFLICT (email) DO NOTHING;

INSERT INTO user_role (user_id, role_id)
SELECT u.id, r.id
FROM (VALUES
    ('requester@example.invalid', 'REQUESTER'),
    ('manager@example.invalid', 'MANAGER'),
    ('manager@example.invalid', 'APPROVER'),
    ('finance@example.invalid', 'FINANCE'),
    ('finance@example.invalid', 'APPROVER'),
    ('senior@example.invalid', 'SENIOR_MANAGEMENT'),
    ('senior@example.invalid', 'APPROVER'),
    ('workflow-admin@example.invalid', 'WORKFLOW_ADMIN'),
    ('auditor@example.invalid', 'AUDITOR')
) AS fixture(email, role_code)
JOIN app_user u ON u.email = fixture.email
JOIN app_role r ON r.code = fixture.role_code
ON CONFLICT DO NOTHING;

INSERT INTO workflow_definition (code, name, status, created_by)
SELECT 'PURCHASE', 'Demo purchase approvals', 'ACTIVE', id
FROM app_user WHERE email = 'workflow-admin@example.invalid'
ON CONFLICT (code) DO NOTHING;

DO $$
DECLARE
    definition_id uuid;
    version_id uuid;
    admin_id uuid;
    demo_policy jsonb := '{
        "synthetic": true,
        "requestType": "PURCHASE",
        "currency": "INR",
        "correction": "RESTART_FIRST_STAGE",
        "stages": [
            {"sequence": 1, "role": "MANAGER", "when": {"operator": "ALWAYS"}},
            {"sequence": 2, "role": "FINANCE", "when": {"field": "amount", "operator": "GTE", "value": 10000.00}},
            {"sequence": 3, "role": "SENIOR_MANAGEMENT", "when": {"field": "amount", "operator": "GT", "value": 50000.00}}
        ]
    }';
BEGIN
    SELECT id INTO STRICT definition_id FROM workflow_definition WHERE code = 'PURCHASE';
    SELECT id INTO STRICT admin_id FROM app_user WHERE email = 'workflow-admin@example.invalid';

    INSERT INTO workflow_version (workflow_definition_id, version_number, policy_json, checksum)
    VALUES (definition_id, 1, demo_policy, encode(sha256(convert_to(demo_policy::text, 'UTF8')), 'hex'))
    ON CONFLICT (workflow_definition_id, version_number) DO NOTHING
    RETURNING id INTO version_id;

    IF version_id IS NOT NULL THEN
        INSERT INTO workflow_stage (workflow_version_id, sequence_no, name, assignment_role_id)
        SELECT version_id, fixture.sequence_no, fixture.name, r.id
        FROM (VALUES
            (1, 'Manager review', 'MANAGER'),
            (2, 'Finance review', 'FINANCE'),
            (3, 'Senior management review', 'SENIOR_MANAGEMENT')
        ) AS fixture(sequence_no, name, role_code)
        JOIN app_role r ON r.code = fixture.role_code;

        UPDATE workflow_version SET published_at = now(), published_by = admin_id
        WHERE id = version_id;
    END IF;
END;
$$;
