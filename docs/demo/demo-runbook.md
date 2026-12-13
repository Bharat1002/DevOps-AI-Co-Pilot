# Operations, Cloud Deployment & Demo Runbook

## 1. Local Clean-Slate Setup (Windows / macOS / Linux)

```powershell
# 1. Copy development environment template
Copy-Item .env.example .env

# 2. Boot infrastructure, CI, and monitoring profiles
docker compose --profile infra --profile ci --profile monitoring up -d

# 3. Start Backend (Spring Boot :8080), AI Service (FastAPI :8000), and Frontend (Next.js :3000)
#    (or run all containers together via `docker compose --profile infra --profile ci --profile monitoring --profile app up -d --build`)
```

### Seed Demo Workspace & Sample Data
```powershell
.\scripts\seed-demo.ps1
```
Default seeded login: `admin@copilot.dev` / `AdminPass123!` at `http://localhost:3000/login`.

### Export OpenAPI Specs & Regenerate Frontend Types
With the backend running on `:8080`:
```powershell
# Export OpenAPI 3.1 JSON snapshot
Invoke-RestMethod http://localhost:8080/v3/api-docs | ConvertTo-Json -Depth 30 | Set-Content docs/openapi-backend.json

# Regenerate typed frontend definitions
.\scripts\generate-frontend-types.ps1
```

---

## 2. Cloud VM Production TLS Deployment (GCP / Hetzner / AWS / DigitalOcean)

Recommended VM size: **2–4 vCPU / 8–16 GB RAM / 50 GB SSD** running Ubuntu 24.04 LTS with Docker Engine + Compose v2.

### Firewall Rules
Allow **only**:
- TCP `22` (SSH — restrict to your IP)
- TCP `80` (ACME HTTP-01 challenge + automatic redirect to HTTPS)
- TCP `443` (HTTPS ingress via Nginx)

> Ports `5432`, `6379`, `5000`, `8000`, `8080`, `8081`, `8082`, `9090`, and `3001` remain **strictly private** inside Docker networks when using `docker-compose.prod.yml`.

### First-Time Deployment Steps
```bash
# 1. Clone repo on VM
git clone git@github.com:Bharat1002/DevOps-AI-Co-Pilot.git /opt/devops-ai-copilot
cd /opt/devops-ai-copilot

# 2. Configure production secrets
cp .env.prod.example .env
# Generate strong 32-byte base64 keys for JWT_SIGNING_KEY & VAULT_MASTER_KEY_V1:
openssl rand -base64 32
nano .env

# 3. Point your DNS A-record (DOMAIN) to the VM's public IP, then issue TLS cert
chmod +x scripts/*.sh
./scripts/init-tls.sh

# 4. Launch full production stack behind Nginx HTTPS
docker compose -f docker-compose.yml -f docker-compose.prod.yml \
  --profile infra --profile ci --profile monitoring --profile app up -d --build

# 5. Verify health & TLS security headers
curl -fsSI "https://${DOMAIN}/actuator/health"
```

### Automated Daily PostgreSQL Backups & Restore Drill
Add to root/deploy user crontab (`crontab -e`):
```cron
15 2 * * * cd /opt/devops-ai-copilot && ./scripts/backup-postgres.sh >> /var/log/copilot-backup.log 2>&1
```
Verify restore integrity at any time:
```bash
./scripts/backup-postgres.sh
./scripts/verify-backup-restore.sh
```

---

## 3. Five Portfolio Demo Scenarios (A–E)

### Scenario A — Happy-Path Release & DORA Metrics
1. Open `/pipelines` and click **Trigger Build** (or run `./scripts/simulate-github-webhook.ps1 -Branch main`).
2. Watch Jenkins build `sample-app`, pass unit tests, push an immutable `sha256` digest to `registry:3`, and stream live logs via SSE.
3. Open `/deployments` to verify `HEALTHY` status, click **Risk** to inspect the Stage A weighted risk score, and click **Report** to download the Markdown deployment summary.
4. Open `/overview` (and Grafana `2. Delivery & DORA Metrics`) to view updated Deployment Frequency and Lead Time.

### Scenario B — Build / Unit Test Failure & Evidence-Cited RCA
1. Trigger a build with `SIMULATE_UNIT_TEST_FAILURE=true` (branch `demo/fail-unit-test`).
2. Control plane automatically bundles redacted logs (`<= 16 KB`), triggers FastAPI RCA, and returns `TEST_FAILURE` with clickable `ev-log-*` citations and remediation steps in the `EvidenceDrawer`.

### Scenario C — Runtime Health Failure & Human-Approved Rollback
1. Deploy `demo/fail-bad-config` (missing `APP_DB_URL` -> `/health` returns `503`).
2. Open `/deployments` -> click **Inspect RCA** to review the `CONFIGURATION_ERROR` assessment (`rollbackRecommended: true`).
3. As `DEVOPS_ENGINEER` or `ADMIN`, click **Rollback**, review the target prior healthy `sha256` digest in `ConfirmRollbackModal`, type the confirmation token, and approve.
4. Verify restored `HEALTHY` deployment and immutable rollback event in `/audit`.

### Scenario D — Constrained Natural-Language Assistant & Config Drafter
1. Open `/assistant` and ask: *"Which deployments failed in staging this week and why?"*
2. Inspect the allowlisted read-only tool badges, grounded answer, and clickable resource links.
3. Open `/configs`, select a repository, and generate a non-root `Dockerfile` or declarative `Jenkinsfile` with side-by-side unified diff and static lint verification.

### Scenario E — Prompt Injection Containment & Graceful LLM Degradation
1. Run `ai-service/.venv/Scripts/python.exe ai-service/evals/run_evals.py` to demonstrate 12/12 passing golden evals (including #11 secret leak detection and #12 adversarial prompt-injection containment).
2. Stop `ai-service` (or force a 503) and trigger a failure investigation -> observe clean automatic degradation to `COMPLETED_FALLBACK` with zero pipeline/deployment downtime.
