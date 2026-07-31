#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
BACKEND_DIR="${SCRIPT_DIR}/main"
ENV_FILE="${SCRIPT_DIR}/.env"

if [[ ! -f "${ENV_FILE}" ]]; then
  echo "Missing ${ENV_FILE}. Copy .env.example to .env and configure the external services." >&2
  exit 1
fi

set -a
# .env is a trusted local shell-compatible file and is ignored by Git.
source "${ENV_FILE}"
set +a

require_env() {
  local variable_name="$1"
  if [[ -z "${!variable_name:-}" ]]; then
    echo "Missing required environment variable: ${variable_name}" >&2
    exit 1
  fi
}

for variable_name in \
  MONGODB_URI \
  REDIS_HOST \
  REDIS_PORT \
  REDIS_USERNAME \
  REDIS_PASSWORD \
  JWT_SECRET \
  ENCRYPTION_KEY \
  MAIL_USERNAME \
  MAIL_PASSWORD \
  OPENROUTER_API_KEY \
  CLOUDFLARE_R2_ACCOUNT_ID \
  CLOUDFLARE_R2_ACCESS_KEY_ID \
  CLOUDFLARE_R2_SECRET_ACCESS_KEY \
  CLOUDFLARE_R2_BUCKET \
  ROOT_DOMAIN; do
  require_env "${variable_name}"
done

case "${REDIS_HOST}" in
  localhost|127.0.0.1|redis)
    echo "REDIS_HOST must point to the external Aiven Redis/Valkey service." >&2
    exit 1
    ;;
esac

if [[ "${REDIS_SSL_ENABLED:-true}" != "true" ]]; then
  echo "REDIS_SSL_ENABLED must remain true for the Aiven Redis/Valkey connection." >&2
  exit 1
fi

echo "External MongoDB, Aiven Redis/Valkey, and Cloudflare R2 configuration is ready."
echo "Starting the Mutex backend locally on port ${SERVER_PORT:-8080}..."

cd "${BACKEND_DIR}"
./mvnw spring-boot:run
