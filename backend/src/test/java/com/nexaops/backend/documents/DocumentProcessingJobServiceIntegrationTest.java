package com.nexaops.backend.documents;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest(properties = {
        // Scratch/CI database only: migrations are applied so the test is self-contained.
        "spring.flyway.enabled=true",
        "nexaops.documents.workers.enabled=false"
})
@EnabledIfEnvironmentVariable(named = "PHASE3_SCRATCH_TEST", matches = "true")
class DocumentProcessingJobServiceIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private DocumentProcessingJobService jobs;

    @Test
    @Transactional
    void persistsAttemptsAndRecoversLeasedJobAcrossWorkerRestart() {
        UUID documentId = insertDocument("integration-recovery.txt");
        jobs.enqueue(documentId);

        ClaimedDocumentJob first = jobs.claimNext();
        assertNotNull(first);
        assertEquals(documentId, first.documentId());
        assertEquals(1, first.attemptCount());
        assertEquals("PROCESSING", status(documentId));

        jobs.failOrRetry(first, "transient failure");
        assertEquals("UPLOADED", status(documentId));
        jdbc.update("UPDATE nexaops.document_processing_jobs SET available_at = now() WHERE document_id = ?", documentId);

        ClaimedDocumentJob second = jobs.claimNext();
        assertNotNull(second);
        assertEquals(2, second.totalAttemptCount());
        jdbc.update("UPDATE nexaops.document_processing_jobs SET lease_until = now() - interval '1 second' WHERE document_id = ?", documentId);

        ClaimedDocumentJob recovered = jobs.claimNext();
        assertNotNull(recovered);
        assertEquals(documentId, recovered.documentId());
        assertEquals(3, recovered.totalAttemptCount());

        jdbc.update("UPDATE nexaops.documents SET status = 'READY' WHERE id = ?", documentId);
        jobs.complete(documentId);

        assertEquals("COMPLETE", jdbc.queryForObject(
                "SELECT state FROM nexaops.document_processing_jobs WHERE document_id = ?", String.class, documentId));
        assertEquals(3, jdbc.queryForObject(
                "SELECT count(*) FROM nexaops.document_processing_attempts WHERE document_id = ?", Integer.class, documentId));
        assertEquals("READY", jdbc.queryForObject(
                "SELECT state FROM nexaops.document_processing_attempts WHERE document_id = ? ORDER BY attempt_number DESC LIMIT 1",
                String.class, documentId));
    }

    private UUID insertDocument(String filename) {
        return jdbc.queryForObject("""
                INSERT INTO nexaops.documents(title, original_filename, media_type, content_sha256, status)
                VALUES (?, ?, 'text/plain', repeat('a', 64), 'UPLOADED') RETURNING id
                """, UUID.class, filename, filename);
    }

    private String status(UUID documentId) {
        return jdbc.queryForObject("SELECT status FROM nexaops.documents WHERE id = ?", String.class, documentId);
    }
}
