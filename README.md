# DevOps AI Co-Pilot

An AI-assisted DevOps control plane unifying GitHub repositories, Jenkins CI/CD pipelines, scoped Docker runtime deployments, and Prometheus/Grafana observability, paired with an isolated, evidence-grounded, guardrail-enforced AI investigation engine.

See [docs/decisions/README.md](./docs/decisions/README.md) for the locked Architecture Decision Records (ADRs).

## Architecture Overview

- **`backend/`** — Deterministic Control Plane (Spring Boot 4.1.x, Java 21+ local / Java 25 LTS Docker, Virtual Threads, PostgreSQL 18 `uuidv7()`, Flyway `V1`–`V6`, Valkey 9.2, OpenAPI 3.1).
- **`ai-service/`** — Isolated AI Investigation Engine (FastAPI + Pydantic v2, Python 3.12+ local / Python 3.14 Docker, zero infrastructure credentials).
- **`frontend/`** — Developer Web Console (Next.js 16.5 App Router, React 19.3, TypeScript strict, Tailwind CSS v4, `proxy.ts`, Node 20.9+ local / Node 26 LTS Docker).
- **`infrastructure/`** — JCasC Jenkins, Prometheus 3, cAdvisor, Grafana 13, and Nginx configs.
- **`docs/decisions/`** — Architecture Decision Records (`ADR-001` through `ADR-011`).

## Quickstart (Milestone M1 — Infrastructure & Local Services)

1. Copy `.env.example` to `.env`:
   ```powershell
   Copy-Item .env.example .env
   ```
2. Start the core `infra` stack (PostgreSQL 18, Valkey 9.2, CNCF Distribution `registry:3`):
   ```powershell
   docker compose --profile infra up -d
   docker compose --profile infra ps
   ```
3. Run the Spring Boot backend tests (includes Testcontainers 2.0 PostgreSQL 18 Flyway `V1`–`V6` migration verification):
   ```powershell
   cd backend
   ./mvnw test
   ```
4. Run the FastAPI AI service locally:
   ```powershell
   cd ai-service
   python -m venv .venv
   .\.venv\Scripts\Activate.ps1
   pip install -e ".[dev]"
   pytest
   uvicorn app.main:app --reload --port 8000
   ```
5. Run the Next.js 16 frontend locally:
   ```powershell
   cd frontend
   npm install
   npm run dev
   ```

## Modular Docker Compose Profiles

| Profile | Services |
| :--- | :--- |
| `infra` | `postgres` (PostgreSQL 18), `valkey` (Valkey 9.2), `registry` (`registry:3`) |
| `ci` | `jenkins` (Jenkins LTS), `docker-socket-proxy` |
| `monitoring` | `prometheus` (v3), `cadvisor`, `grafana` |
| `app` | `backend`, `ai-service`, `frontend` |
| `tunnel` | `smee-client` |
