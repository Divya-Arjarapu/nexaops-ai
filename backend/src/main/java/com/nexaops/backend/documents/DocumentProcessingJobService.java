package com.nexaops.backend.documents;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DocumentProcessingJobService {
    private static final int MAX_ATTEMPTS = 3;
    private final JdbcTemplate jdbc;

    public DocumentProcessingJobService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void enqueue(UUID documentId) {
        jdbc.update("""
                INSERT INTO nexaops.document_processing_jobs(document_id, state, attempt_count, available_at)
                VALUES (?, 'QUEUED', 0, now())
                ON CONFLICT (document_id) DO UPDATE SET
                    state = CASE WHEN document_processing_jobs.state IN ('FAILED', 'COMPLETE')
                                 THEN 'QUEUED' ELSE document_processing_jobs.state END,
                    attempt_count = CASE WHEN document_processing_jobs.state IN ('FAILED', 'COMPLETE')
                                         THEN 0 ELSE document_processing_jobs.attempt_count END,
                    available_at = CASE WHEN document_processing_jobs.state IN ('FAILED', 'COMPLETE')
                                        THEN now() ELSE document_processing_jobs.available_at END,
                    lease_until = CASE WHEN document_processing_jobs.state IN ('FAILED', 'COMPLETE')
                                       THEN NULL ELSE document_processing_jobs.lease_until END,
                    last_error = CASE WHEN document_processing_jobs.state IN ('FAILED', 'COMPLETE')
                                      THEN NULL ELSE document_processing_jobs.last_error END,
                    updated_at = now()
                """, documentId);
    }

    @Transactional
    public ClaimedDocumentJob claimNext() {
        return jdbc.query("""
                WITH candidate AS (
                    SELECT id
                    FROM nexaops.document_processing_jobs
                    WHERE (
                        state IN ('QUEUED', 'RETRY') AND available_at <= now()
                        OR state = 'PROCESSING' AND lease_until <= now()
                    ) AND attempt_count < ?
                    ORDER BY available_at, created_at
                    FOR UPDATE SKIP LOCKED
                    LIMIT 1
                ), claimed AS (
                    UPDATE nexaops.document_processing_jobs job
                    SET state = 'PROCESSING', attempt_count = job.attempt_count + 1,
                        total_attempt_count = job.total_attempt_count + 1,
                        lease_until = now() + interval '5 minutes', updated_at = now()
                    FROM candidate
                    WHERE job.id = candidate.id
                    RETURNING job.document_id, job.attempt_count, job.total_attempt_count
                ), attempt AS (
                    INSERT INTO nexaops.document_processing_attempts(document_id, attempt_number, state)
                    SELECT document_id, total_attempt_count, 'PROCESSING' FROM claimed
                    RETURNING document_id
                )
                UPDATE nexaops.documents doc
                SET status = 'PROCESSING', processing_attempts = claimed.total_attempt_count,
                    processing_started_at = now(), processing_error = NULL,
                    status_message = 'Document processing is in progress.', updated_at = now()
                FROM claimed JOIN attempt ON attempt.document_id = claimed.document_id
                WHERE doc.id = claimed.document_id
                RETURNING doc.id, claimed.attempt_count, claimed.total_attempt_count
                """, result -> result.next() ? new ClaimedDocumentJob(
                result.getObject("id", UUID.class), result.getInt("attempt_count"),
                result.getInt("total_attempt_count")) : null, MAX_ATTEMPTS);
    }

    @Transactional
    public void failExpiredExhaustedLeases() {
        jdbc.update("""
                WITH exhausted AS (
                    UPDATE nexaops.document_processing_jobs
                    SET state = 'FAILED', lease_until = NULL,
                        last_error = 'Worker lease expired after the retry limit.', updated_at = now()
                    WHERE state = 'PROCESSING' AND lease_until <= now() AND attempt_count >= ?
                    RETURNING document_id
                )
                UPDATE nexaops.documents doc
                SET status = 'FAILED', processing_error = 'Processing stopped after the retry limit.',
                    status_message = 'Processing stopped after the retry limit.', updated_at = now()
                FROM exhausted WHERE doc.id = exhausted.document_id
                """, MAX_ATTEMPTS);
        jdbc.update("""
                UPDATE nexaops.document_processing_attempts attempt
                SET state = 'FAILED', completed_at = now(),
                    error_message = 'Processing stopped after the retry limit.'
                FROM nexaops.document_processing_jobs job
                WHERE job.document_id = attempt.document_id AND job.state = 'FAILED'
                    AND attempt.state = 'PROCESSING'
                """);
    }

    @Transactional
    public void complete(UUID documentId) {
        jdbc.update("""
                UPDATE nexaops.document_processing_jobs
                SET state = 'COMPLETE', lease_until = NULL, last_error = NULL, updated_at = now()
                WHERE document_id = ?
                """, documentId);
        jdbc.update("""
                UPDATE nexaops.document_processing_attempts attempt
                SET state = 'READY', completed_at = now(), error_message = NULL
                FROM nexaops.document_processing_jobs job
                WHERE job.document_id = attempt.document_id AND job.document_id = ?
                    AND attempt.attempt_number = job.total_attempt_count AND attempt.state = 'PROCESSING'
                """, documentId);
    }

    @Transactional
    public void failOrRetry(ClaimedDocumentJob job, String safeError) {
        if (job.attemptCount() >= MAX_ATTEMPTS) {
            jdbc.update("""
                    UPDATE nexaops.document_processing_jobs
                    SET state = 'FAILED', lease_until = NULL, last_error = ?, updated_at = now()
                    WHERE document_id = ?
                    """, safeError, job.documentId());
            jdbc.update("""
                    UPDATE nexaops.documents SET status = 'FAILED', processing_error = ?,
                        status_message = ?, updated_at = now()
                    WHERE id = ?
                    """, safeError, safeError, job.documentId());
            updateAttempt(job, "FAILED", safeError);
            return;
        }

        jdbc.update("""
                UPDATE nexaops.document_processing_jobs
                SET state = 'RETRY', lease_until = NULL, last_error = ?,
                    available_at = now() + make_interval(secs => LEAST(300, 5 * power(2, ? - 1)::int)),
                    updated_at = now()
                WHERE document_id = ?
                """, safeError, job.attemptCount(), job.documentId());
        jdbc.update("""
                UPDATE nexaops.documents SET status = 'UPLOADED', processing_error = ?,
                    status_message = ?, updated_at = now()
                WHERE id = ?
                """, safeError, "Processing failed temporarily; an automatic retry is scheduled.", job.documentId());
        updateAttempt(job, "RETRY", safeError);
    }

    private void updateAttempt(ClaimedDocumentJob job, String state, String safeError) {
        jdbc.update("""
                UPDATE nexaops.document_processing_attempts
                SET state = ?, completed_at = now(), error_message = ?
                WHERE document_id = ? AND attempt_number = ? AND state = 'PROCESSING'
                """, state, safeError, job.documentId(), job.totalAttemptCount());
    }

    @Transactional
    public void retry(UUID documentId) {
        int changed = jdbc.update("""
                UPDATE nexaops.document_processing_jobs job
                SET state = 'QUEUED', attempt_count = 0, available_at = now(), lease_until = NULL,
                    last_error = NULL, updated_at = now()
                FROM nexaops.documents doc
                WHERE job.document_id = doc.id AND doc.id = ? AND doc.status = 'FAILED'
                    AND doc.original_storage_key IS NOT NULL
                """, documentId);
        if (changed != 1) throw new DocumentUploadException(
                org.springframework.http.HttpStatus.CONFLICT,
                "This document cannot be retried because it is not failed or its original file is unavailable."
        );
        jdbc.update("""
                UPDATE nexaops.documents SET status = 'UPLOADED',
                    processing_error = NULL, status_message = 'Document retry queued.', updated_at = now()
                WHERE id = ?
                """, documentId);
    }
}
