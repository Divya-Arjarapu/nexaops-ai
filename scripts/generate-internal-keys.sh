#!/usr/bin/env bash
# Generates the RS256 key pair for Java -> FastAPI service tokens OUTSIDE the repository.
# The private key goes to the backend host only (Render Secret File); the public key stays with the AI service.
set -euo pipefail
DIR="${1:-$HOME/.nexaops/keys}"
mkdir -p "$DIR"
chmod 700 "$DIR"
if [[ -f "$DIR/internal-jwt-private.pem" ]]; then
  echo "Keys already exist in $DIR (not overwritten)."
  exit 0
fi
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$DIR/internal-jwt-private.pem"
openssl pkey -in "$DIR/internal-jwt-private.pem" -pubout -out "$DIR/internal-jwt-public.pem"
chmod 600 "$DIR/internal-jwt-private.pem"
echo "Created $DIR/internal-jwt-private.pem (keep secret) and $DIR/internal-jwt-public.pem"
