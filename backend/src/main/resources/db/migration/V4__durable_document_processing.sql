ALTER TABLE nexaops.documents
    ADD COLUMN original_storage_key TEXT,
    ADD COLUMN processing_attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN processing_error TEXT,
    ADD COLUMN processing_started_at TIMESTAMPTZ,
    ADD COLUMN processing_completed_at TIMESTAMPTZ,
    ADD CONSTRAINT documents_processing_attempts_nonnegative CHECK (processing_attempts >= 0);

CREATE TABLE nexaops.document_processing_jobs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id UUID NOT NULL REFERENCES nexaops.documents(id) ON DELETE CASCADE,
    state TEXT NOT NULL DEFAULT 'QUEUED',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    total_attempt_count INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    lease_until TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT document_processing_jobs_state_valid
        CHECK (state IN ('QUEUED', 'PROCESSING', 'RETRY', 'COMPLETE', 'FAILED')),
    CONSTRAINT document_processing_jobs_attempts_nonnegative CHECK (attempt_count >= 0 AND total_attempt_count >= 0),
    CONSTRAINT document_processing_jobs_document_unique UNIQUE(document_id)
);

CREATE TABLE nexaops.document_processing_attempts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id UUID NOT NULL REFERENCES nexaops.documents(id) ON DELETE CASCADE,
    attempt_number INTEGER NOT NULL,
    state TEXT NOT NULL,
    started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    error_message TEXT,
    CONSTRAINT document_processing_attempt_state_valid CHECK (state IN ('PROCESSING', 'RETRY', 'READY', 'FAILED')),
    CONSTRAINT document_processing_attempt_number_positive CHECK (attempt_number > 0),
    CONSTRAINT document_processing_attempt_unique UNIQUE(document_id, attempt_number)
);

CREATE INDEX document_processing_attempts_document_idx
    ON nexaops.document_processing_attempts(document_id, attempt_number DESC);

CREATE INDEX document_processing_jobs_ready_idx
    ON nexaops.document_processing_jobs (available_at, created_at)
    WHERE state IN ('QUEUED', 'RETRY', 'PROCESSING');

CREATE TABLE nexaops.document_storage_cleanup_jobs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    storage_key TEXT NOT NULL,
    state TEXT NOT NULL DEFAULT 'QUEUED',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    lease_until TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT document_storage_cleanup_state_valid CHECK (state IN ('QUEUED', 'PROCESSING', 'RETRY', 'COMPLETE', 'FAILED')),
    CONSTRAINT document_storage_cleanup_attempts_nonnegative CHECK (attempt_count >= 0)
);

CREATE INDEX document_storage_cleanup_ready_idx
    ON nexaops.document_storage_cleanup_jobs (available_at, created_at)
    WHERE state IN ('QUEUED', 'PROCESSING', 'RETRY');
