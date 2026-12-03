# Admin guide

Admins have every Member capability plus document management, processing control, the audit trail and system
diagnostics. All admin endpoints are under `/api/admin/**` and require the `ADMIN` role on the server.

## Grant access (Microsoft Entra)

1. Entra admin center → **Enterprise applications → NexaOps AI API → Users and groups → Add user/group**.
2. Pick the user or group and the role **Member** or **Admin**. Prefer groups for real teams.
3. Users without a role can sign in but receive *403 Forbidden* for every business action.

Roles are read only from the validated access token; the app never trusts roles sent by the browser.

## Manage documents (Knowledge base → Document management)

| Task | How | Notes |
| --- | --- | --- |
| Upload several files | Drag and drop up to five PDF/TXT files | Each file is validated (extension, content type, PDF signature or UTF-8, size, empty files) |
| Track processing | Watch the status and attempts columns | Uploaded → Processing → Ready, or Failed with a safe reason |
| Retry a failure | **Retry** on a Failed document | Re-queues the job from the stored original; allowed only when the original is available |
| View history | **History** | Every attempt with start/end time and error message |
| Delete | **Delete**, then confirm | Removes the document, its passages and vectors; the stored original is removed by a cleanup job; the deletion is audited |

Duplicate policy: identical content (same SHA-256) is indexed once. A re-upload of a Ready document returns the
existing document; a re-upload while processing returns the in-flight job.

## Audit & activity

Open **Audit & activity** in the sidebar.

- **Metrics**: documents by status, embedded passages, answers in the last 24 h with average and p95 latency,
  and denied requests. All figures are computed from stored data.
- **Filters**: actor (name contains), action, outcome (Success, Failure, Denied), date range. 25 events per page.
- **Request ID**: the same ID appears in the API's and the AI service's logs, so one request can be traced end to end.

| Action | Recorded when |
| --- | --- |
| `SESSION_START`, `DEMO_SIGN_IN` | A user opens the app after signing in; a demo sign-in succeeds or fails |
| `DOCUMENT_UPLOAD` | An upload is accepted, detected as a duplicate, or rejected |
| `DOCUMENT_PROCESSING_STARTED` / `_COMPLETED` / `_FAILED` | The background worker starts, finishes or fails a job |
| `DOCUMENT_RETRY`, `DOCUMENT_DELETE` | An admin retries or deletes a document |
| `RAG_QUERY`, `SEARCH_QUERY` | Someone asks a question or searches (length, timing, citation count only) |
| `AUTHORIZATION_DENIED`, `AUTHENTICATION_FAILED` | A signed-in user calls something their role does not allow; an invalid or expired token is presented |

The audit table is append-only: database triggers reject UPDATE, DELETE and TRUNCATE on it. For production, run the
application under a database role that does not own the table, so the triggers cannot be disabled by the app.

## System health

The **System health** panel (Admins only) checks the Java API, the AI service, Ollama, and that both models are
installed. Public `/api/health` reports only that the API is up.

## Demo deployment duties

- Rotate `NEXAOPS_DEMO_ADMIN_PASSWORD` if it was ever shared widely; keep it different from the Member password.
- Keep the AI machine, Ollama, `scripts/start-ai-service.sh` and ngrok running during live demos.
- Use only public or invented documents in the demo.
- Rotate the internal RS256 key pair with `scripts/generate-internal-keys.sh` in a new folder, update the Render
  Secret File and `AI_INTERNAL_JWT_KEY_ID`, then restart both services.
