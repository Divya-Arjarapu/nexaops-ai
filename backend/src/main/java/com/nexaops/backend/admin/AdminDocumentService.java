package com.nexaops.backend.admin;

import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import com.nexaops.backend.documents.DocumentProcessingJobService;
import com.nexaops.backend.documents.DocumentProcessingAttemptResponse;

@Service
public class AdminDocumentService {

    private final JdbcTemplate jdbcTemplate;
    private final DocumentProcessingJobService processingJobs;
    private final DocumentStorageCleanupJobService cleanupJobs;

    @Autowired
    public AdminDocumentService(JdbcTemplate jdbcTemplate, DocumentProcessingJobService processingJobs,
                                DocumentStorageCleanupJobService cleanupJobs) {
        this.jdbcTemplate = jdbcTemplate;
        this.processingJobs = processingJobs;
        this.cleanupJobs = cleanupJobs;
    }

    public AdminDocumentService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.processingJobs = null;
        this.cleanupJobs = null;
    }

    public AdminDocumentService(JdbcTemplate jdbcTemplate, DocumentProcessingJobService processingJobs) {
        this.jdbcTemplate = jdbcTemplate;
        this.processingJobs = processingJobs;
        this.cleanupJobs = null;
    }

    public List<ManagedDocument> list() {
        try {
            return jdbcTemplate.query("""
                    SELECT d.id, d.original_filename, d.created_at, d.status, d.status_message, d.processing_attempts,
                           u.display_name AS uploaded_by,
                           count(c.id) AS chunk_count,
                           count(c.id) FILTER (WHERE c.embedding IS NOT NULL) AS embedded_chunk_count
                    FROM nexaops.documents d
                    LEFT JOIN nexaops.users u ON u.id = d.uploaded_by_user_id
                    LEFT JOIN nexaops.document_chunks c ON c.document_id = d.id
                    GROUP BY d.id, d.original_filename, d.created_at, d.status, u.display_name
                    ORDER BY d.created_at DESC, d.id
                    """, (result, row) -> new ManagedDocument(
                    result.getObject("id", UUID.class),
                    result.getString("original_filename"),
                    result.getObject("created_at", java.time.OffsetDateTime.class),
                    result.getString("status"),
                    result.getInt("chunk_count"),
                    result.getInt("embedded_chunk_count"),
                    result.getString("status_message"),
                    result.getInt("processing_attempts"),
                    result.getString("uploaded_by")
            ));
        } catch (DataAccessException exception) {
            throw new AdminDocumentException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The document list could not be loaded. Please try again.");
        }
    }

    @Transactional
    public void delete(UUID documentId) {
        try {
            List<String> keys = jdbcTemplate.query("SELECT original_storage_key FROM nexaops.documents WHERE id = ?",
                    (result, row) -> result.getString("original_storage_key"), documentId);
            if (keys.isEmpty()) {
                throw new AdminDocumentException(HttpStatus.NOT_FOUND, "The requested document was not found.");
            }
            String key = keys.getFirst();
            if (key != null && !key.isBlank()) cleanupJobs.enqueue(key);
            int deleted = jdbcTemplate.update("DELETE FROM nexaops.documents WHERE id = ?", documentId);
            if (deleted == 0) {
                throw new AdminDocumentException(HttpStatus.NOT_FOUND, "The requested document was not found.");
            }
        } catch (AdminDocumentException exception) {
            throw exception;
        } catch (DataAccessException exception) {
            throw new AdminDocumentException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The document could not be removed. No success was reported; please try again.");
        }
    }

    public void retry(UUID documentId) {
        try {
            processingJobs.retry(documentId);
        } catch (org.springframework.dao.DataAccessException exception) {
            throw new AdminDocumentException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The document could not be queued for retry.");
        }
    }

    public List<DocumentProcessingAttemptResponse> history(UUID documentId) {
        try {
            return jdbcTemplate.query("""
                    SELECT attempt_number, state, started_at, completed_at, error_message
                    FROM nexaops.document_processing_attempts
                    WHERE document_id = ? ORDER BY attempt_number DESC
                    """, (result, row) -> new DocumentProcessingAttemptResponse(
                    result.getInt("attempt_number"), result.getString("state"),
                    result.getObject("started_at", java.time.OffsetDateTime.class),
                    result.getObject("completed_at", java.time.OffsetDateTime.class),
                    result.getString("error_message")), documentId);
        } catch (DataAccessException exception) {
            throw new AdminDocumentException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The document processing history could not be loaded.");
        }
    }
}
