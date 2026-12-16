CREATE TABLE data_sources (
    id uuid PRIMARY KEY,
    name varchar(150) NOT NULL CHECK (btrim(name) <> ''),
    type varchar(32) NOT NULL CHECK (type IN ('DATABASE', 'OBJECT_STORAGE', 'FILE_SYSTEM', 'API', 'OTHER')),
    external_ref varchar(255),
    owner_user_id uuid,
    department varchar(150),
    status varchar(20) NOT NULL CHECK (status IN ('ACTIVE', 'INACTIVE', 'UNAVAILABLE')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE INDEX idx_data_sources_status_name ON data_sources (status, name, id);
CREATE INDEX idx_data_sources_type_status ON data_sources (type, status);
CREATE INDEX idx_data_sources_owner ON data_sources (owner_user_id);

CREATE TABLE data_objects (
    id uuid PRIMARY KEY,
    source_id uuid NOT NULL REFERENCES data_sources(id) ON DELETE RESTRICT,
    external_object_id varchar(255) NOT NULL CHECK (btrim(external_object_id) <> ''),
    name varchar(255) NOT NULL CHECK (btrim(name) <> ''),
    data_type varchar(64) NOT NULL CHECK (btrim(data_type) <> ''),
    category varchar(100),
    owner_ref varchar(255),
    size_bytes bigint CHECK (size_bytes >= 0),
    record_count bigint CHECK (record_count >= 0),
    created_at_source timestamptz,
    modified_at_source timestamptz,
    last_accessed_at timestamptz,
    retention_until timestamptz,
    checksum_sha256 varchar(64) CHECK (checksum_sha256 ~ '^[0-9a-f]{64}$'),
    parent_object_id uuid REFERENCES data_objects(id) ON DELETE RESTRICT,
    version_no integer CHECK (version_no >= 1),
    is_derived boolean NOT NULL DEFAULT false,
    metadata jsonb CHECK (jsonb_typeof(metadata) = 'object'),
    discovered_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    status varchar(20) NOT NULL CHECK (status IN ('ACTIVE', 'INACTIVE', 'ARCHIVED')),
    CONSTRAINT uq_data_objects_source_external UNIQUE (source_id, external_object_id)
);

CREATE INDEX idx_data_objects_source_status ON data_objects (source_id, status, id);
CREATE INDEX idx_data_objects_status_name ON data_objects (status, name, id);
CREATE INDEX idx_data_objects_checksum ON data_objects (checksum_sha256);
CREATE INDEX idx_data_objects_last_accessed ON data_objects (last_accessed_at);
CREATE INDEX idx_data_objects_created_source ON data_objects (created_at_source);
CREATE INDEX idx_data_objects_parent ON data_objects (parent_object_id);
