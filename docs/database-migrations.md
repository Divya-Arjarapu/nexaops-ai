# Database migrations

Schema `nexaops`, managed by Flyway (`backend/src/main/resources/db/migration`).

| Version | Purpose | Data impact |
| --- | --- | --- |
| V1 | Documents, chunks with `vector(768)`, HNSW cosine index, constraints | New schema |
| V2 | Truthful processing statuses (`UPLOADED`, `PROCESSING`, `READY`, `FAILED`) derived from real chunk/vector counts | Rewrites status values only |
| V3 | Users keyed by issuer + subject; nullable `documents.uploaded_by_user_id` | Historical documents keep NULL uploader |
| V4 | Durable processing: jobs with leases, attempt history, storage keys, cleanup jobs | Additive |
| V5 | Append-only `audit_events` (triggers), user display name/email/provider, `document_originals` | Additive |

`beforeMigrate.sql` creates the pgvector extension if missing.

## Safety rule: no implicit migrations

`FLYWAY_ENABLED` defaults to `false`. Starting the backend never changes an existing database. Enable it only for:

- a fresh database (CI, a scratch database, the new Neon demo database), or
- an approved live migration after the rehearsal below.

## Live migration rehearsal (required before migrating the local live database)

The local live database was reported at V1 with 10 documents, 12 chunks and 1 embedded chunk. Do not migrate it
until each step passes and the owner approves.

```bash
# 1. Back up (custom format) and record row counts and a vector digest
pg_dump -Fc -d nexaops -f nexaops-$(date +%F).dump
psql -d nexaops -c "SELECT (SELECT count(*) FROM nexaops.documents) AS documents,
  (SELECT count(*) FROM nexaops.document_chunks) AS chunks,
  (SELECT count(*) FROM nexaops.document_chunks WHERE embedding IS NOT NULL) AS embedded,
  md5(string_agg(id::text || ':' || coalesce(embedding::text, 'null'), ',' ORDER BY id)) AS vector_digest
  FROM nexaops.document_chunks;"

# 2. Restore into a scratch database and migrate it
createdb nexaops_rehearsal && pg_restore -d nexaops_rehearsal nexaops-$(date +%F).dump
FLYWAY_ENABLED=true POSTGRES_DB=nexaops_rehearsal mvn -q spring-boot:run   # stop after "Started"

# 3. Compare: same documents/chunks/embedded counts and vector_digest; uploaders NULL; history shows V2..V5 success
```

Only then run step 2 against the live database name, with `FLYWAY_ENABLED=true`, once.

## Historical embedding recovery (pending approval)

Nine historical documents have chunks but no embeddings. Recovery uses the existing idempotent path:
`POST /api/documents/{id}/embeddings` (ADMIN) embeds only chunks whose embedding is NULL, verifies the model and the
768 dimensions, persists in a transaction, and marks the document READY only when every chunk has a vector. Run it per
document after the migration, record the before/after counts, and keep the backup until verified.
