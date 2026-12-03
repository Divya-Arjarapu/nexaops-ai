from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

import jwt
from fastapi import Depends, HTTPException, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from jwt import InvalidTokenError

from app.config import Settings

_bearer = HTTPBearer(auto_error=False)


@dataclass(frozen=True)
class InternalIdentity:
    subject: str
    user_issuer: str
    roles: tuple[str, ...]
    scope: str


def get_internal_settings() -> Settings:
    return Settings.from_environment()


@lru_cache(maxsize=8)
def _load_public_key(path: str) -> str:
    return Path(path).read_text(encoding="utf-8")


def require_internal_scope(required_scope: str):
    async def verify_internal_token(
        credentials: HTTPAuthorizationCredentials | None = Depends(_bearer),
        settings: Settings = Depends(get_internal_settings),
    ) -> InternalIdentity:
        if credentials is None or credentials.scheme.lower() != "bearer":
            raise HTTPException(status.HTTP_401_UNAUTHORIZED, "A signed internal service token is required.")
        if not settings.internal_token_public_key_path:
            raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "Internal token verification is not configured.")

        try:
            header = jwt.get_unverified_header(credentials.credentials)
            if header.get("alg") != "RS256" or header.get("kid") != settings.internal_token_key_id:
                raise InvalidTokenError("Unexpected signing key.")
            key = _load_public_key(settings.internal_token_public_key_path)
            claims = jwt.decode(
                credentials.credentials,
                key,
                algorithms=["RS256"],
                issuer=settings.internal_token_issuer,
                audience=settings.internal_token_audience,
                options={"require": ["iss", "aud", "sub", "user_issuer", "roles", "scope", "iat", "nbf", "exp", "jti"]},
                leeway=1,
            )
        except FileNotFoundError as exc:
            raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "Internal token verification is not configured.") from exc
        except InvalidTokenError as exc:
            raise HTTPException(status.HTTP_401_UNAUTHORIZED, "The internal service token is invalid or expired.") from exc

        subject = claims.get("sub")
        user_issuer = claims.get("user_issuer")
        roles = claims.get("roles")
        scope = claims.get("scope")
        if (
            not isinstance(subject, str)
            or not subject.strip()
            or not isinstance(user_issuer, str)
            or not user_issuer.strip()
            or not isinstance(roles, list)
            or any(role not in {"MEMBER", "ADMIN"} for role in roles)
            or scope != required_scope
        ):
            raise HTTPException(status.HTTP_403_FORBIDDEN, "The internal service token lacks the required identity or scope.")

        return InternalIdentity(subject, user_issuer, tuple(roles), scope)

    return verify_internal_token


require_document_extraction = require_internal_scope("document:extract")
require_embedding_generation = require_internal_scope("embedding:generate")
require_retrieval_search = require_internal_scope("retrieval:search")
require_rag_answer = require_internal_scope("rag:answer")
require_ai_health = require_internal_scope("ai:health")
