# DevOps AI Co-Pilot

An end-to-end **AI-assisted DevOps Control Plane** unifying **GitHub repositories**, **Jenkins CI/CD pipelines**, **scoped Docker runtime deployments**, and **Prometheus/Grafana observability** — paired with an **isolated, evidence-grounded, guardrail-enforced AI investigation engine**.

> **Core Architectural Invariant — _AI Advises; Control Plane Executes_:**  
> The Python/FastAPI AI microservice holds **zero** database, GitHub, Jenkins, or Docker credentials and never mutates infrastructure. Every AI probable cause must cite verifiable, secret-redacted `evidence_id` records; every state mutation (pipeline trigger, rollback, config draft) enforces workspace RBAC, CSRF/idempotency protection, human confirmation, and immutable audit logging.

---

## Table of Contents

- [Visual Demo & Product Walkthrough](#visual-demo--product-walkthrough)
- [System Architecture](#system-architecture)
- [Core Engineering Highlights](#core-engineering-highlights)
- [Real-World Usage: Creating a Live GitHub + Jenkins Pipeline](#real-world-usage-creating-a-live-github--jenkins-pipeline)
- [Local Development Quickstart](#local-development-quickstart)
- [Cloud VM Production TLS Deployment](#cloud-vm-production-tls-deployment)
- [Security, Testing & Quality Gates](#security-testing--quality-gates)
- [Architecture & Operations Documentation](#architecture--operations-documentation)

---

## Visual Demo & Product Walkthrough

> All screenshots below were captured directly from a running instance (Spring Boot 4.1 + PostgreSQL 18 + Valkey 9.2 + FastAPI AI Engine + Next.js 16.5 Console).

### 1. Delivery Overview & DORA Metrics (`/overview`)
Real-time 30-day **DORA metrics** (Deployment Frequency, Change Failure Rate, Mean Lead Time for Changes, Mean Time to Recovery) alongside recent pipeline executions and completed AI root-cause investigations, scoped to the active workspace & project.

![Delivery Overview & DORA Metrics](./docs/screenshots/01-overview-dora.png)

---

### 2. Pipelines, Stage Timelines & Live SSE Log Streaming (`/pipelines`)
Trigger Jenkins builds on demand or via signed GitHub webhooks, inspect per-stage execution status & durations (`Checkout → Unit Tests → Docker Build & Push`), rerun builds idempotently, and stream live build console output over **Valkey Pub/Sub → Spring Boot `SseEmitter`**.

![Pipelines & Live Build Console (SSE)](./docs/screenshots/02-pipelines-logs.png)

---

### 3. Scoped Docker Deployments & Stage A Predictive Risk Scorer (`/deployments`)
Every deployment pins an **immutable `sha256` OCI image digest** through a least-privilege `docker-socket-proxy` (enforcing `copilot.managed=true` and `Privileged=false`). Operators can inspect the explainable **Stage A Predictive Risk Score** (commit breadth, diff churn, branch failure streak, config change weight, environment weight), download **Markdown/JSON Deployment Reports**, or trigger an **Approval-Gated Rollback**.

![Deployments & Stage A Predictive Risk Assessment](./docs/screenshots/03-deployments-risk.png)

---

### 4. Evidence-Cited AI Root-Cause Analysis Drawer (`/deployments` → Inspect RCA)
When a build or deployment fails, the control plane extracts a bounded (`≤ 16 KB`), anchor-windowed, **dual-layer secret-redacted** evidence bundle (`ev-log-*`, `ev-health-*`, `ev-prom-*`) and runs structured RCA via the isolated FastAPI service. Every probable cause cites verifiable evidence chips, explicitly labels *"AI Heuristic Assessment"* and limitations, and automatically degrades to a deterministic `RuleBasedFallbackAnalyzer` if the LLM provider is unreachable.

![Evidence-Cited AI Root-Cause Analysis Drawer](./docs/screenshots/04-rca-evidence-drawer.png)

---

### 5. AI Config Drafter with Side-by-Side Diff & Static Lint (`/configs`)
Detects repository stack (Java/Spring Boot, Python/FastAPI, Node.js/Next.js, Go), drafts hardened **multi-stage non-root `Dockerfile`s** (`USER appuser`, pinned base tags, `HEALTHCHECK`) and declarative **`Jenkinsfile`s**, renders a **unified line-by-line diff** against any existing file, and validates every draft through a **Hadolint-compatible static linter** (`DL3002`, `DL3006`, `DL3007`, `DL3020`, `DL3025`, `SEC002`).

![AI Config Drafter & Static Linter](./docs/screenshots/05-config-drafter.png)

---

### 6. Constrained Control-Plane-Mediated AI Assistant (`/assistant`)
Answers natural-language operational questions (e.g., *"Which deployments failed in staging this week and why?"*) via a two-phase control-plane loop: FastAPI plans `0..3` **strictly allowlisted read-only tool calls** → Spring Boot executes them **strictly scoped to the caller's verified `workspaceId`** → FastAPI synthesizes a grounded answer with clickable links to cited deployments and investigations.

![Constrained AI Co-Pilot Assistant](./docs/screenshots/06-ai-assistant.png)

---

### 7. Immutable Security Audit Trail (`/audit`)
Every workspace creation, integration vault update, repository import, pipeline mapping, config draft, assistant query, and human-approved rollback is recorded in an append-only `audit_events` log tagged with end-to-end `X-Correlation-Id` tracing.

![Immutable Audit Trail](./docs/screenshots/07-audit-trail.png)

---

## System Architecture

```mermaid
flowchart LR
    U["Engineer Browser"] -->|HTTPS TLS 1.2/1.3| NGINX["Nginx Reverse Proxy\n(80/443 + CSP/HSTS + Rate Limits)"]
    NGINX --> FE["Next.js 16.5 Console\n(App Router + proxy.ts + Tailwind v4)"]
    NGINX --> BE["Spring Boot 4.1 Control Plane\n(Java 25 LTS + Virtual Threads)"]
    NGINX --> GRAF["Grafana 13\n(3 Auto-Provisioned Dashboards)"]

    BE --> DB[("PostgreSQL 18\n23 Flyway Tables + uuidv7() + Outbox")]
    BE --> VK[("Valkey 9.2\nSSE Pub/Sub + Daily Token Quota")]
    BE --> ART[("Artifact Volume\nGzipped Build Logs")]

    BE <-->|Signed Webhooks + REST| GH["GitHub API"]
    BE <-->|HMAC Callbacks + REST| J["Jenkins LTS\n(JCasC + Shared Lib)"]
    BE -->|Scoped HTTP API| DSP["Docker Socket Proxy\n(copilot.managed=true only)"]
    BE -->|PromQL Windows| P["Prometheus 3\n+ Alert Rules"]
    BE -->|internal-net + Service Token| AI["FastAPI AI Service\n(Zero DB/Infra Creds)"]

    J -->|Push sha256 Digest| REG["OCI Registry v3\n(registry:3)"]
    DSP --> APP["Managed Containers"]
    P --> BE
    P --> AI
    P --> CAD["cAdvisor"]
    P --> APP
    GRAF --> P
    AI -->|HTTPS Egress Only| LLM["Gemini / OpenAI / Mock"]
```

---

## Core Engineering Highlights

| Layer | Technologies & Patterns |
| :--- | :--- |
| **Control Plane (`backend/`)** | **Spring Boot 4.1.x**, Java 21+ local / **Java 25 LTS** Docker, Virtual Threads, **PostgreSQL 18** (`uuidv7()`, 23 Flyway-managed tables `V1`–`V6`), partial unique active-deployment lock, `FOR UPDATE SKIP LOCKED` Transactional Outbox with exponential backoff + DLQ + 60s stale-lock sweeper, declarative `@HttpExchange` clients + Resilience4j Circuit Breakers, OpenAPI 3.1. |
| **Security & Multi-Tenancy** | `HttpOnly` + `SameSite=Lax` + `Secure` (prod) JWT cookies, rotating DB refresh tokens with reuse-family revocation, Double-Submit CSRF (`XSRF-TOKEN` / `X-XSRF-TOKEN`), 4-role Workspace RBAC (`ADMIN > DEVOPS_ENGINEER > DEVELOPER > VIEWER`), **AES-256-GCM Integration Vault** with AAD (`workspaceId:integrationId`), SSRF private/metadata IP guard, constant-time HMAC-SHA256 webhooks with replay window, production `COPILOT_ALLOW_PUBLIC_REGISTRATION=false` lock. |
| **Isolated AI Engine (`ai-service/`)** | **FastAPI** + Pydantic v2 (Python 3.12+ local / **Python 3.14** Docker), zero DB/infra credentials, **dual-layer fail-closed secret redaction** (Spring Boot L1 + FastAPI L2 with `ai_redaction_leak_caught_total` Prometheus alert), XML `<untrusted_evidence>` prompt-injection isolation, `evidence_id` citation referential validator + repair retry, deterministic `RuleBasedFallbackAnalyzer`, 12-case Golden Eval harness. |
| **Developer Console (`frontend/`)** | **Next.js 16.5** App Router, React 19, TypeScript strict, **Tailwind CSS v4**, `proxy.ts` auth boundary, TanStack Query, live SSE terminal, safe plain-text AI rendering (zero `dangerouslySetInnerHTML`). |
| **CI/CD & Observability (`infrastructure/`)** | Custom **Jenkins LTS (JCasC)** with auto-seeded service token and `copilotNotify` Groovy shared library, CNCF `registry:3`, `tecnativa/docker-socket-proxy`, **Prometheus 3** + `copilot-platform-alerts`, **cAdvisor**, **3 auto-provisioned Grafana 13 dashboards** (*Platform Health*, *DORA Metrics*, *AI Operations*), and root `Jenkinsfile` dogfooding pipeline (**Gitleaks** + **Hadolint** + **Trivy** `CRITICAL` CVE gate). |

---

## Real-World Usage: Creating a Live GitHub + Jenkins Pipeline

Follow these 6 steps to wire **any real GitHub repository** into DevOps AI Co-Pilot so every `git push` automatically runs Jenkins CI, builds & pushes an immutable container digest, deploys to your managed environment, tracks DORA metrics, and triggers AI Root-Cause Analysis on failures.

### Step 1 — Enable Real AI (Gemini or OpenAI)
By default `.env` uses `AI_PROVIDER=mock` ($0 deterministic mode for demos/CI). To switch to live Gemini or OpenAI analysis:
```bash
nano .env
# Set:
#   AI_PROVIDER=gemini            # or: openai
#   AI_MODEL_NAME=gemini-2.5-flash
#   GEMINI_API_KEY=your_api_key   # or OPENAI_API_KEY=...
docker compose -f docker-compose.yml -f docker-compose.prod.yml --profile app up -d --force-recreate ai-service
```

### Step 2 — Connect Your GitHub Repo & Jenkins Mapping (One Command)
Create a GitHub Personal Access Token (`repo` scope) and run [scripts/connect-github-repo.sh](./scripts/connect-github-repo.sh) on your server:
```bash
chmod +x scripts/connect-github-repo.sh
./scripts/connect-github-repo.sh \
  --url https://your-domain.dev \
  --email you@example.com \
  --owner YOUR_GITHUB_USERNAME \
  --repo YOUR_REPO_NAME \
  --branch main \
  --jenkins-job YOUR_REPO_NAME-pipeline
```
This script securely:
1. Encrypts and stores your GitHub PAT + auto-generated Webhook Secret in the **AES-256-GCM Integration Vault** (`POST /api/v1/workspaces/{wid}/integrations`).
2. Registers the **Jenkins** integration using Jenkins' auto-seeded service token (`/var/jenkins_home/copilot-service-token`).
3. Imports your GitHub repository (`POST /api/v1/projects/{pid}/repositories/import`).
4. Maps your branch (`main`) to your Jenkins job & auto-deploy environment (`POST /api/v1/repositories/{rid}/mappings`).

### Step 3 — Add a `Dockerfile` and Declarative `Jenkinsfile` to Your Repo
You can generate both inside the Co-Pilot UI at **`/configs`** (**Config Drafter**), or add this `Jenkinsfile` at the root of your repository (see [sample-app/Jenkinsfile](./sample-app/Jenkinsfile) for a working reference):

```groovy
@Library('copilot-shared-lib') _

pipeline {
  agent any

  parameters {
    string(name: 'EXECUTION_ID', defaultValue: '', description: 'Control plane execution UUID')
    string(name: 'GIT_BRANCH', defaultValue: 'main', description: 'Branch to build')
    string(name: 'COMMIT_SHA', defaultValue: '', description: 'Git commit SHA')
  }

  environment {
    REGISTRY  = "${env.DOCKER_REGISTRY_URL ?: 'registry:5000'}"
    IMAGE     = 'your-service-name'
    IMAGE_TAG = "${params.COMMIT_SHA ? params.COMMIT_SHA.take(12) : env.BUILD_NUMBER}"
  }

  stages {
    stage('Checkout') {
      steps { checkout scm }
    }
    stage('Test') {
      steps { sh 'npm test' } // or ./mvnw -B test / pytest -v / go test ./...
    }
    stage('Build & Push Image') {
      steps {
        script {
          def ref = "${env.REGISTRY}/${env.IMAGE}:${env.IMAGE_TAG}"
          sh "docker build -t ${ref} ."
          sh "docker push ${ref}"
          env.IMAGE_DIGEST = sh(
            script: "docker inspect --format='{{index .RepoDigests 0}}' ${ref} | awk -F@ '{print \$2}'",
            returnStdout: true
          ).trim()
        }
      }
    }
  }

  post {
    success {
      copilotNotify(executionId: params.EXECUTION_ID, status: 'SUCCEEDED', imageDigest: env.IMAGE_DIGEST ?: '')
    }
    failure {
      copilotNotify(executionId: params.EXECUTION_ID, status: 'FAILED', imageDigest: '')
    }
  }
}
```

### Step 4 — Create the Pipeline Job in Jenkins
In Jenkins (`http://localhost:8081` locally, or via SSH port-forward `ssh -L 8081:127.0.0.1:8081` on your cloud VM):
1. Click **New Item** → enter the exact job name passed to `--jenkins-job` (e.g., `YOUR_REPO_NAME-pipeline`) → select **Pipeline** → **OK**.
2. Check **This project is parameterized** and add 3 **String Parameters**:
   - `EXECUTION_ID` (default empty)
   - `GIT_BRANCH` (default `main`)
   - `COMMIT_SHA` (default empty)
3. Under **Pipeline**:
   - **Definition:** `Pipeline script from SCM`
   - **SCM:** `Git`
   - **Repository URL:** `https://github.com/YOUR_GITHUB_USERNAME/YOUR_REPO_NAME.git` *(add GitHub PAT credentials if private)*
   - **Branch Specifier:** `*/${GIT_BRANCH}`
   - **Script Path:** `Jenkinsfile`
4. Click **Save**.

### Step 5 — Configure the Webhook on GitHub
In your GitHub repository → **Settings → Webhooks → Add webhook**:
- **Payload URL:** `https://your-domain.dev/api/v1/webhooks/github`
- **Content type:** `application/json`
- **Secret:** paste the exact `Secret` printed by `scripts/connect-github-repo.sh`
- **Events:** `push` (and optionally `pull_request`)
- Click **Add webhook** and verify the initial `ping` returns HTTP `200`.

### Step 6 — Push Code & Operate End-to-End
1. Run `git push origin main` on your repository.
2. Co-Pilot verifies `X-Hub-Signature-256`, deduplicates `X-GitHub-Delivery`, enqueues `TRIGGER_JENKINS` in PostgreSQL's transactional outbox, and triggers your Jenkins job.
3. Watch live SSE console logs on **`/pipelines`**, inspect the deployed `sha256` digest & Stage A **Risk** score on **`/deployments`**, inspect evidence-cited AI RCA on any build/health failure, or click **Rollback** to restore the previous healthy digest with an immutable audit event.

---

## Local Development Quickstart

```powershell
# 1. Copy environment template
Copy-Item .env.example .env

# 2. Boot infrastructure, CI, and monitoring stacks (~3.8 GB RAM)
docker compose --profile infra --profile ci --profile monitoring up -d

# 3. Start Backend (:8080), AI Service (:8000), and Frontend (:3000)
#    (or run all containers together with `--profile app`)
cd backend    && ./mvnw spring-boot:run
cd ai-service && uvicorn app.main:app --reload --port 8000
cd frontend   && npm install && npm run dev

# 4. Seed demo workspace, deployments, and a live AI RCA investigation
.\scripts\seed-demo.ps1
```

Sign in at `http://localhost:3000/login` (`demo@copilot.dev` / `DemoPass123!`) and inspect provisioned dashboards in Grafana at `http://localhost:3001`.

---

## Cloud VM Production TLS Deployment

Designed to run on any single `2–4 vCPU / 8–16 GB RAM` Linux VM (GCP Compute Engine, Hetzner Cloud, AWS EC2, DigitalOcean, Oracle Cloud) — total full-stack budget **~5.7 GB RAM**:

```bash
git clone https://github.com/Bharat1002/DevOps-AI-Co-Pilot.git ~/devops-ai-copilot
cd ~/devops-ai-copilot && chmod +x scripts/*.sh

sudo ./scripts/gcp-bootstrap-vm.sh                                    # Docker, 2 GB swap, UFW (22/80/443)
./scripts/generate-prod-env.sh copilot.yourdomain.dev you@email.com   # Cryptographic random secrets + Secure cookies
./scripts/init-tls.sh                                                 # Let's Encrypt TLS certificate

docker compose -f docker-compose.yml -f docker-compose.prod.yml \
  --profile infra --profile ci --profile monitoring --profile app up -d --build
```

Production overrides in [docker-compose.prod.yml](./docker-compose.prod.yml):
- Strips **all** direct host ports for PostgreSQL, Valkey, Registry, Jenkins, FastAPI, Prometheus, cAdvisor, Grafana, Backend, and Frontend (only Nginx `80`/`443` is exposed).
- Enforces `COPILOT_COOKIE_SECURE=true`, `COPILOT_ALLOW_PUBLIC_REGISTRATION=false` (hides **Create Account** UI and returns `403` on public signup attempts), and disables public Swagger UI.
- Includes daily PostgreSQL backup & restore verification scripts ([scripts/backup-postgres.sh](./scripts/backup-postgres.sh), [scripts/verify-backup-restore.sh](./scripts/verify-backup-restore.sh)).

---

## Security, Testing & Quality Gates

| Suite | Command | Verified Coverage |
| :--- | :--- | :--- |
| **Backend Integration & Security** | `cd backend && ./mvnw -B test` | **35 tests** (JUnit 5 + Spring Security + Testcontainers 2.0 PostgreSQL 18 + WireMock): Flyway `V1–V6`, refresh-token reuse revocation, 4-role RBAC matrix, AES-256-GCM vault tamper detection, SSRF guard (`169.254.169.254`, `metadata.google.internal`, private CIDRs), webhook replay/HMAC rejection, `SKIP LOCKED` outbox retry & DLQ, rollbacks, NL assistant isolation, config drafts, registration lockdown. |
| **AI Service & Golden Evals** | `cd ai-service && pytest -v && python evals/run_evals.py` | **14 Pytest tests + 12/12 Golden Evals:** `100%` Pydantic schema pass, `100%` citation grounding, `0%` secret leaks, `100%` prompt-injection resistance, clean LLM-outage fallback, Hadolint-compatible static linter. |
| **Frontend Checks** | `cd frontend && npm run typecheck && npm test && npm run build` | TypeScript strict typecheck, Vitest (`proxy.ts` + CSRF/API client), Next.js 16.5 Turbopack production build (10 routes). |
| **CI Dogfooding (`Jenkinsfile`)** | Root [Jenkinsfile](./Jenkinsfile) | Parallel test gates + pinned **Gitleaks** ([.gitleaks.toml](./.gitleaks.toml)) + **Hadolint** (0 findings across all 4 non-root Dockerfiles) + **Trivy** `CRITICAL` CVE gate. |

---

## Architecture & Operations Documentation

- [System Architecture & Network Trust Zones](./docs/architecture/system-architecture.md)
- [STRIDE Threat Model & Security Controls](./docs/architecture/threat-model.md)
- [PostgreSQL 18 Entity-Relationship Diagram (23 Tables)](./docs/architecture/database-erd.md)
- [Architecture Decision Records (ADR-001 through ADR-011)](./docs/decisions/README.md)
- [Operations, Cloud TLS Deployment & Demo Runbook](./docs/demo/demo-runbook.md)
