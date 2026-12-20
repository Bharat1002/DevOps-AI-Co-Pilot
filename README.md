# DevOps AI Co-Pilot

An AI-assisted DevOps control plane unifying **GitHub repositories**, **Jenkins CI/CD pipelines**, **scoped Docker runtime deployments**, and **Prometheus/Grafana observability**, paired with an **isolated, evidence-grounded, guardrail-enforced AI investigation engine**.

> **Core Invariant:** *AI Advises; Control Plane Executes.* The AI microservice holds **zero** database, GitHub, Jenkins, or Docker credentials and never mutates infrastructure directly.

---

## Key Capabilities

- **Secure Multi-Tenant Control Plane (`backend/`):** Spring Boot `4.1.x` (Java 21+ local / Java 25 LTS Docker), Virtual Threads, PostgreSQL 18 (`uuidv7()`, 23 Flyway-managed tables), `HttpOnly` cookie JWT + rotating DB refresh tokens with reuse-family revocation, Double-Submit CSRF, 4-role Workspace RBAC, AES-256-GCM integration vault, SSRF guard, and immutable audit trail.
- **Reliable CI/CD Orchestration (`infrastructure/jenkins/`, `sample-app/`):** JCasC Jenkins LTS with HMAC-signed callbacks, `FOR UPDATE SKIP LOCKED` Transactional Outbox with exponential retry & DLQ, 60-second dropped-callback reconciler, gzipped log archival, and local OCI `registry:3` immutable `sha256` image digests.
- **Scoped Runtime Deployments & Rollbacks:** Least-privilege `docker-socket-proxy` adapter enforcing `copilot.managed=true` and `Privileged=false`, single-active-deployment DB concurrency lock, post-deploy health prober, Stage A explainable predictive risk scorer, downloadable JSON/Markdown deployment reports, and RBAC/confirmation/idempotency-gated rollbacks.
- **Isolated AI Intelligence Engine (`ai-service/`):** FastAPI + Pydantic v2 (Python 3.12+ local / Python 3.14 Docker) with dual-layer fail-closed secret redaction (Spring Boot L1 + FastAPI L2), XML untrusted-data prompt isolation, `evidence_id` citation referential validation + repair retry, deterministic `RuleBasedFallbackAnalyzer`, constrained read-only NL assistant, AI `Dockerfile`/`Jenkinsfile` drafter with static Hadolint-compatible linting, and a 12-case golden evaluation suite.
- **Modern Developer Console & Observability (`frontend/`, `infrastructure/`):** Next.js 16.5 App Router (`proxy.ts` auth boundary, Tailwind CSS v4, TanStack Query) featuring DORA metrics, live SSE build logs (Valkey Pub/Sub), clickable RCA evidence drawer, rollback confirmation modal, Config Drafter diff/lint viewer, AI Assistant chat, Audit viewer, Prometheus alert rules, and 3 auto-provisioned Grafana dashboards.

---

## Documentation

- [System Architecture & Network Topology](./docs/architecture/system-architecture.md)
- [Threat Model & Security Controls](./docs/architecture/threat-model.md)
- [PostgreSQL 18 Entity-Relationship Diagram (23 Tables)](./docs/architecture/database-erd.md)
- [Architecture Decision Records (ADR-001 through ADR-011)](./docs/decisions/README.md)
- [Operations, Cloud TLS Deployment & Demo Runbook](./docs/demo/demo-runbook.md)

---

## Quickstart (Local Development)

1. **Configure environment:**
   ```powershell
   Copy-Item .env.example .env
   ```
2. **Start infrastructure, CI, and monitoring stacks:**
   ```powershell
   docker compose --profile infra --profile ci --profile monitoring up -d
   docker compose --profile infra --profile ci --profile monitoring ps
   ```
3. **Run services locally (or run the containerized `app` profile):**
   - **Backend (`:8080`):** `cd backend && ./mvnw spring-boot:run`
   - **AI Service (`:8000`):** `cd ai-service && uvicorn app.main:app --reload --port 8000`
   - **Frontend (`:3000`):** `cd frontend && npm install && npm run dev`
4. **Seed demo workspace & data:**
   ```powershell
   .\scripts\seed-demo.ps1
   ```
   Sign in at `http://localhost:3000/login` (`admin@copilot.dev` / `AdminPass123!`) and inspect Grafana at `http://localhost:3001`.

---

## Cloud VM Production TLS Deployment

All production configs are cloud-agnostic (GCP Compute Engine, Hetzner Cloud, AWS EC2, DigitalOcean, Oracle Cloud) and require only a single `2–4 vCPU / 8–16 GB RAM` Linux VM:

```bash
cp .env.prod.example .env      # fill DOMAIN, CERTBOT_EMAIL, and strong secrets
./scripts/init-tls.sh          # issue Let's Encrypt certificate
docker compose -f docker-compose.yml -f docker-compose.prod.yml \
  --profile infra --profile ci --profile monitoring --profile app up -d --build
```

