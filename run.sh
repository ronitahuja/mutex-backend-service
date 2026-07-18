#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE_FILE="${SCRIPT_DIR}/docker-compose.yml"
BACKEND_DIR="${SCRIPT_DIR}/main"
ENV_FILE="${SCRIPT_DIR}/.env"

if ! command -v docker >/dev/null 2>&1; then
  echo "Error: Docker is not installed or is not available in PATH." >&2
  exit 1
fi

if ! docker compose version >/dev/null 2>&1; then
  echo "Error: Docker Compose is not available. Install the Docker Compose plugin first." >&2
  exit 1
fi

if ! docker info >/dev/null 2>&1; then
  echo "Error: Docker is not running. Start Docker Desktop (or another Docker engine) first." >&2
  exit 1
fi

if [[ ! -f "${COMPOSE_FILE}" ]]; then
  echo "Error: Docker Compose file was not found at ${COMPOSE_FILE}." >&2
  exit 1
fi

if [[ ! -x "${BACKEND_DIR}/mvnw" ]]; then
  echo "Error: Maven wrapper is missing or not executable at ${BACKEND_DIR}/mvnw." >&2
  exit 1
fi

# Load Mutex settings without evaluating values as shell commands.
if [[ -f "${ENV_FILE}" ]]; then
  while IFS= read -r line || [[ -n "${line}" ]]; do
    line="${line%$'\r'}"
    [[ -z "${line}" || "${line}" == \#* || "${line}" != *=* ]] && continue

    key="${line%%=*}"
    value="${line#*=}"

    if [[ "${key}" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]]; then
      if [[ "${value}" == \"*\" && "${value}" == *\" ]]; then
        value="${value:1:${#value}-2}"
      elif [[ "${value}" == \'*\' && "${value}" == *\' ]]; then
        value="${value:1:${#value}-2}"
      fi
      export "${key}=${value}"
    fi
  done < "${ENV_FILE}"
fi

if [[ -z "${MONGODB_URI:-}" ]]; then
  echo "Error: MONGODB_URI is missing. Add the Atlas URI to ${ENV_FILE}." >&2
  exit 1
fi

container_condition() {
  docker inspect --format \
    '{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' \
    "$1" 2>/dev/null || true
}

ensure_shared_services() {
  local -a unavailable_services=()
  local service condition

  for service in zookeeper kafka redis; do
    condition="$(container_condition "${service}")"
    case "${condition}" in
      running\|healthy|running\|none)
        echo "Reusing running ${service} container."
        ;;
      running\|unhealthy)
        echo "Restarting unhealthy ${service} container."
        docker restart "${service}" >/dev/null
        unavailable_services+=("${service}")
        ;;
      *)
        unavailable_services+=("${service}")
        ;;
    esac
  done

  if ((${#unavailable_services[@]} > 0)); then
    echo "Starting unavailable shared services: ${unavailable_services[*]}"
    docker compose -f "${COMPOSE_FILE}" up -d --wait "${unavailable_services[@]}"
  fi
}

# The shared Redis volume can be initialized by either backend.
docker volume inspect redis_data >/dev/null 2>&1 || \
  docker volume create redis_data >/dev/null

ensure_shared_services

export REDIS_HOST=localhost
export REDIS_PORT=6379
export REDIS_DATABASE=0
export KAFKA_BOOTSTRAP_SERVERS=localhost:9092
export SERVER_PORT="${SERVER_PORT:-8080}"
export SPRING_DOCKER_COMPOSE_ENABLED=false

echo "Infrastructure is ready. Starting the Mutex backend locally on port ${SERVER_PORT}..."
echo "Press Ctrl+C to stop Mutex. Shared containers will remain running."

cd "${BACKEND_DIR}"
exec ./mvnw spring-boot:run
