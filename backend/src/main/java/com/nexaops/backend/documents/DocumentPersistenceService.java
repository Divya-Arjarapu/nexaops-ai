package com.nexaops.backend.documents;

import java.sql.PreparedStatement;
import java.sql.Types;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DocumentPersistenceService {

    private static final String INSERT_CHUNK = """
            INSERT INTO nexaops.document_chunks (
                document_id, chunk_index, content, page_number, source_locator,
                source_start_offset, source_end_offset
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (document_id, chunk_index) DO NOTHING
            """;

    private final JdbcTemplate jdbcTemplate;

    public DocumentPersistenceService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public UUID createUploadedDocument(ValidatedDocument document, UUID uploadedByUserId) {
        try {
            UUID documentId = jdbcTemplate.queryForObject("""
                            INSERT INTO nexaops.documents (
                                title, original_filename, media_type, source_uri,
                                content_sha256, file_size_bytes, status, status_message, uploaded_by_user_id
                            ) VALUES (?, ?, ?, NULL, ?, ?, 'UPLOADED', 'Document accepted for processing.', ?)
                            RETURNING id
                            """,
                    UUID.class,
                    document.filename(),
                    document.filename(),
                    document.mediaType(),
                    document.sha256(),
                    (long) document.content().length,
                    uploadedByUserId
            );
            if (documentId == null) throw new IllegalStateException("PostgreSQL returned no document identifier.");
            return documentId;
        } catch (DataAccessException exception) {
            throw new DocumentUploadException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "The document could not be registered for processing.",
                    exception
            );
        }
    }

    @Transactional
    public DocumentRegistration registerUploadedDocument(ValidatedDocument document, UUID uploadedByUserId) {
        try {
            jdbcTemplate.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?, 0)) IS NULL",
                    Boolean.class, document.sha256());
            var existing = jdbcTemplate.query("""
                    SELECT d.id, d.status, d.original_storage_key,
                           count(c.id) AS chunks,
                           count(c.id) FILTER (WHERE c.embedding IS NOT NULL) AS embedded
                    FROM nexaops.documents d
                    LEFT JOIN nexaops.document_chunks c ON c.document_id = d.id
                    WHERE d.content_sha256 = ?
                    GROUP BY d.id
                    ORDER BY CASE upper(d.status) WHEN 'READY' THEN 0 WHEN 'PROCESSING' THEN 1 ELSE 2 END,
                             d.created_at DESC, d.id
                    LIMIT 1
                    """, result -> result.next() ? new DocumentRegistration(
                    result.getObject("id", UUID.class), result.getString("status"),
                    result.getString("original_storage_key"), result.getInt("chunks"),
                    result.getInt("embedded"), true) : null, document.sha256());
            if (existing != null) return existing;
            UUID id = createUploadedDocument(document, uploadedByUserId);
            return new DocumentRegistration(id, "UPLOADED", null, 0, 0, false);
        } catch (DataAccessException exception) {
            throw new DocumentUploadException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The document could not be registered for processing.", exception);
        }
    }

    @Transactional
    public void updateOriginalStorageKey(UUID documentId, String storageKey) {
        jdbcTemplate.update("UPDATE nexaops.documents SET original_storage_key = ?, updated_at = now() WHERE id = ?",
                storageKey, documentId);
    }

    public boolean hasActiveJob(UUID documentId) {
        Boolean active = jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM nexaops.document_processing_jobs
                               WHERE document_id = ? AND state IN ('QUEUED', 'PROCESSING', 'RETRY'))
                """, Boolean.class, documentId);
        return Boolean.TRUE.equals(active);
    }

    public StoredDocumentSource loadStoredSource(UUID documentId) {
        try {
            return jdbcTemplate.queryForObject("""
                    SELECT id, original_filename, media_type, content_sha256, original_storage_key
                    FROM nexaops.documents WHERE id = ?
                    """, (result, row) -> new StoredDocumentSource(
                    result.getObject("id", UUID.class), result.getString("original_filename"),
                    result.getString("media_type"), result.getString("content_sha256"),
                    result.getString("original_storage_key")), documentId);
        } catch (org.springframework.dao.EmptyResultDataAccessException exception) {
            throw new DocumentUploadException(HttpStatus.NOT_FOUND, "The requested document does not exist.");
        }
    }

    public DocumentProcessingStatusResponse processingStatus(UUID documentId) {
        try {
            return jdbcTemplate.queryForObject("""
                    SELECT d.id, d.original_filename, d.status, d.status_message, d.processing_attempts,
                           d.processing_error, count(c.id) AS chunks,
                           count(c.id) FILTER (WHERE c.embedding IS NOT NULL) AS embedded
                    FROM nexaops.documents d LEFT JOIN nexaops.document_chunks c ON c.document_id = d.id
                    WHERE d.id = ? GROUP BY d.id
                    """, (result, row) -> new DocumentProcessingStatusResponse(
                    result.getObject("id", UUID.class), result.getString("original_filename"),
                    result.getString("status"), result.getString("status_message"),
                    result.getInt("chunks"), result.getInt("embedded"),
                    result.getInt("processing_attempts"), result.getString("processing_error")), documentId);
        } catch (org.springframework.dao.EmptyResultDataAccessException exception) {
            throw new DocumentUploadException(HttpStatus.NOT_FOUND, "The requested document does not exist.");
        }
    }

    @Transactional
    public void storeChunks(UUID documentId, List<DocumentChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            throw new DocumentUploadException(HttpStatus.UNPROCESSABLE_ENTITY, "The document contains no extractable text.");
        }
        try {
            List<java.util.Map<String, Object>> existing = jdbcTemplate.queryForList("""
                    SELECT chunk_index, content FROM nexaops.document_chunks WHERE document_id = ?
                    """, documentId);
            if (existing.size() > chunks.size()) {
                throw new DocumentUploadException(HttpStatus.CONFLICT,
                        "Reprocessing produced fewer chunks than the stored document; existing chunks were preserved.");
            }
            for (java.util.Map<String, Object> row : existing) {
                int index = ((Number) row.get("chunk_index")).intValue();
                if (index >= chunks.size() || !chunks.get(index).content().equals(row.get("content"))) {
                    throw new DocumentUploadException(HttpStatus.CONFLICT,
                            "Reprocessing did not match stored chunk content; existing chunks were preserved.");
                }
            }
            jdbcTemplate.batchUpdate(INSERT_CHUNK, chunks, 100, bindChunk(documentId));
        } catch (DataAccessException exception) {
            throw new DocumentUploadException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "The extracted document chunks could not be saved.",
                    exception
            );
        }
    }

    @Transactional
    public void updateStatus(UUID documentId, DocumentProcessingStatus status, String message) {
        try {
            int updated = jdbcTemplate.update("""
                    UPDATE nexaops.documents
                    SET status = ?, status_message = ?, updated_at = now()
                    WHERE id = ?
                    """, status.name(), message, documentId);
            if (updated != 1) {
                throw new DocumentUploadException(HttpStatus.NOT_FOUND, "The requested document does not exist.");
            }
        } catch (DataAccessException exception) {
            throw new DocumentUploadException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "The document processing status could not be saved.",
                    exception
            );
        }
    }

    private org.springframework.jdbc.core.ParameterizedPreparedStatementSetter<DocumentChunk> bindChunk(UUID documentId) {
        return (PreparedStatement statement, DocumentChunk chunk) -> {
            statement.setObject(1, documentId);
            statement.setInt(2, chunk.chunkIndex());
            statement.setString(3, chunk.content());
            if (chunk.pageNumber() == null) statement.setNull(4, Types.INTEGER);
            else statement.setInt(4, chunk.pageNumber());
            statement.setString(5, chunk.sourceLocator());
            if (chunk.sourceStartOffset() == null) statement.setNull(6, Types.INTEGER);
            else statement.setInt(6, chunk.sourceStartOffset());
            if (chunk.sourceEndOffset() == null) statement.setNull(7, Types.INTEGER);
            else statement.setInt(7, chunk.sourceEndOffset());
        };
    }
}
