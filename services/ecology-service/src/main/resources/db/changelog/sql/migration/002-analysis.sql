CREATE TABLE quality_profiles (
 id uuid PRIMARY KEY, name varchar(120) NOT NULL, active boolean NOT NULL,
 document jsonb NOT NULL CHECK (jsonb_typeof(document)='object'), created_at timestamptz NOT NULL
);
CREATE TABLE analysis_runs (
 id uuid PRIMARY KEY, source_id uuid REFERENCES data_sources(id) ON DELETE RESTRICT,
 created_at timestamptz NOT NULL, document jsonb NOT NULL CHECK (jsonb_typeof(document)='object')
);
CREATE INDEX idx_analysis_runs_scope_time ON analysis_runs(source_id,created_at DESC,id);
