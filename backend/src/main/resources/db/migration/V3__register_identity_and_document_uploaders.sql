CREATE TABLE nexaops.users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    identity_issuer TEXT NOT NULL,
    identity_subject TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT users_identity_issuer_not_blank CHECK (length(btrim(identity_issuer)) > 0),
    CONSTRAINT users_identity_subject_not_blank CHECK (length(btrim(identity_subject)) > 0),
    CONSTRAINT users_identity_pair_unique UNIQUE (identity_issuer, identity_subject)
);

ALTER TABLE nexaops.documents
    ADD COLUMN uploaded_by_user_id UUID NULL
    REFERENCES nexaops.users (id) ON DELETE SET NULL;

CREATE INDEX documents_uploaded_by_user_id_idx
    ON nexaops.documents (uploaded_by_user_id)
    WHERE uploaded_by_user_id IS NOT NULL;
