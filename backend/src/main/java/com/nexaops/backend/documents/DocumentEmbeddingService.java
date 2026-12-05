package com.nexaops.backend.documents;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class DocumentEmbeddingService {

    public static final int VECTOR_DIMENSIONS = 768;

    private final DocumentEmbeddingPersistenceService persistenceService;
    private final DocumentPersistenceService documentPersistenceService;
    private final DocumentEmbeddingClient embeddingClient;
    private final String embeddingModel;
    private final int batchSize;

    public DocumentEmbeddingService(
            DocumentEmbeddingPersistenceService persistenceService,
            DocumentPersistenceService documentPersistenceService,
            DocumentEmbeddingClient embeddingClient,
            @Value("${nexaops.ai-service.embedding-model}") String embeddingModel,
            @Value("${nexaops.ai-service.embedding-batch-size}") int batchSize
    ) {
        if (batchSize < 1) throw new IllegalArgumentException("Embedding batch size must be positive.");
        this.persistenceService = persistenceService;
        this.documentPersistenceService = documentPersistenceService;
        this.embeddingClient = embeddingClient;
        this.embeddingModel = embeddingModel;
        this.batchSize = batchSize;
    }

    public DocumentEmbeddingResponse generate(UUID documentId) {
        DocumentEmbeddingWork work = persistenceService.loadWork(documentId);
        if (!work.documentExists()) {
            throw new DocumentUploadException(HttpStatus.NOT_FOUND, "The requested document does not exist.");
        }

        List<PendingDocumentChunk> pending = work.pendingChunks();
        try {
            if (work.totalChunkCount() < 1
                    || work.alreadyEmbeddedChunkCount() + pending.size() != work.totalChunkCount()) {
                throw new DocumentUploadException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "The document has no complete set of chunks to embed."
                );
            }

            if (pending.isEmpty()) {
                persistenceService.markReadyIfFullyEmbedded(documentId, work.totalChunkCount());
                return response(documentId, work.totalChunkCount(), 0, work.totalChunkCount());
            }

            documentPersistenceService.updateStatus(
                    documentId, DocumentProcessingStatus.PROCESSING, "Generating document embeddings."
            );
            List<List<Double>> embeddings = new ArrayList<>(pending.size());
            for (int start = 0; start < pending.size(); start += batchSize) {
                int end = Math.min(start + batchSize, pending.size());
                List<PendingDocumentChunk> batch = pending.subList(start, end);
                EmbeddingGenerationResponse result = embeddingClient.generate(
                        embeddingModel,
                        batch.stream().map(PendingDocumentChunk::content).toList()
                );
                embeddings.addAll(validateResponse(result, batch.size()));
            }

            // Persist only after every batch has succeeded; storeEmbeddings is transactional.
            int newlyEmbedded = persistenceService.storeEmbeddings(documentId, embeddingModel, pending, embeddings);
            persistenceService.markReadyIfFullyEmbedded(documentId, work.totalChunkCount());
            return response(
                    documentId,
                    work.totalChunkCount(),
                    newlyEmbedded,
                    work.totalChunkCount() - newlyEmbedded
            );
        } catch (RuntimeException exception) {
            try {
                documentPersistenceService.updateStatus(
                        documentId, DocumentProcessingStatus.FAILED, "Document processing failed; retry processing."
                );
            } catch (RuntimeException statusFailure) {
                exception.addSuppressed(statusFailure);
            }
            throw exception;
        }
    }

    private DocumentEmbeddingResponse response(UUID documentId, int total, int newlyEmbedded, int alreadyEmbedded) {
        return new DocumentEmbeddingResponse(
                documentId, embeddingModel, total, newlyEmbedded, alreadyEmbedded, 0,
                DocumentProcessingStatus.READY.name(), "All document chunks have persisted embeddings."
        );
    }

    private List<List<Double>> validateResponse(EmbeddingGenerationResponse response, int expectedCount) {
        if (!embeddingModel.equals(response.model())) {
            throw invalidResponse("The embedding service returned a different model.");
        }
        if (response.embeddings().size() != expectedCount) {
            throw invalidResponse("The embedding service returned an unexpected number of vectors.");
        }
        List<List<Double>> checked = new ArrayList<>(expectedCount);
        for (List<Double> vector : response.embeddings()) {
            if (vector == null || vector.size() != VECTOR_DIMENSIONS) {
                throw invalidResponse("The embedding service returned a vector with an invalid dimension.");
            }
            if (vector.stream().anyMatch(value -> value == null || !Double.isFinite(value))) {
                throw invalidResponse("The embedding service returned non-finite vector values.");
            }
            checked.add(List.copyOf(vector));
        }
        return List.copyOf(checked);
    }

    private static DocumentUploadException invalidResponse(String message) {
        return new DocumentUploadException(HttpStatus.BAD_GATEWAY, message);
    }
}
