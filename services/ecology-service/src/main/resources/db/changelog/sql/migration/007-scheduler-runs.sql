CREATE TABLE ecology_scheduler_runs (
    id uuid PRIMARY KEY,
    cycle bigint NOT NULL,
    source_id uuid NOT NULL,
    resource_id uuid NOT NULL,
    task varchar(32) NOT NULL,
    started_at timestamptz NOT NULL,
    finished_at timestamptz NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED')),
    error varchar(255),
    UNIQUE (cycle, task, resource_id)
);
CREATE INDEX idx_ecology_scheduler_runs_started ON ecology_scheduler_runs(started_at DESC);
