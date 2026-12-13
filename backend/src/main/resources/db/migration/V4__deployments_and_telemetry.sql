-- V4: Environments, Deployments, Health Checks & Metric Snapshots

CREATE TABLE environments (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    project_id UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    name VARCHAR(32) NOT NULL
        CHECK (name IN ('DEV', 'STAGING', 'PROD')),
    target_type VARCHAR(32) NOT NULL DEFAULT 'DOCKER'
        CHECK (target_type IN ('DOCKER', 'KUBERNETES')),
    target_config_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    requires_approval BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_environments_project_name UNIQUE (project_id, name)
);

ALTER TABLE pipeline_mappings
    ADD CONSTRAINT fk_pipeline_mappings_auto_deploy_env
        FOREIGN KEY (auto_deploy_env_id)
        REFERENCES environments (id)
        ON DELETE SET NULL;

CREATE TABLE deployments (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    project_id UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    environment_id UUID NOT NULL REFERENCES environments (id) ON DELETE CASCADE,
    execution_id UUID REFERENCES pipeline_executions (id) ON DELETE SET NULL,
    image_repository VARCHAR(255) NOT NULL,
    image_tag VARCHAR(128) NOT NULL,
    image_digest VARCHAR(128) NOT NULL,
    container_id VARCHAR(128),
    status VARCHAR(32) NOT NULL
        CHECK (status IN (
            'PENDING', 'DEPLOYING', 'VERIFYING', 'HEALTHY',
            'DEGRADED', 'FAILED', 'SUPERSEDED', 'ROLLED_BACK'
        )),
    rollback_of_id UUID REFERENCES deployments (id) ON DELETE SET NULL,
    initiated_by_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    version BIGINT NOT NULL DEFAULT 0,
    deployed_at TIMESTAMPTZ,
    verified_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE deployment_health_checks (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    deployment_id UUID NOT NULL REFERENCES deployments (id) ON DELETE CASCADE,
    probe_url VARCHAR(512) NOT NULL,
    http_status INT,
    latency_ms INT,
    container_status VARCHAR(64),
    restart_count INT NOT NULL DEFAULT 0,
    healthy BOOLEAN NOT NULL,
    error_excerpt TEXT,
    checked_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE metric_snapshots (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    project_id UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    deployment_id UUID REFERENCES deployments (id) ON DELETE SET NULL,
    metric_name VARCHAR(128) NOT NULL,
    metric_value DOUBLE PRECISION NOT NULL,
    unit VARCHAR(32),
    window_label VARCHAR(32) NOT NULL
        CHECK (window_label IN ('PRE_DEPLOY_15M', 'POST_DEPLOY_15M', 'LIVE')),
    observed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
