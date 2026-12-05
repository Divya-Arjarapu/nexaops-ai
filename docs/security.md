# Security

## Controls in place

| Area | Control | Where |
| --- | --- | --- |
| Authentication | Entra ID OIDC code flow + PKCE in the SPA; API validates signature (JWKS), issuer, audience, expiry, subject | `EntraSecurityConfiguration` |
| Demo access | Disabled by default; 12+ character passwords; random 256-bit session tokens; 5 failures → 15-minute lockout; labelled in UI and audit | `LocalAccountAuthService` |
| Authorization | Role checks in the filter chain; deny-by-default for unknown routes; UI visibility is not a control | `EntraSecurityConfiguration` |
| Identity | Stable key = issuer + subject; email is informational only; historical uploads are never attributed | `AuthenticatedUserRegistry`, V3/V5 |
| Service-to-service | RS256 tokens, 90 s, one scope per operation, `kid` and algorithm pinned; FastAPI holds only the public key; FastAPI bound to localhost | `InternalJwtSigner`, `ai-service/app/security.py` |
| Uploads | Extension allow-list, declared type check, PDF signature, UTF-8 validation, no binary control characters, size and count limits, SHA-256 integrity check before reprocessing, storage-key format check | `DocumentUploadValidator`, original stores |
| Abuse | Per-identity rate limits on uploads, AI calls and sign-in (429 + Retry-After) | `RateLimitFilter` |
| RAG/LLM | Passages as JSON data; instructions in documents ignored; no tools; citations validated; refusal when unsupported; injection phrases logged | `ai-service/app/rag.py` |
| Data minimisation | Prompts, answers and document text are never logged or audited | `AuditService`, controllers |
| Audit | Append-only table enforced by triggers; 401/403 with a presented token audited | V5, security handlers |
| Transport and headers | HTTPS on all hosted endpoints; TLS to Neon (`sslmode=require`); CORS allow-list; no-sniff, frame deny, CSP for API responses | Config |
| Secrets | Environment variables and Render Secret Files only; `.env*` git-ignored; gitleaks in CI | `.gitignore`, CI |
| Supply chain | Trivy dependency and container image scans in CI (report-only today) | CI |
| Database changes | Migrations never run implicitly; rehearsal on a restored backup first | `FLYWAY_ENABLED` |

## Known gaps (tracked in known-limitations.md)

- No per-document access control: every Member can retrieve every READY document. Required before real
  confidential, department-specific content.
- The cloud demo's API connects to Neon as the database owner; production should use a least-privilege role that
  cannot alter `audit_events` or its triggers.
- Rate limits and demo sessions are in memory (per instance; lost on restart).
- Vulnerability scans report but do not yet fail the build.
- The ngrok endpoint is public; it is protected by the service-token check, not by network isolation.
