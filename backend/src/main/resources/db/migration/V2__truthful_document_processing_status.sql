ALTER TABLE nexaops.documents
    ALTER COLUMN status DROP DEFAULT;

ALTER TABLE nexaops.documents
    DROP CONSTRAINT documents_status_valid;

WITH chunk_state AS (
    SELECT
        d.id,
        count(c.id) AS total_chunks,
        count(c.id) FILTER (WHERE c.embedding IS NOT NULL) AS embedded_chunks
    FROM nexaops.documents AS d
    LEFT JOIN nexaops.document_chunks AS c ON c.document_id = d.id
    GROUP BY d.id
)
UPDATE nexaops.documents AS d
SET status = CASE
        WHEN d.status = 'failed' THEN 'FAILED'
        WHEN d.status = 'ready' AND s.total_chunks > 0 AND s.embedded_chunks = s.total_chunks THEN 'READY'
        WHEN d.status IN ('ready', 'processing', 'uploaded') AND s.total_chunks > 0 THEN 'UPLOADED'
        WHEN d.status = 'uploaded' THEN 'UPLOADED'
        ELSE 'FAILED'
    END,
    status_message = CASE
        WHEN d.status = 'ready' AND s.total_chunks > 0 AND s.embedded_chunks = s.total_chunks
            THEN 'All document chunks have persisted embeddings.'
        WHEN d.status IN ('ready', 'processing', 'uploaded') AND s.total_chunks > 0
            THEN 'Embeddings are pending; processing can be retried.'
        WHEN d.status = 'uploaded'
            THEN 'Document is waiting for processing.'
        WHEN d.status = 'failed'
            THEN coalesce(d.status_message, 'Document processing failed; retry processing.')
        ELSE 'No document chunks are available; processing must be retried.'
    END,
    updated_at = now()
FROM chunk_state AS s
WHERE s.id = d.id;

ALTER TABLE nexaops.documents
    ALTER COLUMN status SET DEFAULT 'UPLOADED';

ALTER TABLE nexaops.documents
    ADD CONSTRAINT documents_status_valid
    CHECK (status IN ('UPLOADED', 'PROCESSING', 'READY', 'FAILED'));