See [docs/demo/demo-runbook.md](./docs/demo/demo-runbook.md) for firewall rules, daily PostgreSQL backup/restore scripts, and Scenarios A–E walkthroughs.

---

## Connect Your Own Real GitHub Repository (End-to-End Real-World Usage)

Use this workflow to attach any real GitHub repository so every `git push` automatically runs Jenkins CI, builds & pushes an immutable container digest, deploys to your managed environment, collects Prometheus telemetry, and runs evidence-cited AI Root-Cause Analysis on any failure.

### 1. Enable Real AI (Gemini or OpenAI)
By default `.env` uses `AI_PROVIDER=mock` ($0 deterministic mode). Switch to real AI on your server:
```bash
nano .env
# Set:
#   AI_PROVIDER=gemini          # or: openai
#   AI_MODEL_NAME=gemini-2.5-flash
#   GEMINI_API_KEY=your_api_key # or OPENAI_API_KEY=...
docker compose -f docker-compose.yml -f docker-compose.prod.yml --profile app up -d --force-recreate ai-service
```

### 2. Connect Your GitHub Repo + Jenkins Mapping (One Command)
Create a GitHub Personal Access Token (fine-grained or classic `repo` scope) and run [scripts/connect-github-repo.sh](./scripts/connect-github-repo.sh) on your server:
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
1. Stores your GitHub PAT + auto-generated Webhook Secret in the **AES-256-GCM Integration Vault** (`POST /api/v1/workspaces/{wid}/integrations`).
2. Registers the **Jenkins** integration using the auto-seeded service token (`/var/jenkins_home/copilot-service-token`).
3. Imports your repository (`POST /api/v1/projects/{pid}/repositories/import`).
4. Maps your branch pattern (`main`) to your Jenkins job & auto-deploy environment (`POST /api/v1/repositories/{rid}/mappings`).

*(You can also call those same REST endpoints directly or via Swagger UI in dev mode.)*

### 3. Add a `Dockerfile` and `Jenkinsfile` to Your Repository
- Open **`/configs`** (**Config Drafter**) in the Co-Pilot web UI to generate a linted, non-root `Dockerfile` and declarative `Jenkinsfile` tailored to your repo's stack (Java, Python, Node.js, or Go), or copy [sample-app/Jenkinsfile](./sample-app/Jenkinsfile) as a template.
- Make sure your `Jenkinsfile` calls `copilotNotify(executionId: params.EXECUTION_ID, status: ..., imageDigest: ...)` in its `post` block so Jenkins sends HMAC-signed stage/status callbacks back to Co-Pilot.
- Create a Jenkins Pipeline job named `<YOUR_REPO_NAME>-pipeline` (matching `--jenkins-job` above) configured to pull `Jenkinsfile` from your GitHub repository (with string parameters `EXECUTION_ID`, `GIT_BRANCH`, `COMMIT_SHA`).

### 4. Configure the Webhook on GitHub
In GitHub, open **Your Repo -> Settings -> Webhooks -> Add webhook**:
- **Payload URL:** `https://your-domain.dev/api/v1/webhooks/github`
- **Content type:** `application/json`
- **Secret:** paste the exact `Secret` printed by `scripts/connect-github-repo.sh`
- **Which events?** `push` (and optionally `pull_request`)
- Click **Add webhook** and verify the initial `ping` delivery returns HTTP `200`.

### 5. Push Code & Watch It Work
1. Push a commit to your repository's mapped branch (`git push origin main`).
2. **Pipelines & Logs (`/pipelines`):** Watch the signed webhook queue the run, trigger Jenkins via the transactional outbox, and stream live SSE build logs.
3. **Deployments & RCA (`/deployments`):** Inspect the deployed immutable `sha256` digest, check the Stage A **Risk** score, download the Markdown **Report**, click **Inspect RCA** on any failure for secret-redacted `ev-*` evidence citations, or click **Rollback** to restore the last healthy release.
4. **AI Assistant (`/assistant`) & Grafana (`/grafana/`):** Ask workspace-scoped operational questions or inspect live DORA & platform metrics.

---

## Verification & Quality Gates

| Suite | Command | Coverage |
| :--- | :--- | :--- |
| **Backend Integration & Security** | `cd backend && ./mvnw -B test` | 34 JUnit + Testcontainers 2.0 + WireMock tests (Flyway `V1–V6`, RBAC, Vault, SSRF, Outbox, Webhooks, Rollbacks, NL Assistant, Config Drafts, Security Suite) |
| **AI Service & Golden Evals** | `cd ai-service && pytest -v && python evals/run_evals.py` | 14 Pytest tests + 12/12 Golden Evals (100% schema, 100% citations, 0% secret leaks, 100% prompt-injection resistance) |
| **Frontend Checks** | `cd frontend && npm run typecheck && npm test && npm run build` | TypeScript strict check, Vitest, Next.js 16.5 Turbopack production build |
| **CI Dogfooding (`Jenkinsfile`)** | Root `Jenkinsfile` | Parallel service tests + Hadolint + Gitleaks (`.gitleaks.toml`) + Trivy `CRITICAL` CVE gate |
