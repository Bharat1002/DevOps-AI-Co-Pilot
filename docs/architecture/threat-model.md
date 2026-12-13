# Threat Model & Security Controls — DevOps AI Co-Pilot

## 1. Trust Boundaries

| Boundary | Enforcement Mechanism |
| :--- | :--- |
| **Public Internet -> Nginx (`443`)** | TLS 1.2/1.3, HSTS, CSP, `X-Frame-Options: DENY`, rate limiting on `/api/v1/auth/` & `/api/v1/webhooks/`. Zero direct host ports for DB, Valkey, AI service, Jenkins, or socket proxy in `docker-compose.prod.yml`. |
| **Browser -> Spring Boot API** | `HttpOnly` + `SameSite=Lax` + `Secure` (prod) JWT access cookie (15m) + rotating DB refresh token with reuse-family revocation; Double-Submit CSRF (`XSRF-TOKEN` / `X-XSRF-TOKEN`); Next.js `proxy.ts` route guard. |
| **Workspace Tenant Boundary** | 4-role RBAC (`ADMIN > DEVOPS_ENGINEER > DEVELOPER > VIEWER`) enforced on every controller and `AssistantToolExecutor` via `WorkspaceAuthorizationService`. Cross-workspace queries return `403 Forbidden`. |
| **Control Plane -> AI Service** | Private `internal-net` only, shared `X-Internal-Service-Token`, zero DB/GitHub/Jenkins/Docker credentials in `ai-service`, daily Valkey token quota per workspace. |
| **Control Plane -> Docker Host** | Exclusive communication through `tecnativa/docker-socket-proxy` (`EXEC=0, VOLUMES=0, SWARM=0, SECRETS=0, SYSTEM=0, BUILD=0`); `DockerProxyDeploymentAdapter` enforces `copilot.managed=true` and `Privileged=false`. |

---

## 2. STRIDE Threat Matrix

| Threat | Category | Concrete Mitigation | Verification |
| :--- | :--- | :--- | :--- |
| **Docker host escape via socket** | Elevation of Privilege | `docker-socket-proxy` denies `EXEC/VOLUMES/SYSTEM/BUILD`; adapter refuses containers missing `copilot.managed=true` and hardcodes `Privileged=false`; all 3 app Dockerfiles run as non-root `USER appuser`. | `DockerProxyDeploymentAdapterTest`, Hadolint CI gate |
| **Secret leakage to DB or LLM** | Information Disclosure | **Dual-layer fail-closed redaction:** Layer 1 (`RedactionService` in Spring Boot) scrubs AWS keys, GitHub PATs, JWTs, Bearer/Basic headers, PEM keys, DB/Valkey URIs, API keys, and key-value secrets before DB write or network egress. Layer 2 (`app/safety/redactor.py` in FastAPI) re-scans before LLM calls and increments `ai_redaction_leak_caught_total` (Prometheus critical alert if `> 0`). | `RedactionServiceTest`, Golden Eval #11, `SecurityVerificationSuiteIntegrationTest` |
| **Prompt injection in build logs** | Tampering / Elevation | Evidence excerpts are XML-escaped inside `<untrusted_evidence>` tags with explicit system instructions to ignore directives inside logs; AI holds zero credentials; citation validator verifies every `evidence_id`. | Golden Eval #12, `SecurityVerificationSuiteIntegrationTest` |
| **SSRF via admin integration URLs** | Information Disclosure | `SsrfGuard` rejects non-HTTP(S) schemes, embedded credentials, loopback (`127.0.0.0/8`), RFC1918 private subnets, link-local / cloud metadata (`169.254.169.254`, `metadata.google.internal`), CGNAT, and IPv6 ULA unless explicitly allowlisted. | `SsrfGuardTest`, `SecurityVerificationSuiteIntegrationTest` |
| **Forged or replayed webhooks** | Spoofing / Tampering | Constant-time HMAC-SHA256 verification, 1 MB payload cap (`413`), `+-300s` timestamp window on Jenkins callbacks, and unique `(provider, delivery_id)` DB constraint. | `WebhookAndOutboxIntegrationTest`, `SecurityVerificationSuiteIntegrationTest` |
| **XSS / CSRF / stolen refresh tokens** | Spoofing / Tampering | Auth tokens stay in `HttpOnly` cookies (never `localStorage`), CSRF header enforced on mutations, refresh token reuse revokes the entire token family, and AI markdown is rendered safely without `dangerouslySetInnerHTML`. | `AuthAndVaultIntegrationTest`, `api-and-proxy.test.ts` |
| **Vault ciphertext tampering** | Tampering | Integration secrets encrypted with AES-256-GCM using unique 12-byte random IVs and AAD bound to `workspaceId:integrationId` (preventing cross-tenant ciphertext swap). | `SecretVaultServiceTest` |
| **Supply-chain / container CVEs** | Tampering | Multi-stage non-root Dockerfiles, pinned tool versions (`gitleaks:v8.24.2`, `trivy:0.59.1`, `hadolint:v2.12.0-alpine`), root `Jenkinsfile` fails CI on any secret finding or `CRITICAL` CVE. | Root `Jenkinsfile`, `.gitleaks.toml` |
