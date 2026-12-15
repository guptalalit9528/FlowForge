CREATE TABLE app_user (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email varchar(254) NOT NULL UNIQUE CHECK (email = lower(btrim(email)) AND email <> ''),
    password_hash text,
    display_name varchar(160) NOT NULL CHECK (btrim(display_name) <> ''),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE TABLE app_role (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(64) NOT NULL UNIQUE CHECK (code ~ '^[A-Z][A-Z0-9_]*$')
);

CREATE TABLE user_role (
    user_id uuid NOT NULL REFERENCES app_user(id),
    role_id uuid NOT NULL REFERENCES app_role(id),
    PRIMARY KEY (user_id, role_id)
);
CREATE INDEX user_role_role_idx ON user_role(role_id);

CREATE TABLE workflow_definition (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(64) NOT NULL UNIQUE CHECK (code ~ '^[A-Z][A-Z0-9_]*$'),
    name varchar(160) NOT NULL CHECK (btrim(name) <> ''),
    status varchar(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'ACTIVE', 'RETIRED')),
    created_by uuid NOT NULL REFERENCES app_user(id),
    draft_json jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(draft_json) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE TABLE workflow_version (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_definition_id uuid NOT NULL REFERENCES workflow_definition(id),
    version_number integer NOT NULL CHECK (version_number > 0),
    policy_json jsonb NOT NULL CHECK (jsonb_typeof(policy_json) = 'object'),
    checksum varchar(64) NOT NULL CHECK (checksum ~ '^[a-f0-9]{64}$'),
    published_at timestamptz,
    published_by uuid REFERENCES app_user(id),
    CHECK ((published_at IS NULL) = (published_by IS NULL)),
    UNIQUE (workflow_definition_id, version_number)
);

CREATE TABLE workflow_stage (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_version_id uuid NOT NULL REFERENCES workflow_version(id),
    sequence_no integer NOT NULL CHECK (sequence_no > 0),
    name varchar(160) NOT NULL CHECK (btrim(name) <> ''),
    assignment_role_id uuid NOT NULL REFERENCES app_role(id),
    assignment_user_id uuid REFERENCES app_user(id),
    sla_duration_seconds integer CHECK (sla_duration_seconds > 0),
    config_json jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(config_json) = 'object'),
    UNIQUE (workflow_version_id, sequence_no),
    UNIQUE (id, workflow_version_id)
);

CREATE FUNCTION guard_workflow_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.published_at IS NOT NULL THEN
        RAISE EXCEPTION 'Published workflow versions are immutable' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    IF TG_OP = 'INSERT' AND NEW.published_at IS NOT NULL THEN
        RAISE EXCEPTION 'Assemble the workflow before publication' USING ERRCODE = '23514';
    END IF;
    IF NEW.published_at IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM flowforge.workflow_stage WHERE workflow_version_id = NEW.id
    ) THEN
        RAISE EXCEPTION 'Publication requires at least one stage' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER guard_workflow_version
BEFORE INSERT OR UPDATE OR DELETE ON workflow_version
FOR EACH ROW EXECUTE FUNCTION guard_workflow_version();

CREATE FUNCTION guard_workflow_stage() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    policy_id uuid;
    publication_time timestamptz;
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.workflow_version_id <> OLD.workflow_version_id THEN
        RAISE EXCEPTION 'A stage cannot change its workflow version' USING ERRCODE = '23514';
    END IF;
    policy_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.workflow_version_id ELSE NEW.workflow_version_id END;
    SELECT published_at INTO publication_time
        FROM flowforge.workflow_version WHERE id = policy_id FOR UPDATE;
    IF publication_time IS NOT NULL THEN
        RAISE EXCEPTION 'Published workflow stages are immutable' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER guard_workflow_stage
BEFORE INSERT OR UPDATE OR DELETE ON workflow_stage
FOR EACH ROW EXECUTE FUNCTION guard_workflow_stage();
