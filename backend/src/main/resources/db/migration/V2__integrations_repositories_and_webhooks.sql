-- V2: Encrypted Integrations Vault, Repositories, Pipeline Mappings, Webhooks & Idempotency

CREATE TABLE integrations (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    provider VARCHAR(32) NOT NULL
        CHECK (provider IN ('GITHUB', 'JENKINS')),
    name VARCHAR(120) NOT NULL,
    base_url VARCHAR(512) NOT NULL,
    encrypted_secret BYTEA NOT NULL,
    encryption_iv BYTEA NOT NULL,
    key_version INT NOT NULL DEFAULT 1,
    webhook_secret_encrypted BYTEA,
    webhook_secret_iv BYTEA,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'INACTIVE', 'ERROR')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_integrations_workspace_name UNIQUE (workspace_id, name)
);

CREATE TABLE repositories (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    project_id UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    integration_id UUID NOT NULL REFERENCES integrations (id) ON DELETE RESTRICT,
    external_repo_id VARCHAR(128),
    owner VARCHAR(128) NOT NULL,
    name VARCHAR(128) NOT NULL,
    default_branch VARCHAR(128) NOT NULL DEFAULT 'main',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_repositories_project_owner_name UNIQUE (project_id, owner, name)
);

CREATE TABLE pipeline_mappings (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    repository_id UUID NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    branch_pattern VARCHAR(255) NOT NULL,
    jenkins_job_name VARCHAR(255) NOT NULL,
    -- Foreign key to environments(id) is added in V4 once environments table exists
    auto_deploy_env_id UUID,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE webhook_deliveries (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    provider VARCHAR(32) NOT NULL
        CHECK (provider IN ('GITHUB', 'JENKINS')),
    delivery_id VARCHAR(128) NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    signature_valid BOOLEAN NOT NULL,
    status VARCHAR(32) NOT NULL
        CHECK (status IN ('ACCEPTED', 'DUPLICATE', 'REJECTED')),
    payload_hash VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_webhook_deliveries_provider_delivery UNIQUE (provider, delivery_id)
);

CREATE TABLE idempotency_keys (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    actor_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    endpoint VARCHAR(255) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_status INT NOT NULL,
    response_body JSONB,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_idempotency_workspace_endpoint_key UNIQUE (workspace_id, endpoint, idempotency_key)
);
