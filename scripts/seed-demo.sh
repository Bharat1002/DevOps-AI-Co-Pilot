#!/usr/bin/env bash
# Idempotent demo workspace/project/environment/repository seeder for Linux/macOS/GCP VM.
# Usage: ./scripts/seed-demo.sh https://copilot.bharatjc1002.dev
set -euo pipefail

BASE_URL="${1:-http://localhost:8080}"
EMAIL="${DEMO_EMAIL:-admin@copilot.dev}"
PASSWORD="${DEMO_PASSWORD:-AdminPass123!}"
COOKIES="$(mktemp)"
trap 'rm -f "${COOKIES}"' EXIT

echo "Seeding demo data against ${BASE_URL}..."

curl -sS -c "${COOKIES}" -H "Content-Type: application/json" \
  -d "{\"email\":\"${EMAIL}\",\"displayName\":\"Platform Admin\",\"password\":\"${PASSWORD}\"}" \
  "${BASE_URL}/api/v1/auth/register" >/dev/null || true

curl -fsS -c "${COOKIES}" -H "Content-Type: application/json" \
  -d "{\"email\":\"${EMAIL}\",\"password\":\"${PASSWORD}\"}" \
  "${BASE_URL}/api/v1/auth/login" >/dev/null

XSRF="$(awk '$6 == "XSRF-TOKEN" {print $7}' "${COOKIES}" | tail -n 1)"
if [[ -z "${XSRF}" ]]; then
  echo "ERROR: Could not extract XSRF-TOKEN cookie from ${BASE_URL}/api/v1/auth/login" >&2
  exit 1
fi

WS_ID="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/workspaces" | jq -r '.[0].id // empty')"
if [[ -z "${WS_ID}" ]]; then
  WS_ID="$(curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
    -d '{"name":"Acme Platform Engineering","slug":"acme-platform"}' \
    "${BASE_URL}/api/v1/workspaces" | jq -r '.id')"
fi

PROJ_ID="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/workspaces/${WS_ID}/projects" | jq -r '.[0].id // empty')"
if [[ -z "${PROJ_ID}" ]]; then
  PROJ_ID="$(curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
    -d '{"name":"Orders Sample App","slug":"orders-sample-app","description":"Sample Node.js microservice with CI/CD & RCA"}' \
    "${BASE_URL}/api/v1/workspaces/${WS_ID}/projects" | jq -r '.id')"
fi

ENV_COUNT="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/projects/${PROJ_ID}/environments" | jq 'length')"
if [[ "${ENV_COUNT}" -eq 0 ]]; then
  curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
    -d '{"name":"STAGING","targetConfig":{"hostPort":3101,"containerPort":3000}}' \
    "${BASE_URL}/api/v1/projects/${PROJ_ID}/environments" >/dev/null
fi

INT_ID="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/workspaces/${WS_ID}/integrations" | jq -r '.[] | select(.provider=="GITHUB") | .id' | head -n 1)"
if [[ -z "${INT_ID}" ]]; then
  INT_ID="$(curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
    -d '{"provider":"GITHUB","name":"GitHub Primary","baseUrl":"https://api.github.com","secret":"ghp_demo_placeholder_token_123456"}' \
    "${BASE_URL}/api/v1/workspaces/${WS_ID}/integrations" | jq -r '.id')"
fi

REPO_COUNT="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/projects/${PROJ_ID}/repositories" | jq 'length')"
if [[ "${REPO_COUNT}" -eq 0 ]]; then
  curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
    -d "{\"integrationId\":\"${INT_ID}\",\"owner\":\"Bharat1002\",\"name\":\"sample-app\",\"defaultBranch\":\"main\"}" \
    "${BASE_URL}/api/v1/projects/${PROJ_ID}/repositories/import" >/dev/null
fi

echo "Demo seed complete!"
echo "  URL:      ${BASE_URL}"
echo "  Login:    ${EMAIL} / ${PASSWORD}"
echo "  Workspace: ${WS_ID}"
echo "  Project:   ${PROJ_ID}"
