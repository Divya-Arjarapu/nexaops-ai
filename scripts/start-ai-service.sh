#!/usr/bin/env bash
# Starts the FastAPI AI service on this machine for the hybrid free-cloud demo.
# Usage: scripts/start-ai-service.sh [env-file]   (default: ai-service/.env.cloud)
# FastAPI binds to 127.0.0.1 only; the ngrok tunnel is the single public entry point and every
# business endpoint still requires a short-lived RS256 token signed by the Java backend.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ENV_FILE="${1:-$ROOT/ai-service/.env.cloud}"
if [[ ! -f "$ENV_FILE" ]]; then
  echo "Missing $ENV_FILE. Copy ai-service/cloud.env.example to ai-service/.env.cloud and fill it in." >&2
  exit 1
fi
set -a
# shellcheck disable=SC1090
source "$ENV_FILE"
set +a
if [[ ! -f "${AI_INTERNAL_JWT_PUBLIC_KEY_PATH:-}" ]]; then
  echo "AI_INTERNAL_JWT_PUBLIC_KEY_PATH does not point to a public key file." >&2
  exit 1
fi
VENV="${VENV:-$ROOT/.venv}"
if [[ ! -x "$VENV/bin/uvicorn" ]]; then
  python3 -m venv "$VENV"
  "$VENV/bin/pip" install -q -r "$ROOT/ai-service/requirements.txt"
fi
curl -fsS "${OLLAMA_BASE_URL:-http://127.0.0.1:11434}/api/tags" >/dev/null \
  || { echo "Ollama is not reachable at ${OLLAMA_BASE_URL:-http://127.0.0.1:11434}. Start the Ollama app first." >&2; exit 1; }
cd "$ROOT/ai-service"
exec "$VENV/bin/uvicorn" app.main:app --host 127.0.0.1 --port "${AI_SERVICE_PORT:-8001}" --proxy-headers
