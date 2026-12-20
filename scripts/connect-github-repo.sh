#!/usr/bin/env bash
# Connects a real GitHub repository + Jenkins integration + branch mapping to your live Co-Pilot instance.
# Usage:
#   ./scripts/connect-github-repo.sh \
#     --url https://copilot.bharatjc1002.dev \
#     --email bharatjc1002@gmail.com \
#     --owner Bharat1002 \
#     --repo my-service \
#     --branch main \
#     --jenkins-job my-service-pipeline
set -euo pipefail

BASE_URL=""
EMAIL=""
OWNER=""
REPO=""
BRANCH="main"
JENKINS_JOB=""
ENV_NAME="STAGING"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --url) BASE_URL="${2%/}"; shift 2 ;;
    --email) EMAIL="$2"; shift 2 ;;
    --owner) OWNER="$2"; shift 2 ;;
    --repo) REPO="$2"; shift 2 ;;
    --branch) BRANCH="$2"; shift 2 ;;
    --jenkins-job) JENKINS_JOB="$2"; shift 2 ;;
    --env) ENV_NAME="$2"; shift 2 ;;
    *) echo "Unknown argument: $1" >&2; exit 1 ;;
  esac
done

: "${BASE_URL:?Pass --url (e.g. https://copilot.bharatjc1002.dev)}"
: "${EMAIL:?Pass --email (your root admin email)}"
: "${OWNER:?Pass --owner (GitHub username or org)}"
: "${REPO:?Pass --repo (GitHub repository name)}"
JENKINS_JOB="${JENKINS_JOB:-${REPO}-pipeline}"

read -r -s -p "Co-Pilot password for ${EMAIL}: " COPILOT_PASS; echo
read -r -s -p "GitHub Personal Access Token (repo scope): " GITHUB_PAT; echo
read -r -p "GitHub Webhook Secret (leave blank to auto-generate): " WEBHOOK_SECRET
if [[ -z "${WEBHOOK_SECRET}" ]]; then
  WEBHOOK_SECRET="$(openssl rand -hex 24)"
fi

JENKINS_TOKEN=""
if docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T jenkins test -f /var/jenkins_home/copilot-service-token 2>/dev/null; then
  JENKINS_TOKEN="$(docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T jenkins cat /var/jenkins_home/copilot-service-token | tr -d '\r\n')"
else
  read -r -s -p "Jenkins API token (admin:<token>): " JENKINS_TOKEN; echo
fi
[[ "${JENKINS_TOKEN}" == *:* ]] || JENKINS_TOKEN="admin:${JENKINS_TOKEN}"

COOKIES="$(mktemp)"
trap 'rm -f "${COOKIES}"' EXIT

echo "==> Logging into ${BASE_URL}..."
curl -fsS -c "${COOKIES}" -H "Content-Type: application/json" \
  -d "{\"email\":\"${EMAIL}\",\"password\":\"${COPILOT_PASS}\"}" \
  "${BASE_URL}/api/v1/auth/login" >/dev/null

XSRF="$(awk '$6 == "XSRF-TOKEN" {print $7}' "${COOKIES}" | tail -n 1)"

WS_ID="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/workspaces" | jq -r '.[0].id')"
PROJ_ID="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/workspaces/${WS_ID}/projects" | jq -r '.[0].id')"
ENV_ID="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/projects/${PROJ_ID}/environments" | jq -r ".[] | select(.name==\"${ENV_NAME}\") | .id" | head -n 1)"

echo "==> Creating encrypted GitHub integration..."
GH_INT_ID="$(curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
  -d "$(jq -n --arg name "GitHub (${OWNER}/${REPO})" --arg secret "${GITHUB_PAT}" --arg wh "${WEBHOOK_SECRET}" \
    '{provider:"GITHUB",name:$name,baseUrl:"https://api.github.com",secret:$secret,webhookSecret:$wh}')" \
  "${BASE_URL}/api/v1/workspaces/${WS_ID}/integrations" | jq -r '.id')"

echo "==> Ensuring encrypted Jenkins integration exists..."
EXISTING_JENKINS="$(curl -fsS -b "${COOKIES}" "${BASE_URL}/api/v1/workspaces/${WS_ID}/integrations" | jq -r '.[] | select(.provider=="JENKINS") | .id' | head -n 1)"
if [[ -z "${EXISTING_JENKINS}" ]]; then
  curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
    -d "$(jq -n --arg secret "${JENKINS_TOKEN}" \
      '{provider:"JENKINS",name:"Jenkins Primary",baseUrl:"http://jenkins:8080",secret:$secret}')" \
    "${BASE_URL}/api/v1/workspaces/${WS_ID}/integrations" >/dev/null
fi

echo "==> Importing repository ${OWNER}/${REPO}..."
REPO_ID="$(curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
  -d "$(jq -n --arg iid "${GH_INT_ID}" --arg owner "${OWNER}" --arg name "${REPO}" --arg br "${BRANCH}" \
    '{integrationId:$iid,owner:$owner,name:$name,defaultBranch:$br}')" \
  "${BASE_URL}/api/v1/projects/${PROJ_ID}/repositories/import" | jq -r '.id')"

echo "==> Creating branch mapping (${BRANCH} -> Jenkins job '${JENKINS_JOB}')..."
curl -fsS -b "${COOKIES}" -H "X-XSRF-TOKEN: ${XSRF}" -H "Content-Type: application/json" \
  -d "$(jq -n --arg bp "${BRANCH}" --arg job "${JENKINS_JOB}" --arg envId "${ENV_ID}" \
    '{branchPattern:$bp,jenkinsJobName:$job,autoDeployEnvId:(if $envId=="" then null else $envId end),enabled:true}')" \
  "${BASE_URL}/api/v1/repositories/${REPO_ID}/mappings" >/dev/null

echo ""
echo "======================================================================"
echo "Repository connected successfully!"
echo "======================================================================"
echo "Now add this webhook in GitHub (${OWNER}/${REPO} -> Settings -> Webhooks):"
echo "  Payload URL:  ${BASE_URL}/api/v1/webhooks/github"
echo "  Content type: application/json"
echo "  Secret:       ${WEBHOOK_SECRET}"
echo "  Events:       Just the push event (or push + pull_request)"
echo ""
echo "And ensure Jenkins has a Pipeline job named '${JENKINS_JOB}' pointing to"
echo "https://github.com/${OWNER}/${REPO}.git with a Jenkinsfile calling copilotNotify(...)."
echo "======================================================================"
