# Release readiness (GO/NO-GO)

Decision as of 3 December 2026: **NO-GO for production. GO for a clearly labelled portfolio demo** once the
items marked *pending* below are verified on the deployed demo.

## Evidence

| Requirement | Evidence | Status |
| --- | --- | --- |
| Python AI service tests | 45 passed (Python 3.12, local workspace run) | Verified |
| Frontend tests, lint, production build | 28 passed, lint clean, build succeeded | Verified |
| Java backend tests | Baseline before this phase: 67 tests, 0 failures, 1 skipped (Codex run on the Phase 3 work). Current branch: pending first Maven/CI run | Pending |
| Migrations V1–V5 | Applied in order on PostgreSQL 16 + pgvector; audit triggers block UPDATE/DELETE/TRUNCATE; storage-key check blocks path traversal | Verified (scratch database) |
| Background processing defect | Worker now runs under a system identity; regression test added | Fixed; Java run pending |
| Real Entra sign-in (MEMBER, ADMIN) | Tenant registrations in progress | Pending |
| Backend authorization | MockMvc tests for 401/403 and demo roles | Pending Java run |
| Cloud deployment (Render + Neon + ngrok) | Blueprint and Dockerfile ready | Pending |
| End-to-end journey on the deployed demo | Upload → Ready → cited answer → audit | Pending |
| RAG evaluation | Not yet run | Not started |
| Performance / load | Not yet measured | Not started |
| Backup restore rehearsal | Procedure documented, not yet run | Not started |
| Live local database migration | Not approved | Blocked (needs approval) |

## Why NO-GO for production

No per-document access control, CPU-only inference on a personal machine, free-tier sleep and limits, unmeasured
answer quality and load, report-only vulnerability scans, and the application database role owns the audit table.
