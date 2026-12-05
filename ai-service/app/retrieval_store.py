import asyncio
import logging
import math
from typing import Any

import psycopg
from psycopg.rows import dict_row

from app.db_address import DatabaseAddressResolver, default_address_resolver

logger = logging.getLogger("nexaops.retrieval")

# A connection that fails at once (a network blip, a database that is waking up) often works a moment
# later, so connection failures get two more tries. Query errors are not retried: they would fail again.
_CONNECT_ATTEMPTS = 3
_RETRY_DELAYS_SECONDS = (0.5, 1.5)
_MAX_LOGGED_ERROR_CHARS = 1200


RETRIEVAL_SQL = """
SELECT
    d.id::text AS document_id,
    d.original_filename AS filename,
    c.id::text AS chunk_id,
    c.chunk_index,
    c.page_number,
    c.section_title,
    c.source_locator,
    c.content AS text,
    1 - (c.embedding <=> %s::public.vector) AS similarity_score
FROM nexaops.document_chunks AS c
JOIN nexaops.documents AS d ON d.id = c.document_id
WHERE c.embedding IS NOT NULL
  AND c.embedding_model = %s
ORDER BY c.embedding <=> %s::public.vector ASC
LIMIT %s
"""


class RetrievalStoreError(RuntimeError):
    """Safe failure raised when PostgreSQL retrieval cannot complete."""


class PostgresVectorStore:
    def __init__(
        self,
        *,
        host: str,
        port: int,
        database: str,
        user: str,
        password: str,
        connect_timeout_seconds: float = 3.0,
        query_timeout_seconds: float = 10.0,
        sslmode: str = "prefer",
        public_dns_fallback: bool = True,
        address_resolver: DatabaseAddressResolver | None = None,
    ) -> None:
        self._host = host
        self._port = port
        self._database = database
        self._user = user
        self._password = password
        self._connect_timeout_seconds = connect_timeout_seconds
        self._query_timeout_seconds = query_timeout_seconds
        self._sslmode = sslmode
        self._public_dns_fallback = public_dns_fallback
        self._address_resolver = address_resolver or default_address_resolver

    async def search(
        self, query_embedding: list[float], embedding_model: str, top_k: int
    ) -> list[dict[str, Any]]:
        if not self._password:
            raise RetrievalStoreError(
                "PostgreSQL credentials are not configured for semantic retrieval."
            )
        vector = "[" + ",".join(str(value) for value in query_embedding) + "]"
        try:
            async with asyncio.timeout(self._query_timeout_seconds):
                rows = await self._search_with_retries(vector, embedding_model, top_k)
        except TimeoutError as exc:
            logger.error(
                "PostgreSQL retrieval timed out after %s seconds (host %s).",
                self._query_timeout_seconds,
                self._host,
            )
            raise RetrievalStoreError("The PostgreSQL retrieval query timed out.") from exc
        except (psycopg.Error, OSError) as exc:
            # The client only sees a generic message; this log line on the AI machine keeps the real reason.
            logger.error(
                "PostgreSQL retrieval failed (host %s): %s", self._host, self._describe(exc)
            )
            raise RetrievalStoreError("The PostgreSQL retrieval service is unavailable.") from exc

        results: list[dict[str, Any]] = []
        for row in rows:
            try:
                score = float(row["similarity_score"])
            except (TypeError, ValueError, OverflowError) as exc:
                raise RetrievalStoreError(
                    "PostgreSQL returned an invalid similarity score."
                ) from exc
            if not math.isfinite(score):
                raise RetrievalStoreError("PostgreSQL returned an invalid similarity score.")
            results.append(
                {
                    "document_id": row["document_id"],
                    "filename": row["filename"],
                    "chunk_id": row["chunk_id"],
                    "chunk_index": row["chunk_index"],
                    "page_number": row["page_number"],
                    "section_title": row["section_title"],
                    "source_locator": row["source_locator"],
                    "text": row["text"],
                    "similarity_score": score,
                }
            )
        return results

    async def _search_with_retries(
        self, vector: str, embedding_model: str, top_k: int
    ) -> list[dict[str, Any]]:
        for attempt in range(1, _CONNECT_ATTEMPTS + 1):
            try:
                return await self._search_once(vector, embedding_model, top_k)
            except (psycopg.OperationalError, OSError) as exc:
                if attempt == _CONNECT_ATTEMPTS or not _is_retryable(exc):
                    raise
                delay = _RETRY_DELAYS_SECONDS[attempt - 1]
                logger.warning(
                    "PostgreSQL connection attempt %s of %s failed (host %s), retrying in %s s: %s",
                    attempt,
                    _CONNECT_ATTEMPTS,
                    self._host,
                    delay,
                    self._describe(exc),
                )
                await asyncio.sleep(delay)
        raise AssertionError("unreachable")

    async def _search_once(
        self, vector: str, embedding_model: str, top_k: int
    ) -> list[dict[str, Any]]:
        timeout = min(self._connect_timeout_seconds, 60.0)
        params: dict[str, Any] = {
            "host": self._host,
            "port": self._port,
            "dbname": self._database,
            "user": self._user,
            "password": self._password,
            "connect_timeout": max(1, math.ceil(timeout)),
            "sslmode": self._sslmode,
        }
        addresses = await self._address_resolver.addresses(
            self._host, self._port, public_dns=self._public_dns_fallback
        )
        if addresses:
            # One attempt per address. libpq connects to hostaddr but still sends the host name for TLS
            # (SNI), which is what the driver does after its own lookup, so Neon's routing is unchanged.
            params["host"] = ",".join([self._host] * len(addresses))
            params["hostaddr"] = ",".join(addresses)
        async with await psycopg.AsyncConnection.connect(**params) as connection:
            async with connection.cursor(row_factory=dict_row) as cursor:
                await cursor.execute(
                    "SELECT set_config('statement_timeout', %s, true)",
                    (f"{math.ceil(self._query_timeout_seconds * 1000)}ms",),
                )
                await cursor.execute(
                    RETRIEVAL_SQL,
                    (vector, embedding_model, vector, top_k),
                )
                return await cursor.fetchall()

    def _describe(self, exc: BaseException) -> str:
        """One log-safe line: the error type and the database's own message, never the password."""
        text = " ".join(str(exc).split())
        if self._password:
            text = text.replace(self._password, "***")
        if len(text) > _MAX_LOGGED_ERROR_CHARS:
            text = text[:_MAX_LOGGED_ERROR_CHARS] + "..."
        return f"{type(exc).__name__}: {text}" if text else type(exc).__name__


def _is_retryable(exc: BaseException) -> bool:
    if isinstance(exc, psycopg.errors.QueryCanceled):
        return False  # the statement_timeout fired: the query itself is slow, a retry would be slow too
    return "password authentication failed" not in str(exc)
