package com.nexaops.backend.documents;

import java.util.List;
import java.util.UUID;

import com.nexaops.backend.security.AuthenticatedUserRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentUploadService {

    private final DocumentUploadValidator validator;
    private final DocumentExtractionClient extractionClient;
    private final DocumentChunker chunker;
    private final DocumentPersistenceService persistenceService;
    private final DocumentEmbeddingService embeddingService;
    private final AuthenticatedUserRegistry userRegistry;
    private final DocumentOriginalStore originalStore;
    private final DocumentProcessingJobService jobService;

    @Autowired
    public DocumentUploadService(
            DocumentUploadValidator validator,
            DocumentExtractionClient extractionClient,
            DocumentChunker chunker,
            DocumentPersistenceService persistenceService,
            DocumentEmbeddingService embeddingService,
            AuthenticatedUserRegistry userRegistry,
            DocumentOriginalStore originalStore,
            DocumentProcessingJobService jobService
    ) {
        this.validator = validator;
        this.extractionClient = extractionClient;
        this.chunker = chunker;
        this.persistenceService = persistenceService;
        this.embeddingService = embeddingService;
        this.userRegistry = userRegistry;
        this.originalStore = originalStore;
        this.jobService = jobService;
    }

    public DocumentUploadService(
            DocumentUploadValidator validator,
            DocumentExtractionClient extractionClient,
            DocumentChunker chunker,
            DocumentPersistenceService persistenceService,
            DocumentEmbeddingService embeddingService,
            AuthenticatedUserRegistry userRegistry
    ) {
        this(validator, extractionClient, chunker, persistenceService, embeddingService, userRegistry, null, null);
    }

    public DocumentUploadResponse upload(MultipartFile file) {
        ValidatedDocument document = validator.validate(file);
        UUID documentId = persistenceService.createUploadedDocument(document, userRegistry.currentEntraUserId());
        return processDocument(document, documentId);
    }

    @Transactional
    public DocumentUploadResponse enqueue(MultipartFile file) {
        if (originalStore == null || jobService == null) {
            throw new IllegalStateException("Durable document processing is not configured.");
        }
        ValidatedDocument document = validator.validate(file);
        DocumentRegistration registration = persistenceService.registerUploadedDocument(
                document, userRegistry.currentEntraUserId());
        if ("READY".equalsIgnoreCase(registration.status())) {
            return new DocumentUploadResponse(registration.documentId(), document.filename(), "READY", 0, null,
                    registration.chunkCount(), registration.embeddedChunkCount(),
                    "An identical document is already indexed; no duplicate chunks or embeddings were created.");
        }
        if (persistenceService.hasActiveJob(registration.documentId())) {
            return new DocumentUploadResponse(registration.documentId(), document.filename(),
                    registration.status().toUpperCase(java.util.Locale.ROOT), 0, null,
                    registration.chunkCount(), registration.embeddedChunkCount(),
                    "An identical document is already queued or processing.");
        }

        String storageKey = registration.documentId() + "/" + document.sha256();
        try {
            originalStore.put(storageKey, document.mediaType(), document.content());
        } catch (RuntimeException storageFailure) {
            String message = "The original file could not be stored; upload it again after storage is available.";
            persistenceService.updateStatus(registration.documentId(), DocumentProcessingStatus.FAILED, message);
            return new DocumentUploadResponse(registration.documentId(), document.filename(),
                    DocumentProcessingStatus.FAILED.name(), 0, null, registration.chunkCount(),
                    registration.embeddedChunkCount(), message);
        }
        try {
            persistenceService.updateOriginalStorageKey(registration.documentId(), storageKey);
            persistenceService.updateStatus(
                    registration.documentId(), DocumentProcessingStatus.UPLOADED,
                    "Original document stored; processing is queued."
            );
            jobService.enqueue(registration.documentId());
        } catch (RuntimeException failure) {
            if (!registration.duplicate()) {
                try {
                    originalStore.delete(storageKey);
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }
        return new DocumentUploadResponse(registration.documentId(), document.filename(),
                DocumentProcessingStatus.UPLOADED.name(), 0, null, 0, 0,
                "Document accepted and queued for processing.");
    }

    public DocumentUploadResponse processQueued(UUID documentId) {
        if (originalStore == null || jobService == null) {
            throw new IllegalStateException("Durable document processing is not configured.");
        }
        StoredDocumentSource source = persistenceService.loadStoredSource(documentId);
        if (source.storageKey() == null || source.storageKey().isBlank()) {
            throw new DocumentUploadException(HttpStatus.CONFLICT, "The original document is not available for processing.");
        }
        ValidatedDocument document = validator.validateStored(
                source.filename(), source.mediaType(), originalStore.read(source.storageKey()));
        if (!document.sha256().equals(source.sha256())) {
            throw new DocumentStorageException("The stored original document failed its integrity check.");
        }
        return processDocument(document, documentId);
    }

    public DocumentProcessingStatusResponse processingStatus(UUID documentId) {
        return persistenceService.processingStatus(documentId);
    }

    private DocumentUploadResponse processDocument(ValidatedDocument document, UUID documentId) {
        try {
            persistenceService.updateStatus(
                    documentId, DocumentProcessingStatus.PROCESSING, "Extracting and embedding document text."
            );
            DocumentExtractionResponse extraction = extractionClient.extract(document);
            List<DocumentChunk> chunks = chunker.chunk(extraction.pages());
            if (chunks.isEmpty()) {
                throw new DocumentUploadException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "The document contains no extractable text."
                );
            }

            persistenceService.storeChunks(documentId, chunks);
            DocumentEmbeddingResponse embedded = embeddingService.generate(documentId);
            if (!DocumentProcessingStatus.READY.name().equals(embedded.status())
                    || embedded.totalChunkCount() != chunks.size()
                    || embedded.newlyEmbeddedChunkCount() + embedded.alreadyEmbeddedChunkCount() != chunks.size()) {
                throw new DocumentUploadException(
                        HttpStatus.BAD_GATEWAY, "The embedding service did not complete every document chunk."
                );
            }

            int characterCount = extraction.pages().stream()
                    .map(ExtractedPage::text)
                    .filter(text -> text != null)
                    .mapToInt(String::length)
                    .sum();
            persistenceService.updateStatus(documentId, DocumentProcessingStatus.READY,
                    "All document chunks have persisted embeddings.");
            return new DocumentUploadResponse(
                    documentId,
                    document.filename(),
                    DocumentProcessingStatus.READY.name(),
                    characterCount,
                    extraction.pageCount(),
                    chunks.size(),
                    embedded.newlyEmbeddedChunkCount() + embedded.alreadyEmbeddedChunkCount(),
                    "Document extracted, chunked, and embedded successfully."
            );
        } catch (RuntimeException exception) {
            try {
                persistenceService.updateStatus(
                        documentId, DocumentProcessingStatus.FAILED, "Document processing failed; retry processing."
                );
            } catch (RuntimeException statusFailure) {
                exception.addSuppressed(statusFailure);
            }
            throw exception;
        }
    }
}
