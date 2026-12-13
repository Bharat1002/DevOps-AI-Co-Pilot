#!/usr/bin/env bash
# Automated daily PostgreSQL 18 backup with compression, SHA-256 checksum, and rotation.
# Example crontab (02:15 UTC daily):
#   15 2 * * * cd /opt/devops-ai-copilot && ./scripts/backup-postgres.sh >> /var/log/copilot-backup.log 2>&1
set -euo pipefail

BACKUP_DIR="${BACKUP_DIR:-./backups/postgres}"
RETENTION_DAYS="${RETENTION_DAYS:-14}"
POSTGRES_USER="${POSTGRES_USER:-copilot}"
POSTGRES_DB="${POSTGRES_DB:-copilot}"
TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"

mkdir -p "${BACKUP_DIR}"

OUT_FILE="${BACKUP_DIR}/copilot-${TIMESTAMP}.dump"
echo "[$(date -u +%FT%TZ)] Starting pg_dump for database '${POSTGRES_DB}'..."

docker compose exec -T postgres pg_dump \
  -U "${POSTGRES_USER}" \
  -d "${POSTGRES_DB}" \
  -Fc \
  --no-owner \
  --no-privileges > "${OUT_FILE}"

sha256sum "${OUT_FILE}" > "${OUT_FILE}.sha256"
SIZE_BYTES="$(wc -c < "${OUT_FILE}")"
echo "[$(date -u +%FT%TZ)] Backup complete: ${OUT_FILE} (${SIZE_BYTES} bytes)"

echo "[$(date -u +%FT%TZ)] Pruning backups older than ${RETENTION_DAYS} days..."
find "${BACKUP_DIR}" -type f \( -name 'copilot-*.dump' -o -name 'copilot-*.dump.sha256' \) -mtime +"${RETENTION_DAYS}" -delete
echo "[$(date -u +%FT%TZ)] Backup rotation complete."
