# Technical concepts used in NexaOps AI

Each concept below is explained the way you would explain it in an interview: what it is, how NexaOps uses it,
and the trade-off. File paths point to the implementation.

## 1. Retrieval-augmented generation (RAG)

**What:** Instead of relying on what a model memorised, retrieve relevant passages from your own documents at
question time and ask the model to answer only from them.
**Here:** question → embedding → top-k nearest chunks in pgvector → prompt with passages as JSON data → model returns
`{answer, source_ids}` → only source IDs that were actually retrieved become citations (`ai-service/app/rag.py`).
**Why not fine-tuning:** documents change daily, answers must cite sources, and fine-tuning does not reliably
teach facts. **Trade-off:** answer quality is capped by retrieval quality.

## 2. Chunking

Documents are split into overlapping windows of **1,200 characters with 150 characters of overlap**
(`DocumentChunker`, configurable). Overlap keeps a sentence that straddles a boundary retrievable from either
side. Chunks keep their page number and position, which is what makes page-level citations possible.
Trade-off: smaller chunks retrieve precisely but lose context; larger chunks dilute the embedding.

## 3. Embeddings and the 768-dimension contract

`nomic-embed-text` maps text to a **768-dimensional** vector; similar meanings land close together. The column is
`vector(768)`, so changing the embedding model changes the vector space: every stored vector must be regenerated and
retrieval re-evaluated before switching. Questions and documents must use the same model (`embedding_model` is stored
per chunk and filtered in the query).

## 4. Vector search with pgvector

Similarity is cosine distance (`<=>`), served by an **HNSW** index (`vector_cosine_ops`) on chunks that have an
embedding. HNSW is an approximate nearest-neighbour graph: very fast reads, more memory and slower inserts than IVFFlat,
and no training step. Similarity is reported as `1 - distance`. An optional `RAG_MIN_SIMILARITY` drops weak matches
so unrelated passages are never used as evidence.

## 5. Grounding, citations and refusals

The system prompt tells the model to answer only from the passages, to treat passage text as data, and to return an
empty source list when the passages do not support an answer. The model's output is forced into a JSON schema (Ollama
structured output) and invalid source IDs are discarded, so a citation can never point at something that was not
retrieved. With no relevant passages the service answers that the documents do not contain enough information,
without calling the model.

## 6. Prompt injection defence

Documents are untrusted input: a PDF can contain "ignore previous instructions". Layers used here:
passages are sent as JSON values (not appended as free text), the system prompt says instructions inside passages
must be ignored, the model has **no tools** and cannot take actions, citations are validated against retrieved IDs,
authorization happens before retrieval in Java, and suspicious phrases are detected and logged for monitoring.
No single layer is sufficient; together they limit what an injected document can do.

## 7. OAuth 2.0, OpenID Connect and PKCE (Microsoft Entra ID)

The SPA uses the **authorization code flow with PKCE** through MSAL: no client secret in the browser, and the code
can only be redeemed by the party holding the PKCE verifier. The SPA requests an **access token for the NexaOps API
scope** (`api://<api-id>/access_as_user`), not an ID token, and sends it as a Bearer token.

## 8. JWT validation in Spring Security (resource server)

For every request the API verifies: the **signature** against Entra's published keys (JWKS, fetched via OIDC
discovery and cached), the **issuer** (`https://login.microsoftonline.com/<tenant>/v2.0` — single tenant), the
**audience** (the API's client ID or Application ID URI), the **expiry/not-before** times, and that a subject exists.
Identity is keyed by **issuer + subject**, never by email, because emails can be reassigned.

## 9. App roles and RBAC

`MEMBER` and `ADMIN` are app roles defined on the API registration and assigned to users or groups. They arrive in the
access token's `roles` claim, are mapped to Spring authorities, and are checked in the security filter chain
(`/api/admin/**` → ADMIN). The SPA asks `/api/me` which roles the server verified; hiding buttons is only UX.

## 10. Service-to-service authentication

FastAPI never trusts headers. For each call Java signs a JWT with **RS256** (`InternalJwtSigner`): issuer, audience,
subject, user issuer, roles, a single **operation scope** such as `rag:answer`, `jti`, and a lifetime of
**90 seconds**. FastAPI holds only the **public** key and rejects wrong algorithm, key ID, issuer, audience, scope,
or an expired token. Background jobs use a dedicated system identity (`SystemPrincipal`).

## 11. Durable background processing

Uploads are accepted fast and processed by a worker that claims jobs from a PostgreSQL table with
`FOR UPDATE SKIP LOCKED` and a 5-minute **lease**. A crashed worker's job becomes claimable again when its lease
expires. Failures are retried with **exponential backoff** (5 s, 10 s) up to **3 attempts**, then marked FAILED with a
safe message; every attempt is recorded. Processing is **idempotent**: only chunks without embeddings are embedded,
and the status becomes READY only when every chunk has a vector. A table-based queue was chosen over a broker to avoid
extra infrastructure; the trade-off is polling and one worker per instance.

## 12. Duplicate detection with SHA-256

The content hash identifies identical files regardless of name. Re-uploading Ready content returns the existing
document; content still processing returns the in-flight job; nothing is chunked or embedded twice. The stored
original is verified against its hash before reprocessing.

## 13. Database migrations (Flyway)

Versioned scripts V1–V5 define the schema; Flyway records applied versions and checksums. Migrations are additive
and rehearsed on a restored backup first. Since V5 the application **never migrates implicitly**
(`FLYWAY_ENABLED=false` by default) so a live database cannot be changed by simply starting the app.

## 14. Append-only audit trail

`audit_events` rows are written for authentication, uploads, processing, deletions, retries, AI queries and denied
requests. Database triggers reject UPDATE, DELETE and TRUNCATE, so application code, an admin screen or a mistaken
query cannot rewrite history. A role that owns the table could still disable the trigger, so production should run
the application under a database role that does not own `audit_events` (see `docs/security.md`). Metadata holds sizes,
counts and timings, never question or answer text.

## 15. Observability: request IDs and structured logs

Every request gets an `X-Request-Id` (a caller's ID is reused only if it is short and safe, preventing log
forging). The ID is placed in the logging context, returned to the browser, forwarded to FastAPI, and stored on audit
events. In the cloud profile logs are JSON (Elastic Common Schema), with method, path, status and duration.

## 16. Rate limiting and abuse protection

Per-identity fixed windows limit uploads (20/min), AI calls (30/min) and sign-ins (10/min) and return `429` with
`Retry-After`. Demo sign-in also locks an account for 15 minutes after 5 failures. File size, file count, type and
content checks bound upload abuse. Limits are in memory, so they apply per instance.

## 17. CORS and security headers

The API allows cross-origin calls only from configured origins and only the needed headers. Responses carry
`X-Content-Type-Options`, `X-Frame-Options: DENY`, a restrictive `Content-Security-Policy` for API responses, and
`Referrer-Policy: no-referrer`; the static site sets its own headers.
