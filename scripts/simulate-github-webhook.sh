#!/usr/bin/env bash
set -euo pipefail

URL="${1:-http://localhost:8080/api/v1/webhooks/github}"
REPO_FULL_NAME="${2:-Bharat1002/sample-app}"
BRANCH="${3:-main}"
WEBHOOK_SECRET="${4:-dev-github-webhook-secret}"
COMMIT_SHA="${5:-$(printf '%040x' "$(date +%s)")}"
DELIVERY_ID="${6:-$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)}"

OWNER="${REPO_FULL_NAME%%/*}"
NAME="${REPO_FULL_NAME#*/}"

BODY=$(cat <<EOF
{"ref":"refs/heads/${BRANCH}","after":"${COMMIT_SHA}","repository":{"full_name":"${REPO_FULL_NAME}","name":"${NAME}","owner":{"name":"${OWNER}"}},"head_commit":{"id":"${COMMIT_SHA}","message":"feat: simulated local push event"}}
EOF
)

SIG_HEX=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac "$WEBHOOK_SECRET" -hex | awk '{print $NF}')

echo "Sending signed GitHub push webhook to ${URL} (delivery=${DELIVERY_ID}, repo=${REPO_FULL_NAME}, branch=${BRANCH})"
curl -fsS -X POST "$URL" \
  -H "Content-Type: application/json" \
  -H "X-GitHub-Event: push" \
  -H "X-GitHub-Delivery: ${DELIVERY_ID}" \
  -H "X-Hub-Signature-256: sha256=${SIG_HEX}" \
  -d "$BODY"
echo
