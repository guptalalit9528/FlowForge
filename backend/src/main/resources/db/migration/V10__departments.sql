CREATE TABLE department (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    department_code varchar(32) NOT NULL UNIQUE CHECK (department_code ~ '^[A-Z][A-Z0-9_-]{1,31}$'),
    name varchar(120) NOT NULL CHECK (btrim(name) <> ''),
    description varchar(500),
    active boolean NOT NULL DEFAULT true,
    registration_allowed boolean NOT NULL DEFAULT false,
    created_by uuid REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX department_name_idx ON department(lower(btrim(name)));
ALTER TABLE app_user
    ADD COLUMN department_id uuid REFERENCES department(id),
    ADD COLUMN requested_department_id uuid REFERENCES department(id);
CREATE INDEX member_department_idx ON app_user(department_id);
CREATE INDEX requested_department_idx ON app_user(requested_department_id);

-- Runtime may insert but never edit this snapshot. Old purchases remain unattributed.
CREATE TABLE purchase_department (
    request_id uuid PRIMARY KEY REFERENCES approval_request(id),
    department_id uuid NOT NULL REFERENCES department(id),
    code varchar(32) NOT NULL,
    name varchar(120) NOT NULL
);
CREATE INDEX purchase_department_idx ON purchase_department(department_id,request_id);
ALTER TABLE approval_task
    ADD COLUMN assignment_scope varchar(24) NOT NULL DEFAULT 'ORGANIZATION_WIDE'
        CHECK (assignment_scope IN ('SAME_DEPARTMENT','SPECIFIC_DEPARTMENT','ORGANIZATION_WIDE')),
    ADD COLUMN required_department_id uuid REFERENCES department(id),
    ADD CONSTRAINT task_scope_target CHECK ((assignment_scope='ORGANIZATION_WIDE')=(required_department_id IS NULL));

CREATE VIEW department_authorized_task AS
SELECT t.id FROM approval_task t
JOIN app_user u ON u.id=t.assignee_id AND u.enabled
LEFT JOIN department d ON d.id=u.department_id
WHERE (u.department_id IS NULL OR d.active)
 AND (t.required_department_id IS NULL OR u.department_id=t.required_department_id);

GRANT SELECT,INSERT ON department,purchase_department TO flowforge_runtime;
GRANT UPDATE(name,description,active,registration_allowed,updated_at) ON department TO flowforge_runtime;
GRANT UPDATE(department_id,requested_department_id) ON app_user TO flowforge_runtime;
GRANT SELECT ON department_authorized_task TO flowforge_runtime;
