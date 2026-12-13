#!/usr/bin/env bash
# Verifies that the latest PostgreSQL backup dump restores cleanly into a temporary DB
# and contains all 23 Flyway-managed tables.
set -euo pipefail

BACKUP_DIR="${BACKUP_DIR:-./backups/postgres}"
POSTGRES_USER="${POSTGRES_USER:-copilot}"
RESTORE_DB="copilot_restore_verify_$(date -u +%s)"

LATEST_DUMP="$(ls -1t "${BACKUP_DIR}"/copilot-*.dump 2>/dev/null | head -n 1 || true)"
if [[ -z "${LATEST_DUMP}" ]]; then
  echo "ERROR: No backup dump found in ${BACKUP_DIR}. Run ./scripts/backup-postgres.sh first." >&2
  exit 1
fi

echo "Verifying checksum for ${LATEST_DUMP}..."
sha256sum -c "${LATEST_DUMP}.sha256"

cleanup() {
  docker compose exec -T postgres psql -U "${POSTGRES_USER}" -d postgres -v ON_ERROR_STOP=1 \
    -c "DROP DATABASE IF EXISTS ${RESTORE_DB};" >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "Creating temporary verification database '${RESTORE_DB}'..."
docker compose exec -T postgres psql -U "${POSTGRES_USER}" -d postgres -v ON_ERROR_STOP=1 \
  -c "CREATE DATABASE ${RESTORE_DB};"

echo "Restoring ${LATEST_DUMP} into '${RESTORE_DB}'..."
docker compose exec -T postgres pg_restore \
  -U "${POSTGRES_USER}" \
  -d "${RESTORE_DB}" \
  --no-owner \
  --no-privileges < "${LATEST_DUMP}"

TABLE_COUNT="$(docker compose exec -T postgres psql -U "${POSTGRES_USER}" -d "${RESTORE_DB}" -tAc \
  "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE' AND table_name <> 'flyway_schema_history';")"

echo "Restored base tables: ${TABLE_COUNT}"
if [[ "${TABLE_COUNT}" -lt 23 ]]; then
  echo "ERROR: Expected at least 23 base tables after restore, found ${TABLE_COUNT}" >&2
  exit 1
fi

echo "SUCCESS: Backup ${LATEST_DUMP} verified and cleanly restored (${TABLE_COUNT} tables)."
