#!/usr/bin/env bash
set -euo pipefail

COMPOSE_FILE="infra/prod/docker-compose.prod.yml"
ENV_FILE=".env.prod"

if [[ ! -f "${ENV_FILE}" ]]; then
  echo "Error: ${ENV_FILE} not found. Create ${ENV_FILE} before running prod-bootstrap.sh."
  exit 1
fi

set -a
source "${ENV_FILE}"
set +a

echo "=================================================="
echo " Binaq Production Bootstrap (${DOMAIN:-binaq.org})"
echo "=================================================="

# 1. Start core stateful infrastructure
echo "[1/5] Starting PostgreSQL, Redis, RabbitMQ, and Vault..."
docker compose -f "${COMPOSE_FILE}" --env-file "${ENV_FILE}" up -d postgres redis rabbitmq vault

echo "Waiting for Vault HTTP endpoint..."
while true; do
  rc=0
  docker exec -e VAULT_ADDR="http://127.0.0.1:8200" binaq-vault vault status > /dev/null 2>&1 || rc=$?
  [[ $rc -eq 0 || $rc -eq 2 ]] && break
  sleep 1
done

# 2. Initialize & unseal Vault on first run (status exit code 2 = sealed)
INIT_STATUS=$(docker exec -e VAULT_ADDR="http://127.0.0.1:8200" binaq-vault sh -c "vault status -format=json || true" | python3 -c "import sys,json; d=json.load(sys.stdin); print(f\"{d['initialized']}|{d['sealed']}\")")

if [[ "${INIT_STATUS}" == "False|True" ]]; then
  echo "[2/5] Initializing persistent Vault for the first time..."
  KEYS_FILE="vault-init-keys.json"
  docker exec -e VAULT_ADDR="http://127.0.0.1:8200" binaq-vault vault operator init -format=json > "${KEYS_FILE}"
  chmod 600 "${KEYS_FILE}"

  UNSEAL_1=$(python3 -c "import json; print(json.load(open('${KEYS_FILE}'))['unseal_keys_b64'][0])")
  UNSEAL_2=$(python3 -c "import json; print(json.load(open('${KEYS_FILE}'))['unseal_keys_b64'][1])")
  UNSEAL_3=$(python3 -c "import json; print(json.load(open('${KEYS_FILE}'))['unseal_keys_b64'][2])")
  ROOT_TOKEN=$(python3 -c "import json; print(json.load(open('${KEYS_FILE}'))['root_token'])")

  docker exec -e VAULT_ADDR="http://127.0.0.1:8200" binaq-vault vault operator unseal "${UNSEAL_1}" > /dev/null
  docker exec -e VAULT_ADDR="http://127.0.0.1:8200" binaq-vault vault operator unseal "${UNSEAL_2}" > /dev/null
  docker exec -e VAULT_ADDR="http://127.0.0.1:8200" binaq-vault vault operator unseal "${UNSEAL_3}" > /dev/null

  docker exec -e VAULT_ADDR="http://127.0.0.1:8200" -e VAULT_TOKEN="${ROOT_TOKEN}" \
    binaq-vault vault secrets enable -path=secret kv-v2

  # Persist VAULT_TOKEN into .env.prod
  if grep -q "^VAULT_TOKEN=" "${ENV_FILE}"; then
    sed -i "s|^VAULT_TOKEN=.*|VAULT_TOKEN=${ROOT_TOKEN}|" "${ENV_FILE}"
  else
    echo "VAULT_TOKEN=${ROOT_TOKEN}" >> "${ENV_FILE}"
  fi
  export VAULT_TOKEN="${ROOT_TOKEN}"

  echo "  -> IMPORTANT: Move ${KEYS_FILE} off this server into your password manager and delete it from disk!"
elif [[ "${INIT_STATUS}" == "True|True" ]]; then
  echo "[2/5] Vault is initialized but sealed. Unseal it first with: docker exec -it binaq-vault vault operator unseal"
  exit 1
else
  echo "[2/5] Vault is already initialized and unsealed."
fi

# 3. Seed Vault KV v2 secrets & apply PostgreSQL migrations
echo "[3/5] Seeding Vault secrets and PostgreSQL schemas..."
chmod +x infra/vault/init-vault.sh
./infra/vault/init-vault.sh

until docker exec binaq-postgres pg_isready -U "${POSTGRES_USER}" > /dev/null 2>&1; do
  sleep 1
done

docker exec -i binaq-postgres psql -U "${POSTGRES_USER}" -d binaq_lms < services/lms-core-service/migrations/001_init_lms.sql
docker exec -i binaq-postgres psql -U "${POSTGRES_USER}" -d binaq_lxp < services/lxp-overlay-service/migrations/001_init_lxp.sql
docker exec -i binaq-postgres psql -U "${POSTGRES_USER}" -d binaq_analytics < services/analytics-notification-service/migrations/001_init_analytics_notifications.sql

# 4. Boot Caddy, Nginx, and Keycloak so Let's Encrypt provisions TLS certificates
echo "[4/5] Starting Caddy, Nginx, and Keycloak (issuing Let's Encrypt TLS certs for ${DOMAIN})..."
docker compose -f "${COMPOSE_FILE}" --env-file "${ENV_FILE}" up -d caddy nginx keycloak
sleep 8

# 5. Boot all remaining microservices & Coturn
echo "[5/5] Starting all application microservices and Coturn..."
docker compose -f "${COMPOSE_FILE}" --env-file "${ENV_FILE}" up -d

echo "=================================================="
echo " Binaq is live at https://${DOMAIN}"
echo "=================================================="
