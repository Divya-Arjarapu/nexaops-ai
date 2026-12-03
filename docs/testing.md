# Testing

| Suite | Command | What it covers |
| --- | --- | --- |
| Java backend | `cd backend && mvn -B verify` | Controllers and security (MockMvc: 401/403, demo sessions, request IDs), services, chunking, upload validation, internal token signing, worker identity, audit, rate limits |
| Java + database | `NEXAOPS_DB_TESTS=true PHASE3_SCRATCH_TEST=true` plus `POSTGRES_*` for a **disposable** database | Flyway V1–V5, vector(768) column, append-only audit triggers, database file store, job leasing and recovery |
| Python AI service | `cd ai-service && python -m pytest -q` | Internal token verification, extraction, embeddings, retrieval, RAG grounding, citation validation, injection handling, request IDs, SSL settings |
| Frontend | `cd frontend && npm test && npx oxlint && npm run build` | API clients, auth/session handling, audit queries, upload coordination, production build |
| CI | `.github/workflows/ci.yml` | All of the above on every push, with PostgreSQL + pgvector, plus gitleaks, Trivy dependency and image scans |

Never point the database tests at a live database: they apply migrations and insert test rows.

## Latest recorded results

Results are recorded with their date and environment in `docs/release-readiness.md`. Do not copy numbers into other
documents without re-running the suites.
