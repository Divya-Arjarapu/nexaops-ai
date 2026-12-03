-- V5: persistent audit trail, user profile fields, and database-backed original files.
-- Additive only: no existing row is modified or deleted. Historical documents keep a NULL uploader.

-- 1. Identity profile. identity_issuer + identity_subject remains the stable identity key (V3);
--    display name and email are informational and may change.
ALTER TABLE nexaops.users
    ADD COLUMN display_name TEXT,
    ADD COLUMN email TEXT,
    ADD COLUMN identity_provider TEXT NOT NULL DEFAULT 'ENTRA',
    ADD CONSTRAINT users_identity_provider_valid CHECK (identity_provider IN ('ENTRA', 'DEMO'));

-- 2. Append-only audit trail.
CREATE TABLE nexaops.audit_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    actor_user_id UUID NULL REFERENCES nexaops.users (id),
    actor_label TEXT NOT NULL,
    actor_role TEXT NOT NULL,
    action TEXT NOT NULL,
    resource_type TEXT,
    resource_id TEXT,
    outcome TEXT NOT NULL,
    request_id TEXT,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT audit_events_outcome_valid CHECK (outcome IN ('SUCCESS', 'FAILURE', 'DENIED')),
    CONSTRAINT audit_events_action_not_blank CHECK (length(btrim(action)) > 0),
    CONSTRAINT audit_events_actor_label_not_blank CHECK (length(btrim(actor_label)) > 0)
);

CREATE INDEX audit_events_occurred_at_idx ON nexaops.audit_events (occurred_at DESC);
CREATE INDEX audit_events_action_idx ON nexaops.audit_events (action, occurred_at DESC);
CREATE INDEX audit_events_actor_idx ON nexaops.audit_events (actor_user_id, occurred_at DESC);
CREATE INDEX audit_events_outcome_idx ON nexaops.audit_events (outcome, occurred_at DESC);
CREATE INDEX audit_events_request_idx ON nexaops.audit_events (request_id) WHERE request_id IS NOT NULL;

CREATE FUNCTION nexaops.audit_events_reject_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'nexaops.audit_events is append-only (% blocked)', TG_OP
        USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER audit_events_append_only_rows
    BEFORE UPDATE OR DELETE ON nexaops.audit_events
    FOR EACH ROW EXECUTE FUNCTION nexaops.audit_events_reject_change();

CREATE TRIGGER audit_events_append_only_truncate
    BEFORE TRUNCATE ON nexaops.audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION nexaops.audit_events_reject_change();

-- 3. Original files stored in Postgres for free hosts whose container disk is ephemeral.
--    Keys use the existing "<document-id>/<sha256>" format from DocumentOriginalStore.
CREATE TABLE nexaops.document_originals (
    storage_key TEXT PRIMARY KEY,
    content_type TEXT NOT NULL,
    size_bytes BIGINT NOT NULL,
    content BYTEA NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT document_originals_key_format CHECK (storage_key ~ '^[0-9a-fA-F-]{36}/[0-9a-f]{64}$'),
    CONSTRAINT document_originals_size_matches CHECK (size_bytes = octet_length(content))
);
