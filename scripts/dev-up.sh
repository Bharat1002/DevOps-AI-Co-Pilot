#!/usr/bin/env bash
set -euo pipefail

if [ ! -f ".env" ]; then
  echo "Creating .env from .env.example..."
  cp .env.example .env
fi

if [ "$#" -eq 0 ]; then
  PROFILES=("infra")
else
  PROFILES=("$@")
fi

ARGS=()
for p in "${PROFILES[@]}"; do
  ARGS+=(--profile "$p")
done

echo "Starting Docker Compose profiles: ${PROFILES[*]}"
docker compose "${ARGS[@]}" up -d
docker compose "${ARGS[@]}" ps
