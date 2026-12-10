#!/usr/bin/env bash
set -euo pipefail

ENV_FILE=".env.prod"
BACKUP_ROOT="/var/backups/binaq"
TIMESTAMP=$(date -u +"%Y%m%d_%H%M%S")
DEST="${BACKUP_ROOT}/${TIMESTAMP}"

set -a
source "${ENV_FILE}"
set +a

mkdir -p "${DEST}"
chmod 700 "${BACKUP_ROOT}" "${DEST}"

# 1. Backup Vault encrypted file storage volume
docker run --rm \
  -v binaq_vault_data:/vault/file:ro \
  -v "${DEST}:/backup" \
  alpine:3.20 tar czf /backup/vault-data.tar.gz -C /vault/file .

# 2. Backup all PostgreSQL databases (binaq_lms, binaq_lxp, binaq_keycloak, binaq_analytics)
docker exec binaq-postgres pg_dumpall -U "${POSTGRES_USER}" | gzip > "${DEST}/postgres-all.sql.gz"

# 3. Backup .env.prod (excluding plaintext secrets if stored separately, or keep chmod 600)
cp "${ENV_FILE}" "${DEST}/env.prod.bak"
chmod 600 "${DEST}"/*

# Retain last 14 days of backups
find "${BACKUP_ROOT}" -mindepth 1 -maxdepth 1 -type d -mtime +14 -exec rm -rf {} +

echo "Backup saved to ${DEST}"
