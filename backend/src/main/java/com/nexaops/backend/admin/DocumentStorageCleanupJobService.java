package com.nexaops.backend.admin;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DocumentStorageCleanupJobService {
    private final JdbcTemplate jdbc;

    public DocumentStorageCleanupJobService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public void enqueue(String storageKey) {
        jdbc.update("INSERT INTO nexaops.document_storage_cleanup_jobs(storage_key) VALUES (?)", storageKey);
    }

    @Transactional
    public String claimNext() {
        jdbc.update("""
                UPDATE nexaops.document_storage_cleanup_jobs
                SET state = 'FAILED', lease_until = NULL,
                    last_error = 'Cleanup worker lease expired after the retry limit.', updated_at = now()
                WHERE state = 'PROCESSING' AND lease_until <= now() AND attempt_count >= 3
                """);
        return jdbc.query("""
                WITH candidate AS (
                    SELECT id FROM nexaops.document_storage_cleanup_jobs
                    WHERE (state IN ('QUEUED', 'RETRY') AND available_at <= now()
                           OR state = 'PROCESSING' AND lease_until <= now()) AND attempt_count < 3
                    ORDER BY available_at, created_at FOR UPDATE SKIP LOCKED LIMIT 1
                )
                UPDATE nexaops.document_storage_cleanup_jobs job
                SET state = 'PROCESSING', attempt_count = job.attempt_count + 1,
                    lease_until = now() + interval '5 minutes', updated_at = now()
                FROM candidate WHERE job.id = candidate.id
                RETURNING job.id, job.storage_key
                """, rows -> rows.next() ? rows.getObject("id", UUID.class) + ":" + rows.getString("storage_key") : null);
    }

    @Transactional
    public void complete(UUID id) {
        jdbc.update("UPDATE nexaops.document_storage_cleanup_jobs SET state = 'COMPLETE', lease_until = NULL, updated_at = now() WHERE id = ?", id);
    }

    @Transactional
    public void retryOrFail(UUID id, String safeMessage) {
        jdbc.update("""
                UPDATE nexaops.document_storage_cleanup_jobs
                SET state = CASE WHEN attempt_count >= 3 THEN 'FAILED' ELSE 'RETRY' END,
                    lease_until = NULL, last_error = ?,
                    available_at = now() + interval '30 seconds', updated_at = now()
                WHERE id = ?
                """, safeMessage, id);
    }
}
