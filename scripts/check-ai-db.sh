#!/usr/bin/env bash
# Checks that the AI service settings on this machine can reach the cloud database (Neon).
# Usage: bash scripts/check-ai-db.sh [env-file]   (default: ai-service/.env.cloud)
# It prints the host, database, user and the outcome. It never prints the password.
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
VENV="${VENV:-$ROOT/.venv}"
"$VENV/bin/python" - <<'PY'
import os
import re

import psycopg

host = os.getenv("POSTGRES_HOST", "")
port = os.getenv("POSTGRES_PORT", "5432")
database = os.getenv("POSTGRES_DB", "")
user = os.getenv("POSTGRES_USER", "")
password = os.getenv("POSTGRES_PASSWORD", "")
sslmode = os.getenv("POSTGRES_SSLMODE", "prefer")

if not re.fullmatch(r"[A-Za-z0-9.-]+", host):
    print("FAILED: POSTGRES_HOST must be only the host name, for example ep-xxx.ap-southeast-1.aws.neon.tech")
    print("        (not a full postgresql:// connection string). Its value is not printed here.")
    raise SystemExit(1)
print(f"Host: {host}  Port: {port}  Database: {database}  User: {user}  SSL mode: {sslmode}")
if not password:
    print("FAILED: POSTGRES_PASSWORD is empty in the env file.")
    raise SystemExit(1)
print(f"Password: set ({len(password)} characters, not shown)")
if "-pooler." in host:
    print("Note: this is the pooled host. The direct host (without -pooler) is recommended.")

try:
    with psycopg.connect(host=host, port=int(port), dbname=database, user=user, password=password,
                         sslmode=sslmode, connect_timeout=10) as connection:
        chunks = connection.execute(
            "SELECT count(*) FROM nexaops.document_chunks WHERE embedding IS NOT NULL").fetchone()[0]
        documents = connection.execute("SELECT count(*) FROM nexaops.documents").fetchone()[0]
        connection.execute("SELECT '[1,2,3]'::public.vector")
    print(f"OK: connected. Documents: {documents}. Embedded passages: {chunks}. pgvector type: available.")
except Exception as exc:  # report the database's own message, which never contains the password
    print(f"FAILED: {type(exc).__name__}: {str(exc).strip()}")
    raise SystemExit(1)
PY
