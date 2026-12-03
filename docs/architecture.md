# Architecture

NexaOps AI is a three-service retrieval-augmented generation (RAG) application: a React SPA, a Spring Boot API
that owns identity, authorization, persistence and orchestration, and an internal FastAPI service that owns
document extraction, embeddings, retrieval and answer generation with local Ollama models. PostgreSQL with
pgvector stores documents, chunks, 768-dimensional vectors, jobs and the audit trail.

## System context

```mermaid
flowchart TB
  subgraph Users
    M[Member]
    AD[Admin]
  end
  subgraph Browser
    SPA[React + TypeScript SPA<br/>MSAL.js]
  end
  subgraph Backend [Spring Boot 4 / Java 21]
    SEC[Security filter chain<br/>OAuth2 resource server, demo sessions, RBAC]
    API[REST controllers<br/>documents, retrieval, RAG, admin, audit]
    JOB[Durable job worker<br/>leases, retries, backoff]
    AUD[Audit service<br/>append-only]
    SIGN[Internal token signer<br/>RS256, 90 s, per-operation scope]
  end
  subgraph AI [FastAPI / Python 3.12 - internal]
    VER[Token verifier]
    EXT[Extraction<br/>PDF, TXT]
    EMB[Embeddings<br/>nomic-embed-text 768-d]
    RET[Retrieval<br/>pgvector cosine]
    RAG[Grounded answer<br/>qwen3:4b, JSON output]
  end
  OLL[Ollama]
  DB[(PostgreSQL 16 + pgvector<br/>schema nexaops)]
  ENTRA[Microsoft Entra ID]

  M --> SPA
  AD --> SPA
  SPA -- "OIDC code flow + PKCE" --> ENTRA
  SPA -- "Bearer access token" --> SEC --> API
  SEC -- "JWKS, issuer, audience" --> ENTRA
  API --> AUD --> DB
  API --> DB
  JOB --> DB
  API --> SIGN --> VER
  JOB --> SIGN
  VER --> EXT
  VER --> EMB --> OLL
  VER --> RET --> DB
  VER --> RAG --> OLL
  RAG --> RET
```

## Components

| Component | Responsibility | Key technology |
| --- | --- | --- |
| SPA (`frontend/`) | Sign-in (Entra or labelled demo accounts), chat, passage search, uploads, admin documents, audit view | React 19, TypeScript, Vite, MSAL Browser |
| API (`backend/`) | Token validation, role checks, user registry, upload validation, durable processing, orchestration, audit, rate limits | Spring Boot 4.1, Spring Security 7, JDBC, Flyway |
| AI service (`ai-service/`) | Text extraction, chunk embeddings, vector search, grounded answers with citations | FastAPI, PyJWT, psycopg 3, httpx |
| Models | Generation `qwen3:4b`; embeddings `nomic-embed-text` (768 dimensions) | Ollama |
| Database | Documents, chunks + vectors (HNSW, cosine), users, jobs, attempts, originals, audit events | PostgreSQL 16, pgvector |
| Identity | Single-tenant app registrations, app roles MEMBER/ADMIN, delegated scope `access_as_user` | Microsoft Entra ID |

## Key flows

### Upload → Ready (asynchronous, durable)

```mermaid
sequenceDiagram
  participant U as User (Member/Admin)
  participant A as Spring Boot API
  participant D as PostgreSQL
  participant W as Job worker (system identity)
  participant F as FastAPI
  participant O as Ollama
  U->>A: POST /api/documents (file)
  A->>A: Validate extension, MIME, PDF signature/UTF-8, size, SHA-256
  A->>D: Register document (duplicate check by hash), store original, enqueue job (one transaction)
  A-->>U: 202 UPLOADED (or 200 READY if identical content already indexed)
  loop every poll interval
    W->>D: Claim next job (FOR UPDATE SKIP LOCKED, 5-min lease)
  end
  W->>F: /documents/extract (RS256 token, scope document:extract)
  F-->>W: Pages of text
  W->>W: Chunk (1200 chars, 150 overlap)
  W->>D: Store chunks
  W->>F: /embeddings/generate (scope embedding:generate)
  F->>O: Embed batches
  W->>D: Persist only missing vectors, mark READY, record attempt
  Note over W,D: Failure → RETRY with backoff (5 s, 10 s, ...) up to 3 attempts, then FAILED with a safe message
```

### Ask → grounded answer

```mermaid
sequenceDiagram
  participant U as User
  participant A as Spring Boot API
  participant F as FastAPI
  participant O as Ollama
  participant D as pgvector
  U->>A: POST /api/rag/answer {query, top_k}
  A->>A: Validate token + role, rate limit, assign X-Request-Id
  A->>F: /rag/answer (scope rag:answer, X-Request-Id)
  F->>O: Embed the question
  F->>D: Top-k nearest chunks by cosine distance
  F->>O: Generate with passages as JSON data and a strict schema {answer, source_ids}
  F->>F: Keep only source IDs that were actually retrieved
  F-->>A: Answer + citations (or "not enough information")
  A->>A: Audit RAG_QUERY (sizes and timing only)
  A-->>U: Answer with citations
```

## Design decisions

| Decision | Why | Trade-off |
| --- | --- | --- |
| RAG instead of fine-tuning | Answers must follow documents that change daily and must cite sources | Quality depends on chunking and retrieval |
| pgvector in PostgreSQL | One database for metadata, vectors, jobs and audit; transactional consistency | Fewer vector-specific features than a dedicated vector database |
| Local open-weight models (Ollama) | Confidential documents never leave the company boundary | Slower on CPU; needs GPU capacity to scale |
| Java owns identity and data; Python owns AI | Each language does what its ecosystem does best; AI service stays private | Two services to operate; contract tests needed |
| Signed per-operation service tokens | FastAPI never trusts headers; a stolen token works for one operation for 90 s | Key management (rotate the RS256 key pair) |
| Durable job table instead of a message broker | Restart-safe retries with no extra infrastructure on free hosting | Polling; one worker per instance |
| Append-only audit table with triggers | Tamper resistance even against application bugs | Retention needs an explicit, reviewed maintenance step |

See `docs/technical-concepts.md` for how each piece works, and `docs/security.md` for the controls.
