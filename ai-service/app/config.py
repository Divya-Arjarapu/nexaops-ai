import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    ollama_base_url: str = "http://localhost:11434"
    generation_model: str = "qwen3:4b"
    embedding_model: str = "nomic-embed-text"
    embedding_timeout_seconds: float = 120.0
    generation_timeout_seconds: float = 120.0
    embedding_max_batch: int = 32
    embedding_max_text_chars: int = 10000
    postgres_host: str = "127.0.0.1"
    postgres_port: int = 5432
    postgres_database: str = "nexaops"
    postgres_user: str = "nexaops"
    postgres_password: str = ""
    postgres_sslmode: str = "prefer"
    internal_token_issuer: str = "nexaops-backend"
    internal_token_audience: str = "nexaops-ai-service"
    internal_token_key_id: str = "local-key"
    internal_token_public_key_path: str = ""
    retrieval_db_connect_timeout_seconds: float = 3.0
    retrieval_db_query_timeout_seconds: float = 10.0
    retrieval_db_public_dns_fallback: bool = True
    retrieval_query_max_chars: int = 2000
    retrieval_default_top_k: int = 5
    retrieval_max_top_k: int = 10
    rag_min_similarity: float = 0.0

    @classmethod
    def from_environment(cls) -> "Settings":
        return cls(
            ollama_base_url=os.getenv("OLLAMA_BASE_URL", cls.ollama_base_url).rstrip("/"),
            generation_model=os.getenv(
                "OLLAMA_GENERATION_MODEL", cls.generation_model
            ),
            embedding_model=os.getenv("OLLAMA_EMBEDDING_MODEL", cls.embedding_model),
            embedding_timeout_seconds=float(
                os.getenv("OLLAMA_EMBEDDING_TIMEOUT_SECONDS", "120")
            ),
            generation_timeout_seconds=float(
                os.getenv("OLLAMA_GENERATION_TIMEOUT_SECONDS", "120")
            ),
            embedding_max_batch=int(os.getenv("OLLAMA_EMBEDDING_MAX_BATCH", "32")),
            embedding_max_text_chars=int(
                os.getenv("OLLAMA_EMBEDDING_MAX_TEXT_CHARS", "10000")
            ),
            postgres_host=os.getenv("POSTGRES_HOST", cls.postgres_host),
            postgres_port=int(os.getenv("POSTGRES_PORT", str(cls.postgres_port))),
            postgres_database=os.getenv("POSTGRES_DB", cls.postgres_database),
            postgres_user=os.getenv("POSTGRES_USER", cls.postgres_user),
            postgres_password=os.getenv("POSTGRES_PASSWORD", ""),
            postgres_sslmode=_sslmode(os.getenv("POSTGRES_SSLMODE", "prefer")),
            internal_token_issuer=os.getenv("AI_INTERNAL_JWT_ISSUER", cls.internal_token_issuer),
            internal_token_audience=os.getenv("AI_INTERNAL_JWT_AUDIENCE", cls.internal_token_audience),
            internal_token_key_id=os.getenv("AI_INTERNAL_JWT_KEY_ID", cls.internal_token_key_id),
            internal_token_public_key_path=os.getenv("AI_INTERNAL_JWT_PUBLIC_KEY_PATH", ""),
            retrieval_db_connect_timeout_seconds=float(
                os.getenv("RETRIEVAL_DB_CONNECT_TIMEOUT_SECONDS", "3")
            ),
            retrieval_db_query_timeout_seconds=float(
                os.getenv("RETRIEVAL_DB_QUERY_TIMEOUT_SECONDS", "10")
            ),
            retrieval_db_public_dns_fallback=_flag(
                os.getenv("RETRIEVAL_DB_PUBLIC_DNS_FALLBACK", "true")
            ),
            retrieval_query_max_chars=int(
                os.getenv("RETRIEVAL_QUERY_MAX_CHARS", "2000")
            ),
            retrieval_default_top_k=int(os.getenv("RETRIEVAL_DEFAULT_TOP_K", "5")),
            retrieval_max_top_k=min(int(os.getenv("RETRIEVAL_MAX_TOP_K", "10")), 10),
            rag_min_similarity=min(max(float(os.getenv("RAG_MIN_SIMILARITY", "0")), 0.0), 1.0),
        )


_SSL_MODES = {"disable", "allow", "prefer", "require", "verify-ca", "verify-full"}


def _flag(value: str) -> bool:
    """Anything other than an explicit off value keeps the feature on."""
    return (value or "").strip().lower() not in {"0", "false", "no", "off"}


def _sslmode(value: str) -> str:
    """Only accept libpq's documented SSL modes; anything else falls back to the safe 'require'."""
    candidate = (value or "").strip().lower()
    return candidate if candidate in _SSL_MODES else "require"
