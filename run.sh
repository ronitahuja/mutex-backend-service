#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE_FILE="${SCRIPT_DIR}/docker-compose.yml"
BACKEND_DIR="${SCRIPT_DIR}/main"
ENV_FILE="${SCRIPT_DIR}/.env"

set -a
# .env is a trusted local shell-compatible file and is ignored by Git.
source "${ENV_FILE}"
set +a

docker volume inspect redis_data >/dev/null 2>&1 || docker volume create redis_data >/dev/null

for service in zookeeper kafka redis; do
  case "$(docker inspect --format '{{.State.Running}}' "${service}" 2>/dev/null || true)" in
    true) ;;
    false) docker start "${service}" >/dev/null ;;
    *) docker compose -f "${COMPOSE_FILE}" up -d --no-deps "${service}" ;;
  esac
done

echo "Infrastructure is ready. Starting the Mutex backend locally on port ${SERVER_PORT}..."
echo "Press Ctrl+C to stop Mutex. Shared containers will remain running."

cd "${BACKEND_DIR}"
exec ./mvnw spring-boot:run
