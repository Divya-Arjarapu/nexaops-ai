# Free-tier cloud deployment (₹0, no card)

Status: deployment configuration ready; live verification is recorded in `docs/release-readiness.md`.
Provider limits below were checked on 3 December 2026 and change often; re-check them before relying on them.

## Architecture: hybrid cloud + presenter's Mac

```mermaid
flowchart LR
  B[Browser] -->|HTTPS| W[Render static site<br/>React SPA]
  B -->|HTTPS + Bearer token| A[Render free web service<br/>Spring Boot API]
  B -.->|OAuth2 code flow + PKCE| E[Microsoft Entra ID]
  A -->|JWKS / issuer| E
  A -->|JDBC + TLS| N[(Neon PostgreSQL<br/>+ pgvector)]
  A -->|HTTPS + RS256 service token| T[ngrok dev domain]
  T --> F[FastAPI AI service<br/>127.0.0.1:8001 on the Mac]
  F --> O[Ollama<br/>qwen3:4b + nomic-embed-text]
  F -->|vector search, TLS| N
```

The site, API and database run on free cloud tiers. The language model runs on the presenter's Mac and is
reached through an ngrok tunnel, because no free host available today runs a 4-billion-parameter model
without a paid plan or a credit card (see the comparison). AI features work only while the Mac, Ollama,
FastAPI and the tunnel are running. This is a demo topology, not a production deployment.

## Provider comparison

| Component | Choice | Free allowance (as checked) | Limits that matter | Card needed |
| --- | --- | --- | --- | --- |
| Frontend | Render static site | Static sites free; global CDN; SPA rewrites | Build minutes and bandwidth count against the workspace | No |
| Java API | Render free web service | 512 MB RAM, 0.1 CPU, 750 instance hours/month | Sleeps after 15 min without traffic; ~1 min cold start; ephemeral disk | No |
| Database | Neon Free | 1 GB storage/project, 100 CU-hours/project/month, pgvector | Scales to zero after 5 min idle (fast wake); compute suspends if the monthly CU-hours run out | No |
| AI service + models | Presenter's Mac (Ollama) via ngrok | ngrok free dev domain (static), 1 GB/month, 20k requests/month | Available only while the Mac is on | No |
| Not chosen: Hugging Face Docker Spaces | — | 2 vCPU / 16 GB CPU Basic | Docker/Gradio Spaces now require a paid plan for personal accounts | Paid plan |
| Not chosen: Oracle Cloud Always Free | — | 4 Arm OCPU / 24 GB | Requires a credit card for identity verification; Arm capacity often unavailable | Yes |
| Not chosen: Supabase Free | — | 500 MB database, 1 GB file storage | Pauses after 7 days idle | No |

Target monthly cost: **₹0**. Nothing in this setup can bill without first adding a payment method,
and no provider above was given one.

## One-time setup

### 1. Service-token keys (on the Mac, outside the repo)

```bash
scripts/generate-internal-keys.sh          # writes ~/.nexaops/keys/internal-jwt-{private,public}.pem
```

The private key goes only to Render (as a Secret File). The public key stays on the Mac for FastAPI.

### 2. Neon

1. Create project `nexaops-ai` in **AWS Asia Pacific (Singapore)**.
2. Copy the *direct* connection details (host without `-pooler`): host, database, user, password.
3. pgvector is created automatically by the Flyway `beforeMigrate` callback on first start
   (`CREATE EXTENSION IF NOT EXISTS vector`). Optionally run it yourself in the SQL editor.

### 3. Render (Blueprint)

1. Push the branch to GitHub, then in Render choose **New → Blueprint**, select the repository and the branch.
2. Render reads `render.yaml` and creates `nexaops-divya-api` (Docker, free) and `nexaops-divya-web` (static).
3. Fill every prompted value (`sync: false`). Leave URLs you do not know yet as a placeholder and update them
   after the first deploy:

| Service | Variable | Value |
| --- | --- | --- |
| api | `POSTGRES_HOST`, `POSTGRES_PASSWORD` | Neon direct connection host (no `-pooler`) and password |
| api | `AI_SERVICE_BASE_URL` | `https://<your-dev-domain>` (shown by ngrok, e.g. `*.ngrok-free.dev`) |
| api | `NEXAOPS_DEMO_MEMBER_PASSWORD`, `NEXAOPS_DEMO_ADMIN_PASSWORD` | Two different passwords, 12+ characters |

The service URLs (`https://nexaops-divya-api.onrender.com`, `https://nexaops-divya-web.onrender.com`) are set as fixed
values; if Render appends a suffix because a name is taken, update `NEXAOPS_CORS_ALLOWED_ORIGINS` and
`VITE_API_BASE_URL` to the real URLs. Microsoft Entra is optional and not configured in the demo deployment; add the
`ENTRA_*` and `VITE_ENTRA_*` variables later to enable it.

4. Backend → **Environment → Secret Files** → add `internal-jwt-private.pem` with the private key's content.
5. If a URL differs, correct it and redeploy the static site (Vite bakes `VITE_*` at build time).

`FLYWAY_ENABLED=true` is set only for this fresh cloud database. It applies V1–V5 on first start.

### 4. Microsoft Entra (optional, not used in the demo deployment)

