# Release readiness (GO/NO-GO)

Decision as of 4 December 2026: **NO-GO for production. GO for a clearly labelled portfolio demo** once the
cited-answer path, marked *pending* below, is verified on the deployed demo.

## Evidence

| Requirement | Evidence | Status |
| --- | --- | --- |
| Python AI service tests | 45 passed (Python 3.12, local workspace run) | Verified |
| Frontend tests, lint, production build | 28 passed, lint clean, build succeeded | Verified |
| Java backend tests | `mvn -B test` on the developer's Mac, 4 Dec 2026, commit 5af3e99: 89 run, 0 failures, 0 errors, 4 skipped (database tests, which run in CI). The first run found a 500-instead-of-401 defect, fixed in 5af3e99 | Verified |
| Migrations V1–V5 | Applied in order on PostgreSQL 16 + pgvector; audit triggers block UPDATE/DELETE/TRUNCATE; storage-key check blocks path traversal | Verified (scratch database) |
| Background processing defect | Worker now runs under a system identity; regression test passes | Verified (unit test) |
| Real Entra sign-in (MEMBER, ADMIN) | The developer's personal Microsoft account has no Entra tenant (AADSTS16000, routed to the default "Microsoft Services" tenant). Entra code paths are covered by unit tests only | Blocked (no tenant) |
| Backend authorization | MockMvc tests: 401 without or with invalid tokens, 403 for Member on admin routes, demo role sessions | Verified (tests) |
| Cloud deployment (Render + Neon + ngrok) | 4 Dec 2026: API `/api/health` UP; `/api/auth/options` returns `demoEnabled: true`, `entraConfigured: false`; website served; AI tunnel `/health` 200 in 99 ms; `/health/ollama` and `/rag/answer` return 401 without a service token; `/docs` returns 404 | Verified (live) |
| Demo sign-in and audit trail | Admin sign-in works on the live site. A failed attempt was recorded as `DEMO_SIGN_IN` with status 401 and the username; `SESSION_START` events were recorded | Verified (live) |
| System health | Java backend, Python AI service, Ollama, qwen3:4b and nomic-embed-text all reported Available | Verified (live) |
| Upload → Ready | Three sample text documents (`samples/knowledge-base`) uploaded together through the UI: all READY, every chunk embedded, 19.5 s from click to the last READY. The SHA-256 of each upload matched the repository copy | Verified (live) |
| Cited answer on the deployed demo | 4 Dec 2026: questions and passage search return 503 in under 1 s because the AI service on the Mac cannot connect to Neon (retrieval runs there). Diagnose with `bash scripts/check-ai-db.sh` | Pending |
| Member denied admin pages (live) | Not yet tried on the live site; covered by MockMvc tests | Pending |
| RAG evaluation | Not yet run | Not started |
| Performance / load | Not yet measured | Not started |
| Backup restore rehearsal | Procedure documented, not yet run | Not started |
| Live local database migration | Not approved | Blocked (needs approval) |

## Why NO-GO for production

No per-document access control, CPU-only inference on a personal machine, free-tier sleep and limits, unmeasured
answer quality and load, report-only vulnerability scans, and the application database role owns the audit table.
