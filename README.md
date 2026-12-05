# NexaOps AI

**A private, enterprise knowledge copilot.** Employees sign in with Microsoft Entra ID, ask questions in plain
English, and get answers grounded in company documents, with citations, from open-weight models that run privately.

[![CI](https://github.com/Divya-Arjarapu/nexaops-ai/actions/workflows/ci.yml/badge.svg)](https://github.com/Divya-Arjarapu/nexaops-ai/actions/workflows/ci.yml)

## The problem

In regulated companies such as banks, answers live in scattered policy PDFs, SOPs and runbooks. Employees lose time
searching and asking colleagues, support teams answer the same questions repeatedly, and security teams cannot allow
confidential documents to be pasted into public chatbots, or audit what an AI said to whom.

## What NexaOps AI does

- **Grounded answers with citations.** Retrieval-augmented generation over approved documents; if the documents do
  not support an answer, it says so instead of guessing.
- **Enterprise identity.** Microsoft Entra ID sign-in (OAuth 2.0 code flow with PKCE); the API validates every token
  and enforces MEMBER and ADMIN roles on the server.
- **Private models.** `qwen3:4b` for generation and `nomic-embed-text` (768-d) for embeddings, served by Ollama.
- **Reliable document pipeline.** Multi-file upload, validation, SHA-256 duplicate detection, a durable background
  queue with leases, retries and attempt history.
- **Accountability.** An append-only audit trail of sign-ins, uploads, processing, deletions, AI queries and denied
  requests, plus request IDs traced from the browser through Java to Python.

## Demo

- **Live demo:** https://nexaops-divya-web.onrender.com (free tier: the first load after a quiet spell can take
  about a minute while the API wakes up). AI features answer while the presenter's machine is online; sign-in,
  roles and the audit log work at any time.
- **Video walkthrough:** link added after recording.
- The live demo uses clearly labelled demo accounts (Member and Admin). Microsoft Entra sign-in is implemented but
  not enabled there, because it needs an Entra tenant.
- **Sample documents and demo questions:** [samples/](samples/README.md), about a fictional company, with the
  expected answer for each question.

## Architecture

```mermaid
flowchart LR
  U[Browser: React + MSAL] -->|Bearer token| J[Spring Boot API<br/>Entra validation, RBAC, audit, jobs]
  U -.->|Sign-in, PKCE| E[Microsoft Entra ID]
  J -->|RS256 service token, 90 s, per-operation scope| P[FastAPI AI service]
  P --> O[Ollama: qwen3:4b, nomic-embed-text]
  J --> D[(PostgreSQL + pgvector)]
  P -->|vector search| D
```

Full design, flows and trade-offs: [docs/architecture.md](docs/architecture.md).

| Layer | Technology |
| --- | --- |
| Frontend | React 19, TypeScript, Vite, MSAL Browser |
| Backend | Java 21, Spring Boot 4.1, Spring Security 7 (OAuth2 resource server), JDBC, Flyway |
| AI service | Python 3.12, FastAPI, PyJWT, psycopg 3 |
| Models | Ollama: qwen3:4b (generation), nomic-embed-text (embeddings, 768 dimensions) |
| Data | PostgreSQL 16 + pgvector (HNSW, cosine) |
| Identity | Microsoft Entra ID: single tenant, app roles MEMBER and ADMIN, scope `access_as_user` |
| Delivery | GitHub Actions (tests, gitleaks, Trivy), Docker, Render, Neon, ngrok |

## Features by role

| Member | Admin (everything a Member can do, plus) |
| --- | --- |
| Ask questions and get cited answers | Upload several documents at once and track processing |
| Search passages with similarity scores | Retry failed processing, view attempt history, delete documents |
| Upload shareable documents | Audit & activity: filters, request IDs, operational metrics |
| See their verified role | System health for the AI service and models |
| | Quality tests: run the 50-question eval set from the browser and compare runs |

## Security highlights

Token signature, issuer, audience and expiry validation; deny-by-default routes; per-operation RS256 service tokens
with a 90-second lifetime; upload validation (type, signature, encoding, size); rate limits; prompt-injection
handling with validated citations; no prompts or answers in logs or audit; append-only audit table; secrets only in
environment variables. Details and known gaps: [docs/security.md](docs/security.md).

## Project status

Built as a portfolio project with enterprise patterns; **not production-ready**. The current evidence, what is
verified and what is pending, is kept in [docs/release-readiness.md](docs/release-readiness.md) and
[docs/known-limitations.md](docs/known-limitations.md).

## Run it

- Locally (Docker PostgreSQL, Ollama, all three services): [docs/local-development.md](docs/local-development.md)
- Free cloud demo (Render + Neon + AI on your machine via ngrok, ₹0): [docs/deployment-free-tier.md](docs/deployment-free-tier.md)
- Configuration: [.env.example](.env.example) and [ai-service/cloud.env.example](ai-service/cloud.env.example)
- Tests: [docs/testing.md](docs/testing.md)

## Documentation

| Guide | For |
| --- | --- |
| [User guide](docs/user-guide.md) | Members: sign in, ask, search, upload |
| [Admin guide](docs/admin-guide.md) | Admins: access, documents, audit, health |
| [Architecture](docs/architecture.md) | Components, flows, design decisions |
| [Technical concepts](docs/technical-concepts.md) | RAG, embeddings, pgvector, OAuth2/JWT, service tokens, jobs, audit |
| [API reference](docs/api-reference.md) | Every endpoint, role and status code |
| [Entra setup](docs/entra-authentication.md) | App registrations, roles, verification |
| [Database migrations](docs/database-migrations.md) and [backup and recovery](docs/backup-and-recovery.md) | Schema history and safe changes |
| [Security](docs/security.md) | Controls and gaps |

## AI-assisted development

NexaOps AI was built with AI coding assistants (OpenAI Codex, and Claude for the Phase 4 review, hardening and
deployment work) used as collaborators, not replacements for engineering judgement: design decisions, generated
changes and test results were reviewed before integration. The review in Phase 4, for example, found and fixed a
background-worker defect that unit tests had missed.

## License

The original NexaOps AI project code is proprietary. Copying, modifying, distributing, sublicensing, publishing, or
commercially exploiting it requires written permission from the copyright owner. This notice applies to original
project code and does not replace the licences governing third-party components. See [LICENSE](LICENSE).
