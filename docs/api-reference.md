# API reference

Base URL: `/api` (Spring Boot). All responses are JSON. Every response carries `X-Request-Id`.
Errors use `{"message": "..."}` with a safe, user-facing message; stack traces are never returned.
Authentication is `Authorization: Bearer <token>` with a Microsoft Entra access token for the NexaOps API scope or a
demo session token.

## Public

| Method | Path | Purpose | Responses |
| --- | --- | --- | --- |
| GET | `/api/health` | Liveness of the API only | 200 |
| GET | `/api/auth/options` | Which sign-in methods this deployment offers | 200 `{demoEnabled, entraConfigured}` |
| POST | `/api/auth/demo/login` | Demo account sign-in `{username, password}` | 200 `{token, expiresAt, username, displayName, roles}`, 401, 404 (demo off), 429 |
| POST | `/api/admin/login` | Legacy single-admin sign-in (disabled in the cloud demo) | 200, 401, 410 (disabled) |

## Any authenticated user

| Method | Path | Purpose | Responses |
| --- | --- | --- | --- |
| GET | `/api/me` | The server's verified view of the caller | 200 `{displayName, authMethod: ENTRA, DEMO or LEGACY, roles}` |
| POST | `/api/auth/demo/logout` | End a demo session | 204 |

## MEMBER or ADMIN

| Method | Path | Purpose | Responses |
| --- | --- | --- | --- |
| POST | `/api/documents` | Upload one file (multipart field `file`) | 202 queued, 200 identical content already READY, 400/413/415/422 validation, 429 |
| GET | `/api/documents/{id}` | Processing status of a document | 200, 400, 404 |
| POST | `/api/retrieval/search` | Top-k passages `{query, top_k}` (top_k 1–10, default 5) | 200 `{query, results[], result_count}`, 400, 429, 502/503 AI unavailable |
| POST | `/api/rag/answer` | Grounded answer `{query, top_k}` | 200 `{query, answer, has_context, citations[], sources[]}`, 400, 429, 502/503 |

## ADMIN

| Method | Path | Purpose | Responses |
| --- | --- | --- | --- |
| GET | `/api/admin/documents` | All documents with status, chunk/vector counts, attempts, uploader | 200, 503 |
| DELETE | `/api/admin/documents/{id}` | Delete a document, its chunks and vectors; queue original removal | 204, 400, 404, 503 |
| POST | `/api/admin/documents/{id}/retry` | Re-queue a FAILED document from its stored original | 202, 409, 503 |
| GET | `/api/admin/documents/{id}/history` | Processing attempts | 200 |
| POST | `/api/documents/{id}/embeddings` | Generate missing embeddings for one document (recovery tool) | 200, 404, 502/503 |
| GET | `/api/admin/audit` | Audit events; query `actor, action, outcome, from, to` (ISO-8601), `page`, `size` ≤ 100 | 200 `{items[], page, size, total}`, 400 |
| GET | `/api/admin/metrics` | Operational metrics computed from stored data | 200 |
| GET | `/api/ai/health` | AI service, Ollama and model diagnostics | 200 |

Status codes from the security layer: **401** no or invalid token (with a `WWW-Authenticate: Bearer` challenge),
**403** valid token without the required role. Both are audited when a token was presented.

## Internal AI service (FastAPI, not public)

Every route except `/health` requires an RS256 service token from the backend whose `scope` matches the route.

| Method | Path | Scope |
| --- | --- | --- |
| GET | `/health` | none (liveness only) |
| GET | `/health/ollama` | `ai:health` |
| POST | `/documents/extract` | `document:extract` |
| POST | `/embeddings/generate` | `embedding:generate` |
| POST | `/retrieval/search` | `retrieval:search` |
| POST | `/rag/answer` | `rag:answer` |
