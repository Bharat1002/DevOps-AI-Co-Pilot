#!/usr/bin/env bash
set -euo pipefail

OPENAPI_URL="${1:-http://localhost:8080/v3/api-docs}"
OUTPUT_PATH="${2:-frontend/src/lib/api/schema.d.ts}"

mkdir -p "$(dirname "$OUTPUT_PATH")"
TMP_SPEC="$(mktemp)"
trap 'rm -f "$TMP_SPEC"' EXIT

echo "Fetching OpenAPI 3.1 spec from ${OPENAPI_URL}..."
curl -fsS "$OPENAPI_URL" -o "$TMP_SPEC"

echo "Generating TypeScript API types -> ${OUTPUT_PATH}"
npx --yes openapi-typescript@7.10.1 "$TMP_SPEC" -o "$OUTPUT_PATH"
echo "Generated ${OUTPUT_PATH} successfully."
