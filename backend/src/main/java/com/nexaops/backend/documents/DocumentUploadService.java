package com.nexaops.backend.documents;

import java.util.List;
import java.util.UUID;

import com.nexaops.backend.security.AuthenticatedUserRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentUploadService {

    private final DocumentUploadValidator validator;
    private final DocumentExtractionClient extractionClient;
    private final DocumentChunker chunker;
    private final DocumentPersistenceService persistenceService;
    private final DocumentEmbeddingService embeddingService;
    private final AuthenticatedUserRegistry userRegistry;

    public DocumentUploadService(
            DocumentUploadValidator validator,
            DocumentExtractionClient extractionClient,
            DocumentChunker chunker,
            DocumentPersistenceService persistenceService,
            DocumentEmbeddingService embeddingService,
            AuthenticatedUserRegistry userRegistry
    ) {
        this.validator = validator;
        this.extractionClient = extractionClient;
        this.chunker = chunker;
        this.persistenceService = persistenceService;
        this.embeddingService = embeddingService;
        this.userRegistry = userRegistry;
    }

    public DocumentUploadResponse upload(MultipartFile file) {
        ValidatedDocument document = validator.validate(file);
        UUID documentId = persistenceService.createUploadedDocument(document, userRegistry.currentEntraUserId());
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
