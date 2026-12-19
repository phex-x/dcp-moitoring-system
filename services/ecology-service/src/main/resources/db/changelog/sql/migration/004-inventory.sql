CREATE TABLE inventory_demo_sources (
    source_id uuid PRIMARY KEY REFERENCES data_sources(id) ON DELETE RESTRICT,
    seed_version integer NOT NULL CHECK (seed_version = 1),
    seeded_at timestamptz NOT NULL
);

CREATE TABLE inventory_demo_objects (
    source_id uuid NOT NULL REFERENCES inventory_demo_sources(source_id) ON DELETE RESTRICT,
    external_object_id varchar(255) NOT NULL CHECK (btrim(external_object_id) <> ''),
    catalog_object_id uuid UNIQUE REFERENCES data_objects(id) ON DELETE RESTRICT,
    storage_state varchar(16) NOT NULL CHECK (storage_state IN ('ACTIVE', 'ARCHIVED', 'DELETED')),
    payload bytea,
    document jsonb NOT NULL CHECK (jsonb_typeof(document) = 'object'),
    updated_at timestamptz NOT NULL,
    PRIMARY KEY (source_id, external_object_id),
    CHECK ((storage_state = 'ACTIVE' AND payload IS NOT NULL)
        OR (storage_state IN ('ARCHIVED', 'DELETED') AND payload IS NULL))
);

CREATE TABLE inventory_demo_archives (
    source_id uuid NOT NULL,
    external_object_id varchar(255) NOT NULL,
    payload bytea NOT NULL,
    archived_at timestamptz NOT NULL,
    PRIMARY KEY (source_id, external_object_id),
    FOREIGN KEY (source_id, external_object_id)
        REFERENCES inventory_demo_objects(source_id, external_object_id) ON DELETE RESTRICT
);

CREATE TABLE inventory_jobs (
    id uuid PRIMARY KEY,
    source_id uuid NOT NULL REFERENCES data_sources(id) ON DELETE RESTRICT,
    request_key varchar(128),
    actor_user_id uuid NOT NULL,
    started_at timestamptz NOT NULL,
    finished_at timestamptz NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED')),
    found_count bigint NOT NULL CHECK (found_count >= 0),
    created_count bigint NOT NULL CHECK (created_count >= 0),
    updated_count bigint NOT NULL CHECK (updated_count >= 0),
    deleted_count bigint NOT NULL CHECK (deleted_count >= 0),
    error_message varchar(255),
    UNIQUE (source_id, request_key)
);
CREATE INDEX idx_inventory_jobs_source_time ON inventory_jobs(source_id, started_at DESC, id);
