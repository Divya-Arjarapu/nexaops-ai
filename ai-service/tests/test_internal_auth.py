import asyncio

import httpx
import jwt
import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi import HTTPException, status
from fastapi.security import HTTPAuthorizationCredentials

from app.config import Settings
from app.main import app
from app.security import _load_public_key, require_internal_scope


def test_business_and_diagnostic_routes_reject_missing_internal_tokens():
    async def send_requests():
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app), base_url="http://testserver"
        ) as client:
            return await asyncio.gather(
                client.post("/documents/extract"),
                client.post("/embeddings/generate", json={"texts": ["x"]}),
                client.post("/retrieval/search", json={"query": "x"}),
                client.post("/rag/answer", json={"query": "x"}),
                client.get("/health/ollama"),
            )

    responses = asyncio.run(send_requests())

    assert [response.status_code for response in responses] == [401] * 5


def test_minimal_liveness_health_remains_public():
    async def send_request():
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app), base_url="http://testserver"
        ) as client:
            return await client.get("/health")

    response = asyncio.run(send_request())
    assert response.status_code == 200


def test_internal_identity_requires_signature_and_exact_scope(tmp_path):
    private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    public_path = tmp_path / "internal-public.pem"
    public_path.write_bytes(private_key.public_key().public_bytes(
        serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo
    ))
    _load_public_key.cache_clear()
    settings = Settings(
        internal_token_issuer="nexaops-backend", internal_token_audience="nexaops-ai-service",
        internal_token_key_id="test-key", internal_token_public_key_path=str(public_path),
    )

    def make_token(scope="embedding:generate", key=private_key, **overrides):
        import time

        now = int(time.time())
        claims = {
            "iss": "nexaops-backend", "aud": "nexaops-ai-service", "sub": "user-subject",
            "user_issuer": "https://login.microsoftonline.com/tenant/v2.0",
            "roles": ["MEMBER"], "scope": scope, "iat": now, "nbf": now,
            "exp": now + 60, "jti": "test-id",
        }
        claims.update(overrides)
        return jwt.encode(claims, key, algorithm="RS256", headers={"kid": "test-key"})

    dependency = require_internal_scope("embedding:generate")

    async def run(token):
        return await dependency(
            HTTPAuthorizationCredentials(scheme="Bearer", credentials=token), settings
        )

    identity = asyncio.run(run(make_token()))
    assert identity.subject == "user-subject"
    assert identity.roles == ("MEMBER",)

    with pytest.raises(HTTPException) as wrong_scope:
        asyncio.run(run(make_token(scope="rag:answer")))
    assert wrong_scope.value.status_code == status.HTTP_403_FORBIDDEN

    for invalid_claims in (
        {"exp": 1},
        {"iss": "https://attacker.test"},
        {"aud": "another-service"},
    ):
        with pytest.raises(HTTPException) as invalid_claim:
            asyncio.run(run(make_token(**invalid_claims)))
        assert invalid_claim.value.status_code == status.HTTP_401_UNAUTHORIZED

    other_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    with pytest.raises(HTTPException) as invalid_signature:
        asyncio.run(run(make_token(key=other_key)))
    assert invalid_signature.value.status_code == status.HTTP_401_UNAUTHORIZED
