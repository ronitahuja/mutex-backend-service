#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
BACKEND_DIR="${SCRIPT_DIR}/main"
ENV_FILE="${SCRIPT_DIR}/.env"
KAFKA_CA_FILE=""

cleanup() {
  if [[ -n "${KAFKA_CA_FILE}" && -f "${KAFKA_CA_FILE}" ]]; then
    rm -f -- "${KAFKA_CA_FILE}"
  fi
}

trap cleanup EXIT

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
  KAFKA_BOOTSTRAP_SERVERS \
  KAFKA_USERNAME \
  KAFKA_PASSWORD \
  KAFKA_CA_CERT_BASE64; do
  require_env "${variable_name}"
done

case "${REDIS_HOST}" in
  localhost|127.0.0.1|redis)
    echo "REDIS_HOST must point to the external Aiven Redis/Valkey service." >&2
    exit 1
    ;;
esac

case "${KAFKA_BOOTSTRAP_SERVERS}" in
  *localhost*|*127.0.0.1*|kafka:*)
    echo "KAFKA_BOOTSTRAP_SERVERS must point to the external Aiven Kafka service." >&2
    exit 1
    ;;
esac

if [[ "${REDIS_SSL_ENABLED:-true}" != "true" ]]; then
  echo "REDIS_SSL_ENABLED must remain true for the Aiven Redis/Valkey connection." >&2
  exit 1
fi

if [[ "${KAFKA_SECURITY_PROTOCOL:-SASL_SSL}" != "SASL_SSL" ]]; then
  echo "KAFKA_SECURITY_PROTOCOL must remain SASL_SSL for the Aiven Kafka connection." >&2
  exit 1
fi

KAFKA_CA_FILE="$(mktemp "${TMPDIR:-/tmp}/mutex-kafka-ca.XXXXXX")"
chmod 600 "${KAFKA_CA_FILE}"

if printf '%s' "${KAFKA_CA_CERT_BASE64}" | base64 --decode >"${KAFKA_CA_FILE}" 2>/dev/null; then
  :
elif printf '%s' "${KAFKA_CA_CERT_BASE64}" | base64 -D >"${KAFKA_CA_FILE}" 2>/dev/null; then
  :
else
  echo "KAFKA_CA_CERT_BASE64 must contain a valid base64-encoded Aiven CA certificate." >&2
  exit 1
fi

if ! grep -q -- '-----BEGIN CERTIFICATE-----' "${KAFKA_CA_FILE}"; then
  echo "KAFKA_CA_CERT_BASE64 did not decode to a PEM certificate." >&2
  exit 1
fi

export KAFKA_SSL_TRUSTSTORE_LOCATION="${KAFKA_CA_FILE}"
unset KAFKA_CA_CERT_BASE64

echo "External MongoDB, Aiven Redis/Valkey, and Aiven Kafka configuration is ready."
echo "Starting the Mutex backend locally on port ${SERVER_PORT:-8080}..."

cd "${BACKEND_DIR}"
./mvnw spring-boot:run