Only when a tenant is available: in the **web (SPA)** app registration → Authentication → Single-page application, add the static site URL
(for example `https://nexaops-divya-web.onrender.com`) as a redirect URI next to `http://localhost:5173`.
See `docs/entra-authentication.md` for the full registration.

### 5. AI service on the Mac (each demo session)

Once: copy `ai-service/cloud.env.example` to `ai-service/.env.cloud` and fill in the Neon host, the Neon password and
the public key path. Then check that this Mac can reach Neon with those settings (it prints the outcome, never the
password):

```bash
bash scripts/check-ai-db.sh
```

Every demo session, double-click **Start NexaOps AI** in the project folder in Finder. It opens Ollama if needed,
starts the ngrok tunnel if it is not already running, and starts a fresh AI service in its window. Keep that window
open; to stop, close it or double-click **Stop NexaOps AI**. If macOS says it cannot verify the file, right-click it
and choose Open once. Then open System health in the app and click Refresh: every row should say Available.

The same steps by hand, if you prefer Terminal: open the Ollama app, then use two windows and leave both running.

Window 1, the AI service (FastAPI on 127.0.0.1:8001):

```bash
cd ~/Documents/nexaops-ai && scripts/start-ai-service.sh
```

Window 2, the tunnel (the free plan uses your fixed dev domain automatically):

```bash
ngrok http 8001
```

The commands above contain no `#` comments on purpose: zsh on macOS treats `#` as text by default, so a pasted
comment breaks the command.

FastAPI listens on localhost only. The tunnel is the single public entry point, and every business endpoint
rejects requests without a valid, unexpired RS256 token signed by the backend for that exact operation.

## Verify

| Check | Command or action | Expected |
| --- | --- | --- |
| API health | `curl https://nexaops-divya-api.onrender.com/api/health` | `{"status":"UP",...}` (first call may take ~1 min) |
| Sign-in options | `curl https://nexaops-divya-api.onrender.com/api/auth/options` | `demoEnabled: true` (`entraConfigured: false` without Entra) |
| AI tunnel rejects anonymous calls | `curl -X POST https://<dev-domain>/rag/answer` | `401` |
| Admin AI health | Sign in as Admin → System health | All rows UP while the Mac is running |
| End to end | Upload a document, wait for Ready, ask a question | Answer with citations; events in Audit & activity |

## Operating notes

- **Cold starts:** the first request after 15 idle minutes wakes the API (~1 minute). The sign-in page says so.
- **Neon compute budget:** the worker polls every 5 s while the API is awake; the API sleeps when idle, which
  lets Neon scale to zero. Watch CU-hours in the Neon dashboard.
- **Demo data:** documents uploaded to the cloud demo are stored in Neon (originals in `document_originals`).
  Use public or invented documents only.
- **Rollback:** Render keeps previous deploys; use *Rollback* on the service. Database rollback uses a Neon
  branch or restore point (see `docs/backup-and-recovery.md`).
- **What a push redeploys:** each service has a root directory and a build filter, so a push redeploys the API
  only when `backend/` changes and the website only when `frontend/` changes. Docs, samples and scripts never
  trigger a deploy. An API redeploy restarts the server, which ends demo sessions (sign in again).
- **What stays online:** the website never sleeps; the API sleeps after 15 idle minutes; Neon pauses after 5 idle
  minutes and wakes on the next query. AI features (upload processing, search, answers) work only while the Mac is
  awake with Ollama, the AI service and ngrok running.

## Troubleshooting

| Symptom | Cause | Fix |
| --- | --- | --- |
| `address already in use` on port 8001 when starting the AI service | An older copy of the AI service is still running, possibly with other settings | `pkill -f "uvicorn app.main:app"`, then start it again |
| Browser shows `ERR_NGROK_3200 ... is offline` | ngrok is not running | Start `ngrok http 8001` in its own window |
| Browser shows an ngrok "You are about to visit" page (`ERR_NGROK_6024`) | Free-plan warning page, shown to browsers only | Expected. The backend's API calls are not affected |
| System health shows the AI service or Ollama as unavailable | The Mac is asleep, or Ollama, the AI service or ngrok is not running | Start all three, then click Refresh in System health |
| Uploads work and System health is all Available, but questions return "Answer generation is unavailable" and passage search returns "Semantic retrieval is unavailable" | The AI service on the Mac cannot connect to Neon itself (search runs there). System health does not test this connection | Open `data/logs/ai-service.log` and look for `PostgreSQL retrieval failed`: the line gives the database's own reason. Failed connections are retried twice before giving up. Run `bash scripts/check-ai-db.sh`, fix `ai-service/.env.cloud` if needed, then double-click **Start NexaOps AI** again |
| The log line says `failed to resolve host '...neon.tech': nodename nor servname provided, or not known` | This Mac's DNS cannot find the Neon host. Some home networks answer the first lookup and then report "not known" for minutes | Nothing to do: the AI service then reuses the address that just worked, or asks Google or Cloudflare public DNS (`RETRIEVAL_DB_PUBLIC_DNS_FALLBACK=true`, the default). If those are blocked too, set the Mac's DNS to `1.1.1.1` in System Settings → Wi-Fi → Details → DNS |
| "Your demo session ended" | The API slept or was redeployed; demo sessions live in its memory | Sign in again |
