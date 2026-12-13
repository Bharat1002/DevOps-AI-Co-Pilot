#!/usr/bin/env bash
# Generates a secure production .env file on the GCP VM with cryptographic random keys.
# Usage: ./scripts/generate-prod-env.sh copilot.bharatjc1002.dev you@example.com
set -euo pipefail

DOMAIN="${1:?Usage: $0 <subdomain> <email> (e.g. copilot.bharatjc1002.dev you@email.com)}"
EMAIL="${2:?Usage: $0 <subdomain> <email>}"

if [[ -f .env ]]; then
  echo "WARNING: .env already exists. Backing up to .env.bak.$(date +%s)"
  cp .env ".env.bak.$(date +%s)"
fi

PG_PASS="$(openssl rand -hex 20)"
VK_PASS="$(openssl rand -hex 20)"
JWT_KEY="$(openssl rand -base64 32)"
VAULT_KEY="$(openssl rand -base64 32)"
INTERNAL_TOK="$(openssl rand -hex 32)"
JENKINS_PASS="$(openssl rand -hex 16)"
JENKINS_WH="$(openssl rand -hex 32)"
GRAFANA_PASS="$(openssl rand -hex 16)"

cat > .env <<EOF
# Auto-generated production environment for ${DOMAIN}
DOMAIN=${DOMAIN}
CERTBOT_EMAIL=${EMAIL}

POSTGRES_DB=copilot
POSTGRES_USER=copilot
POSTGRES_PASSWORD=${PG_PASS}

VALKEY_PASSWORD=${VK_PASS}

JWT_SIGNING_KEY=${JWT_KEY}
VAULT_MASTER_KEY_V1=${VAULT_KEY}
INTERNAL_SERVICE_TOKEN=${INTERNAL_TOK}
COPILOT_COOKIE_SECURE=true
COPILOT_CORS_ALLOWED_ORIGINS=https://${DOMAIN}
COPILOT_ALLOWED_INTEGRATION_HOSTS=jenkins,github.com,api.github.com

JENKINS_ADMIN_USER=admin
JENKINS_ADMIN_PASSWORD=${JENKINS_PASS}
JENKINS_WEBHOOK_SECRET=${JENKINS_WH}
DOCKER_REGISTRY_URL=registry:5000

GRAFANA_ADMIN_USER=admin
GRAFANA_ADMIN_PASSWORD=${GRAFANA_PASS}

# Start in zero-cost mock mode; switch to gemini or openai + add API key anytime
AI_PROVIDER=mock
AI_MODEL_NAME=gemini-2.5-flash
GEMINI_API_KEY=
OPENAI_API_KEY=
AI_DAILY_TOKEN_QUOTA=250000
EOF

chmod 600 .env
echo "Generated .env for https://${DOMAIN} (permissions 600)."
echo "Grafana admin password: ${GRAFANA_PASS}"
echo "Jenkins admin password: ${JENKINS_PASS}"
