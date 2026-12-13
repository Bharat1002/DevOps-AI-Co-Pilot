-- V3: Pipeline Executions, Stage Tracking & Transactional Outbox

CREATE TABLE pipeline_executions (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    repository_id UUID NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    mapping_id UUID REFERENCES pipeline_mappings (id) ON DELETE SET NULL,
    trigger_source VARCHAR(32) NOT NULL
        CHECK (trigger_source IN ('WEBHOOK', 'MANUAL', 'RERUN')),
    triggered_by_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    commit_sha VARCHAR(64) NOT NULL,
    commit_message TEXT,
    branch VARCHAR(255) NOT NULL,
    jenkins_queue_id BIGINT,
    jenkins_build_number INT,
    jenkins_build_url VARCHAR(512),
    status VARCHAR(32) NOT NULL
        CHECK (status IN (
            'RECEIVED', 'TRIGGERING', 'QUEUED', 'RUNNING',
            'SUCCEEDED', 'FAILED', 'UNSTABLE', 'ABORTED', 'TIMED_OUT'
        )),
    log_artifact_path VARCHAR(512),
    log_byte_size BIGINT,
    correlation_id VARCHAR(64),
    version BIGINT NOT NULL DEFAULT 0,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE pipeline_stage_executions (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    execution_id UUID NOT NULL REFERENCES pipeline_executions (id) ON DELETE CASCADE,
    stage_name VARCHAR(128) NOT NULL,
    stage_order INT NOT NULL,
    status VARCHAR(32) NOT NULL
        CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'UNSTABLE', 'ABORTED', 'SKIPPED')),
    duration_ms BIGINT,
    error_summary TEXT,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    CONSTRAINT uq_pipeline_stage_execution_name UNIQUE (execution_id, stage_name)
);

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    payload_json JSONB NOT NULL,
    correlation_id VARCHAR(64),
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'RETRY_SCHEDULED', 'DEAD_LETTER')),
    retry_count INT NOT NULL DEFAULT 0,
    max_retries INT NOT NULL DEFAULT 5,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    locked_by VARCHAR(128),
    locked_at TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at TIMESTAMPTZ
);
