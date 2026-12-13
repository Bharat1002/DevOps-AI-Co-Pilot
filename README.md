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

## Verification & Quality Gates

| Suite | Command | Coverage |
| :--- | :--- | :--- |
| **Backend Integration & Security** | `cd backend && ./mvnw -B test` | 34 JUnit + Testcontainers 2.0 + WireMock tests (Flyway `V1–V6`, RBAC, Vault, SSRF, Outbox, Webhooks, Rollbacks, NL Assistant, Config Drafts, Security Suite) |
| **AI Service & Golden Evals** | `cd ai-service && pytest -v && python evals/run_evals.py` | 14 Pytest tests + 12/12 Golden Evals (100% schema, 100% citations, 0% secret leaks, 100% prompt-injection resistance) |
| **Frontend Checks** | `cd frontend && npm run typecheck && npm test && npm run build` | TypeScript strict check, Vitest, Next.js 16.5 Turbopack production build |
| **CI Dogfooding (`Jenkinsfile`)** | Root `Jenkinsfile` | Parallel service tests + Hadolint + Gitleaks (`.gitleaks.toml`) + Trivy `CRITICAL` CVE gate |
