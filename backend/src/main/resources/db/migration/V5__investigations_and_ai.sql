-- V5: AI Investigations, Grounded Evidence, Analyses, Config Drafts & NL Assistant History

CREATE TABLE investigations (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    execution_id UUID REFERENCES pipeline_executions (id) ON DELETE SET NULL,
    deployment_id UUID REFERENCES deployments (id) ON DELETE SET NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN (
            'PENDING', 'COLLECTING_EVIDENCE', 'ANALYZING',
            'COMPLETED', 'COMPLETED_FALLBACK', 'FAILED'
        )),
    failure_category VARCHAR(64),
    severity VARCHAR(32),
    error_fingerprint VARCHAR(64),
    rollback_recommended BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ
);

CREATE TABLE investigation_evidence (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    evidence_code VARCHAR(64) NOT NULL,
    investigation_id UUID NOT NULL REFERENCES investigations (id) ON DELETE CASCADE,
    source_type VARCHAR(32) NOT NULL
        CHECK (source_type IN (
            'PIPELINE_LOG', 'CONTAINER_LOG', 'COMMIT_DIFF',
            'PROMETHEUS_METRIC', 'HEALTH_CHECK'
        )),
    source_ref VARCHAR(255) NOT NULL,
    redacted_excerpt TEXT NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_investigation_evidence_code UNIQUE (investigation_id, evidence_code)
);

CREATE TABLE ai_analyses (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    investigation_id UUID NOT NULL REFERENCES investigations (id) ON DELETE CASCADE,
    analysis_mode VARCHAR(32) NOT NULL
        CHECK (analysis_mode IN ('LLM', 'RULE_BASED_FALLBACK')),
    provider VARCHAR(64) NOT NULL,
    model VARCHAR(128) NOT NULL,
    prompt_version VARCHAR(32) NOT NULL,
    structured_json JSONB NOT NULL,
    prompt_tokens INT NOT NULL DEFAULT 0,
    completion_tokens INT NOT NULL DEFAULT 0,
    estimated_cost_usd NUMERIC(10, 6) NOT NULL DEFAULT 0,
    latency_ms INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE ai_config_drafts (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    repository_id UUID NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    requested_by_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    artifact_type VARCHAR(32) NOT NULL
        CHECK (artifact_type IN ('DOCKERFILE', 'JENKINSFILE')),
    detected_stack_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    generated_content TEXT NOT NULL,
    lint_passed BOOLEAN NOT NULL DEFAULT FALSE,
    lint_findings_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    status VARCHAR(32) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'VALIDATED', 'DISCARDED')),
    tokens_used INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE assistant_queries (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    question_text TEXT NOT NULL,
    tools_invoked_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    answer_markdown TEXT NOT NULL,
    cited_resource_ids_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    tokens_used INT NOT NULL DEFAULT 0,
    latency_ms INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
