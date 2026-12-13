#!/usr/bin/env bash
# Bootstrap Let's Encrypt TLS certificate on a fresh cloud VM before launching Nginx HTTPS.
set -euo pipefail

if [[ ! -f .env ]]; then
  echo "ERROR: .env file not found. Copy .env.prod.example to .env and fill in DOMAIN + CERTBOT_EMAIL." >&2
  exit 1
fi

set -a
# shellcheck disable=SC1091
source .env
set +a

: "${DOMAIN:?DOMAIN must be set in .env}"
: "${CERTBOT_EMAIL:?CERTBOT_EMAIL must be set in .env}"

echo "Requesting initial Let's Encrypt certificate for ${DOMAIN}..."
docker run --rm \
  -p 80:80 \
  -v devops-ai-copilot_certbot_conf:/etc/letsencrypt \
  -v devops-ai-copilot_certbot_www:/var/www/certbot \
  certbot/certbot:v3.2.0 certonly \
    --standalone \
    --non-interactive \
    --agree-tos \
    --email "${CERTBOT_EMAIL}" \
    -d "${DOMAIN}"

echo "Certificate issued for ${DOMAIN}. Start the production stack with:"
echo "  docker compose -f docker-compose.yml -f docker-compose.prod.yml --profile infra --profile ci --profile monitoring --profile app up -d --build"
