-- Flyway callback: runs before migrations. pgvector must exist before V1 creates vector(768) columns.
-- Idempotent: a no-op when the extension is already installed (for example by infra/postgres/001-enable-vector.sql).
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;
