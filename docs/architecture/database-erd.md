# Database Entity-Relationship Diagram (PostgreSQL 18)

All 23 relational tables are managed exclusively via Flyway migrations (`V1` through `V6`) using PostgreSQL 18 native time-ordered `uuidv7()` primary keys (`backend/src/main/resources/db/migration/`).

```mermaid
erDiagram
    users ||--o{ refresh_tokens : owns
    users ||--o{ workspace_members : belongs_to
    workspaces ||--o{ workspace_members : has
    workspaces ||--o{ projects : contains
    workspaces ||--o{ integrations : configures
    workspaces ||--o{ audit_events : records
    workspaces ||--o{ idempotency_keys : guards
    workspaces ||--o{ assistant_queries : logs
    workspaces ||--o{ ai_config_drafts : drafts

    projects ||--o{ repositories : imports
    projects ||--o{ environments : defines
    integrations ||--o{ repositories : authenticates

    repositories ||--o{ pipeline_mappings : routes
    environments ||--o{ pipeline_mappings : auto_deploys
    repositories ||--o{ pipeline_executions : runs
    pipeline_mappings ||--o{ pipeline_executions : triggers
    pipeline_executions ||--o{ pipeline_stage_executions : tracks
    pipeline_executions ||--o{ deployments : produces

    environments ||--o{ deployments : hosts
    deployments ||--o{ deployment_health_checks : verifies
    deployments ||--o{ metric_snapshots : captures

    pipeline_executions ||--o{ investigations : investigates
    deployments ||--o{ investigations : investigates
    investigations ||--o{ investigation_evidence : collects
    investigations ||--o{ ai_analyses : produces
    repositories ||--o{ ai_config_drafts : targets
```

## Migration Inventory (`V1`–`V6`)

| Migration | Tables / Objects Created | Key Concurrency & Integrity Constraints |
| :--- | :--- | :--- |
| `V1__auth_workspaces_and_audit.sql` | `users`, `refresh_tokens`, `workspaces`, `workspace_members`, `projects`, `audit_events`, `idempotency_keys` | Unique `users.email`, token family tracking (`token_family_id`, `revoked_at`), append-only audit trail |
| `V2__integrations_repositories_and_webhooks.sql` | `integrations`, `repositories`, `pipeline_mappings`, `webhook_deliveries` | AES-256-GCM vault columns (`encrypted_secret`, `iv`, `key_version`), unique `(provider, delivery_id)` |
| `V3__pipelines_and_outbox.sql` | `pipeline_executions`, `pipeline_stage_executions`, `outbox_events` | Optimistic locking (`version`), outbox state machine (`PENDING`, `PROCESSING`, `COMPLETED`, `DEAD_LETTER`) |
| `V4__deployments_and_telemetry.sql` | `environments`, `deployments`, `deployment_health_checks`, `metric_snapshots` | Immutable `image_digest`, `rollback_of_deployment_id` self-FK |
| `V5__investigations_and_ai.sql` | `investigations`, `investigation_evidence`, `ai_analyses`, `ai_config_drafts`, `assistant_queries` | Unique `(investigation_id, evidence_code)` grounding key, JSONB structured RCA & lint findings |
| `V6__performance_and_concurrency_indexes.sql` | Partial unique & operational indexes | **Single active deployment lock per environment** (`WHERE status IN ('PENDING','DEPLOYING','VERIFYING')`), `outbox_events` polling index for `FOR UPDATE SKIP LOCKED`, `error_fingerprint` similarity index |
