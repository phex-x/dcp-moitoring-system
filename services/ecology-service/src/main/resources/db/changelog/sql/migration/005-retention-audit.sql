CREATE TABLE retention_policies (
    id uuid PRIMARY KEY,
    source_id uuid NOT NULL REFERENCES data_sources(id) ON DELETE RESTRICT,
    name varchar(120) NOT NULL CHECK (btrim(name) <> ''),
    category varchar(100),
    retention_days integer NOT NULL CHECK (retention_days BETWEEN 1 AND 36500),
    archive_after_days integer CHECK (archive_after_days >= 0),
    delete_after_days integer CHECK (delete_after_days >= 1),
    approval_required boolean NOT NULL,
    active boolean NOT NULL,
    version bigint NOT NULL CHECK (version >= 1),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CHECK (archive_after_days IS NOT NULL OR delete_after_days IS NOT NULL),
    CHECK (delete_after_days IS NULL OR delete_after_days >= retention_days),
    CHECK (delete_after_days IS NULL OR archive_after_days IS NULL OR delete_after_days >= archive_after_days)
);
CREATE INDEX idx_retention_policies_source ON retention_policies(source_id, created_at DESC, id);
CREATE TABLE retention_actions (
    id uuid PRIMARY KEY,
    policy_id uuid NOT NULL REFERENCES retention_policies(id) ON DELETE RESTRICT,
    object_id uuid NOT NULL REFERENCES data_objects(id) ON DELETE RESTRICT,
    source_id uuid NOT NULL REFERENCES data_sources(id) ON DELETE RESTRICT,
    action varchar(16) NOT NULL CHECK (action IN ('ARCHIVE', 'DELETE')),
    status varchar(24) NOT NULL CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'EXECUTED', 'CANCELLED')),
    policy_version bigint NOT NULL CHECK (policy_version >= 1),
    basis jsonb NOT NULL CHECK (jsonb_typeof(basis) = 'object'),
    created_at timestamptz NOT NULL,
    approved_by uuid,
    approved_at timestamptz,
    executed_at timestamptz,
    result varchar(255)
);
CREATE UNIQUE INDEX uq_retention_actions_pending ON retention_actions(policy_id, object_id, action)
    WHERE status IN ('PENDING_APPROVAL', 'APPROVED');
CREATE INDEX idx_retention_actions_source_time ON retention_actions(source_id, created_at DESC, id);
CREATE TABLE audit_events (
    id uuid PRIMARY KEY,
    actor_user_id uuid NOT NULL,
    action varchar(64) NOT NULL CHECK (btrim(action) <> ''),
    resource_type varchar(64) NOT NULL CHECK (btrim(resource_type) <> ''),
    resource_id uuid,
    before_state jsonb CHECK (jsonb_typeof(before_state) = 'object'),
    after_state jsonb CHECK (jsonb_typeof(after_state) = 'object'),
    ip inet,
    trace_id varchar(128) NOT NULL,
    occurred_at timestamptz NOT NULL
);
CREATE INDEX idx_audit_events_time ON audit_events(occurred_at DESC, id);
CREATE INDEX idx_audit_events_resource ON audit_events(resource_type, resource_id, occurred_at);
