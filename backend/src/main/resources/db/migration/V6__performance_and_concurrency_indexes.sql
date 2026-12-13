-- V6: Concurrency Guards, Outbox Hot-Path & Multi-Tenant Performance Indexes

-- Enforce at most ONE active deployment/rollback per environment (Section 5.2)
CREATE UNIQUE INDEX uq_active_deployment_per_env
    ON deployments (environment_id)
    WHERE status IN ('DEPLOYING', 'VERIFYING');

-- Outbox worker claim hot path (FOR UPDATE SKIP LOCKED)
CREATE INDEX idx_outbox_pending
    ON outbox_events (next_attempt_at, created_at)
    WHERE status IN ('PENDING', 'RETRY_SCHEDULED');

-- Outbox stale-lock sweeper index
CREATE INDEX idx_outbox_processing_locked
    ON outbox_events (locked_at)
    WHERE status = 'PROCESSING';

-- Multi-tenant timeline indexes
CREATE INDEX idx_pipeline_executions_workspace_created
    ON pipeline_executions (workspace_id, created_at DESC);

CREATE INDEX idx_deployments_workspace_created
    ON deployments (workspace_id, created_at DESC);

CREATE INDEX idx_investigations_workspace_created
    ON investigations (workspace_id, created_at DESC);

CREATE INDEX idx_audit_events_workspace_created
    ON audit_events (workspace_id, created_at DESC);

CREATE INDEX idx_assistant_queries_workspace_created
    ON assistant_queries (workspace_id, created_at DESC);

CREATE INDEX idx_ai_config_drafts_workspace_created
    ON ai_config_drafts (workspace_id, created_at DESC);

-- Incident similarity lookup index
CREATE INDEX idx_investigations_similarity
    ON investigations (workspace_id, error_fingerprint, created_at DESC)
    WHERE error_fingerprint IS NOT NULL;

-- Supporting lookup indexes for auth, reconciliation, and telemetry
CREATE INDEX idx_refresh_tokens_user_family
    ON refresh_tokens (user_id, family_id);

CREATE INDEX idx_pipeline_executions_active_reconcile
    ON pipeline_executions (status, created_at)
    WHERE status IN ('QUEUED', 'RUNNING');

CREATE INDEX idx_deployment_health_checks_deployment_checked
    ON deployment_health_checks (deployment_id, checked_at DESC);

CREATE INDEX idx_metric_snapshots_project_deployment_observed
    ON metric_snapshots (project_id, deployment_id, observed_at DESC);
