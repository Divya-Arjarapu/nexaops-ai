# Backup and recovery

| Asset | Backup | Restore | Tested |
| --- | --- | --- | --- |
| Local PostgreSQL (Docker) | `pg_dump -Fc` (see database-migrations.md) | `pg_restore` into a new database, compare counts and vector digest | Procedure documented; run before any live migration |
| Neon (cloud demo) | Neon keeps point-in-time history for the free plan's restore window; create a branch before risky changes | Restore a branch or point in time from the Neon console | Not yet exercised |
| Original files | Local: `./data/originals`; cloud: `nexaops.document_originals` (inside the database backup) | Restored with the database | Covered by the database restore |
| Application | Git tags/branches; Render keeps previous deploys | Render "Rollback" to a previous deploy | Not yet exercised |
| Secrets | Not backed up in git. Demo passwords and the RS256 key pair are regenerated, not restored | Regenerate keys (`scripts/generate-internal-keys.sh`), update Render Secret File and the AI service key path | Procedure documented |
| Model configuration | `OLLAMA_*` variables; models re-pulled with `ollama pull qwen3:4b nomic-embed-text` | Re-pull and restart | Procedure documented |

Rotate secrets immediately if any of these was exposed: Neon password (reset in Neon, update Render),
demo passwords (update Render), RS256 private key (regenerate both keys, update both services).
