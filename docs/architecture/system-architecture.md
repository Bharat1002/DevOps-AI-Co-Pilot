# System Architecture — DevOps AI Co-Pilot

## 1. Architectural Philosophy & Non-Negotiable Invariants

1. **AI Advises; Control Plane Executes:** The FastAPI AI service classifies failures, drafts configs, answers read-only operational questions, and calculates pre-deploy risk scores, but holds **zero** database, GitHub, Jenkins, or Docker credentials and never mutates state.
2. **Evidence Grounding:** Every AI RCA probable cause must cite verifiable `evidence_id` values present in the redacted input bundle. Uncited or fabricated citations trigger 1 repair retry and then fail over to the deterministic `RuleBasedFallbackAnalyzer`.
3. **Human-in-the-Loop Mutations:** Rollbacks, pipeline triggers, and config drafts enforce workspace RBAC, explicit human confirmation, `Idempotency-Key` deduplication, and immutable audit logging.
4. **Zero-Downtime AI Degradation:** If the LLM provider times out, hits workspace token quotas, or is unreachable, CI/CD orchestration, deployment verification, and rule-based triage continue uninterrupted (`COMPLETED_FALLBACK`).
5. **Single Source of Truth:** PostgreSQL 18 (with native `uuidv7()` PKs and transactional outbox) is the durable system of record. Valkey 9.2 is strictly ephemeral (SSE fan-out, rate limits, daily token quotas).

---

## 2. High-Level Topology

```mermaid
flowchart LR
    U["Engineer Browser"] -->|HTTPS TLS 1.2/1.3| NGINX["Nginx Reverse Proxy\n(80/443 + Security Headers)"]
    NGINX --> FE["Next.js 16.5 Console\n(App Router + proxy.ts)"]
    NGINX --> BE["Spring Boot 4.1 Control Plane\n(Java 25 LTS + Virtual Threads)"]
    NGINX --> GRAF["Grafana 13\n(3 Provisioned Dashboards)"]

    BE --> DB[("PostgreSQL 18\n23 Tables + Outbox")]
    BE --> VK[("Valkey 9.2\nSSE Pub/Sub + Token Quota")]
    BE --> ART[("Artifact Volume\nGzipped Logs")]

    BE <-->|Signed Webhooks + REST| GH["GitHub API"]
    BE <-->|HMAC Callbacks + REST| J["Jenkins LTS\n(JCasC + Shared Lib)"]
    BE -->|Scoped Docker API| DSP["Docker Socket Proxy\n(copilot.managed=true only)"]
    BE -->|PromQL Windows| P["Prometheus 3\n+ Alert Rules"]
    BE -->|X-Internal-Service-Token| AI["FastAPI AI Engine\n(Zero Infra Creds)"]

    J -->|Push sha256 Digest| REG["OCI Registry v3\n(registry:3)"]
    DSP --> APP["Managed Containers\n(sample-app)"]
    P --> BE
    P --> AI
    P --> CAD["cAdvisor"]
    P --> APP
    GRAF --> P
    AI -->|HTTPS Egress Only| LLM["Gemini / OpenAI / Mock"]
```

---

## 3. Docker Network Isolation Zones

| Network | Mode | Attached Services | Purpose |
| :--- | :--- | :--- | :--- |
| `edge-net` | Bridge | `nginx`, `frontend`, `backend`, `grafana` | Public HTTPS ingress termination & UI/API proxy |
| `internal-net` | **`internal: true`** (no internet) | `postgres`, `valkey`, `backend`, `ai-service`, `docker-socket-proxy` | Private control-plane DB, cache, socket proxy & internal AI RPC |
| `ai-egress-net` | Bridge | `ai-service` | Isolated outbound HTTPS to LLM APIs only |
| `ci-net` | Bridge | `backend`, `jenkins`, `registry` | CI build triggering, signed callbacks, and OCI image push/pull |
| `observability-net` | Bridge | `backend`, `ai-service`, `prometheus`, `cadvisor`, `grafana`, deployed `sample-app` | Prometheus metrics scraping & Grafana queries |

---

## 4. Core End-to-End Request Flows

### 4.1 Signed Webhook -> Transactional Outbox -> Jenkins -> Deployment -> RCA
1. GitHub sends `POST /api/v1/webhooks/github` (`<= 1 MB`, `X-Hub-Signature-256`, `X-GitHub-Delivery`).
2. `GitHubWebhookService` verifies HMAC in constant time, inserts a unique delivery record, creates `pipeline_executions` (`QUEUED`), and atomically inserts `TRIGGER_JENKINS` into `outbox_events`.
3. `OutboxDispatcher` claims rows via `FOR UPDATE SKIP LOCKED`, triggers Jenkins with `EXECUTION_ID`, and retries with exponential backoff (moving poisoned events to `DEAD_LETTER` after 5 attempts).
4. Jenkins executes `Jenkinsfile`, pushes an immutable `sha256` digest to `registry:3`, and calls `POST /api/v1/webhooks/jenkins` (signed + `+-300s` replay window). A 60-second `JenkinsReconciliationWorker` recovers any dropped callback.
5. On failure, `EvidenceBundlerService` extracts bounded (`<= 16 KB`), anchor-windowed, **Layer 1 secret-redacted** excerpts into `investigation_evidence` and enqueues `ANALYZE_INVESTIGATION`.
6. `AnalyzeInvestigationOutboxHandler` sends the redacted bundle to FastAPI `/internal/v1/investigations/analyze` (which runs **Layer 2 redaction**, XML untrusted-data wrapping, Pydantic v2 validation, and citation referential checks) and persists the grounded RCA in `ai_analyses`.

### 4.2 Constrained Control-Plane-Mediated NL Assistant
1. User submits a question to `POST /api/v1/workspaces/{wid}/assistant/query`.
2. Control plane forwards the question to FastAPI `/internal/v1/assistant/plan` -> receives `0..3` allowlisted read-only tool calls (`list_deployments`, `list_pipeline_executions`, `list_investigations`, `get_dora_summary`).
3. `AssistantToolExecutor` executes every tool **strictly scoped to the caller's verified `workspaceId`** (rejecting any non-allowlisted tool).
4. Control plane sends the fetched records to FastAPI `/internal/v1/assistant/synthesize` -> persists the cited markdown answer in `assistant_queries`.

---

## 5. Modular Resource Budget

| Compose Profile | Services | Memory Budget |
| :--- | :--- | :--- |
| `infra` | `postgres:18.7`, `valkey:9.2`, `registry:3` | ~0.9 GB |
| `ci` | `jenkins` (`-Xmx1024m`), `docker-socket-proxy` | ~1.6 GB |
| `monitoring` | `prometheus`, `cadvisor`, `grafana` | ~1.3 GB |
| `app` | `backend`, `ai-service`, `frontend`, `nginx` (prod) | ~1.9 GB |
| **Full Stack Total** | **All profiles** | **~5.7 GB** (fits comfortably in 8 GB RAM) |
