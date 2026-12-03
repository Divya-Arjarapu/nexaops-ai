package com.nexaops.backend.documents;

import java.util.List;
import java.util.UUID;

import com.nexaops.backend.security.AuthenticatedUserRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentUploadServiceTest {

    @Test
    void asynchronousUploadPersistsOriginalAndQueuesExactlyOnce() {
        DocumentExtractionClient extractor = mock(DocumentExtractionClient.class);
        DocumentPersistenceService persistence = mock(DocumentPersistenceService.class);
        DocumentEmbeddingService embedding = mock(DocumentEmbeddingService.class);
        AuthenticatedUserRegistry users = mock(AuthenticatedUserRegistry.class);
        DocumentOriginalStore originals = mock(DocumentOriginalStore.class);
        DocumentProcessingJobService jobs = mock(DocumentProcessingJobService.class);
        UUID id = UUID.randomUUID();
        when(persistence.registerUploadedDocument(any(), eq(null)))
                .thenReturn(new DocumentRegistration(id, "UPLOADED", null, 0, 0, false));
        when(persistence.hasActiveJob(id)).thenReturn(false);
        DocumentUploadService service = new DocumentUploadService(new DocumentUploadValidator(1024), extractor,
                new DocumentChunker(100, 3), persistence, embedding, users, originals, jobs);

        DocumentUploadResponse response = service.enqueue(
                new MockMultipartFile("file", "queued.txt", "text/plain", "queue this".getBytes()));

        assertEquals("UPLOADED", response.status());
        org.mockito.ArgumentCaptor<String> key = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(originals).put(key.capture(), eq("text/plain"), any());
        org.junit.jupiter.api.Assertions.assertTrue(key.getValue().startsWith(id + "/"));
        org.junit.jupiter.api.Assertions.assertTrue(key.getValue().matches(".*[0-9a-f]{64}$"));
        verify(jobs).enqueue(id);
    }

    @Test
    void duplicateReadyDocumentDoesNotWriteAnotherOriginalOrQueueAnotherJob() {
        DocumentPersistenceService persistence = mock(DocumentPersistenceService.class);
        DocumentOriginalStore originals = mock(DocumentOriginalStore.class);
        DocumentProcessingJobService jobs = mock(DocumentProcessingJobService.class);
        UUID id = UUID.randomUUID();
        when(persistence.registerUploadedDocument(any(), eq(null)))
                .thenReturn(new DocumentRegistration(id, "READY", "existing", 2, 2, true));
        DocumentUploadService service = new DocumentUploadService(new DocumentUploadValidator(1024),
                mock(DocumentExtractionClient.class), new DocumentChunker(100, 3), persistence,
                mock(DocumentEmbeddingService.class), mock(AuthenticatedUserRegistry.class), originals, jobs);

        DocumentUploadResponse response = service.enqueue(
                new MockMultipartFile("file", "duplicate.txt", "text/plain", "same bytes".getBytes()));

        assertEquals("READY", response.status());
        assertEquals(2, response.embeddingCount());
        verify(originals, never()).put(any(), any(), any());
        verify(jobs, never()).enqueue(any());
    }

    @Test
    void storageFailureProducesFailedStatusAndNoProcessingJob() {
        DocumentPersistenceService persistence = mock(DocumentPersistenceService.class);
        DocumentOriginalStore originals = mock(DocumentOriginalStore.class);
        DocumentProcessingJobService jobs = mock(DocumentProcessingJobService.class);
        UUID id = UUID.randomUUID();
        when(persistence.registerUploadedDocument(any(), eq(null)))
                .thenReturn(new DocumentRegistration(id, "UPLOADED", null, 0, 0, false));
        when(persistence.hasActiveJob(id)).thenReturn(false);
        doThrow(new DocumentStorageException("storage unavailable")).when(originals).put(any(), any(), any());
        DocumentUploadService service = new DocumentUploadService(new DocumentUploadValidator(1024),
                mock(DocumentExtractionClient.class), new DocumentChunker(100, 3), persistence,
                mock(DocumentEmbeddingService.class), mock(AuthenticatedUserRegistry.class), originals, jobs);

        DocumentUploadResponse response = service.enqueue(
                new MockMultipartFile("file", "failed.txt", "text/plain", "storage error".getBytes()));

        assertEquals("FAILED", response.status());
        verify(persistence).updateStatus(id, DocumentProcessingStatus.FAILED,
                "The original file could not be stored; upload it again after storage is available.");
        verify(jobs, never()).enqueue(any());
    }

    @Test
    void successfulUploadExtractsPersistsEmbedsAndReturnsAccurateReadyStatus() {
        DocumentExtractionClient extractor = mock(DocumentExtractionClient.class);
        DocumentPersistenceService persistence = mock(DocumentPersistenceService.class);
        DocumentEmbeddingService embeddingService = mock(DocumentEmbeddingService.class);
        AuthenticatedUserRegistry userRegistry = mock(AuthenticatedUserRegistry.class);
        when(extractor.extract(any())).thenReturn(new DocumentExtractionResponse(
                "notes.txt", "text/plain", List.of(new ExtractedPage(null, "A short document body.")), 22, null
        ));
        UUID id = UUID.randomUUID();
        when(persistence.createUploadedDocument(any(), eq(null))).thenReturn(id);
        when(embeddingService.generate(id)).thenReturn(new DocumentEmbeddingResponse(
                id, "nomic-embed-text", 1, 1, 0, 0, "READY", "complete"
        ));
        DocumentUploadService service = new DocumentUploadService(
                new DocumentUploadValidator(1024), extractor, new DocumentChunker(100, 3), persistence, embeddingService, userRegistry
        );
        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain", "A short document body.".getBytes());

        DocumentUploadResponse response = service.upload(file);

        assertEquals(id, response.documentId());
        assertEquals("READY", response.status());
        assertEquals(1, response.chunkCount());
        assertEquals(1, response.embeddingCount());
        verify(persistence).createUploadedDocument(any(), eq(null));
        verify(persistence).storeChunks(eq(id), anyList());
        verify(embeddingService).generate(id);
        verify(persistence).updateStatus(id, DocumentProcessingStatus.PROCESSING, "Extracting and embedding document text.");
    }

    @Test
    void extractionOfEmptyDocumentMarksPersistedRecordFailed() {
        DocumentExtractionClient extractor = mock(DocumentExtractionClient.class);
        DocumentPersistenceService persistence = mock(DocumentPersistenceService.class);
        DocumentEmbeddingService embeddingService = mock(DocumentEmbeddingService.class);
        AuthenticatedUserRegistry userRegistry = mock(AuthenticatedUserRegistry.class);
        when(extractor.extract(any())).thenReturn(new DocumentExtractionResponse(
                "empty.txt", "text/plain", List.of(new ExtractedPage(null, "  \n ")), 4, null
        ));
        UUID id = UUID.randomUUID();
        when(persistence.createUploadedDocument(any(), eq(null))).thenReturn(id);

        DocumentUploadException exception = assertThrows(DocumentUploadException.class,
                () -> new DocumentUploadService(new DocumentUploadValidator(1024), extractor,
                        new DocumentChunker(100, 3), persistence, embeddingService, userRegistry)
                        .upload(new MockMultipartFile("file", "empty.txt", "text/plain", "body".getBytes())));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exception.status());
        verify(persistence).updateStatus(id, DocumentProcessingStatus.FAILED, "Document processing failed; retry processing.");
        verify(persistence, never()).storeChunks(eq(id), anyList());
        verify(embeddingService, never()).generate(any());
    }

    @Test
    void rejectsUnsupportedFilesBeforeCallingPython() {
        DocumentExtractionClient extractor = mock(DocumentExtractionClient.class);
        DocumentPersistenceService persistence = mock(DocumentPersistenceService.class);
        DocumentEmbeddingService embeddingService = mock(DocumentEmbeddingService.class);
        AuthenticatedUserRegistry userRegistry = mock(AuthenticatedUserRegistry.class);
        DocumentUploadService service = new DocumentUploadService(
                new DocumentUploadValidator(100), extractor, new DocumentChunker(20, 2), persistence, embeddingService, userRegistry
        );

        DocumentUploadException error = assertThrows(DocumentUploadException.class,
                () -> service.upload(new MockMultipartFile("file", "archive.zip", "application/zip", new byte[]{1})));

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, error.status());
        verify(extractor, never()).extract(any());
        verify(persistence, never()).createUploadedDocument(any(), any());
    }

    @Test
    void extractionFailurePersistsFailedStatusForTheRegisteredDocument() {
        DocumentExtractionClient extractor = mock(DocumentExtractionClient.class);
        DocumentPersistenceService persistence = mock(DocumentPersistenceService.class);
        DocumentEmbeddingService embeddingService = mock(DocumentEmbeddingService.class);
        AuthenticatedUserRegistry userRegistry = mock(AuthenticatedUserRegistry.class);
        UUID id = UUID.randomUUID();
        when(persistence.createUploadedDocument(any(), eq(null))).thenReturn(id);
        when(extractor.extract(any())).thenThrow(new DocumentUploadException(HttpStatus.SERVICE_UNAVAILABLE, "Extraction service offline."));
        DocumentUploadService service = new DocumentUploadService(
                new DocumentUploadValidator(100), extractor, new DocumentChunker(20, 2), persistence, embeddingService, userRegistry
        );

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(DocumentUploadException.class,
                () -> service.upload(new MockMultipartFile("file", "notes.txt", "text/plain", "body".getBytes()))).status());
        verify(persistence).updateStatus(id, DocumentProcessingStatus.FAILED, "Document processing failed; retry processing.");
    }

    @Test
    void embeddingFailureMarksDocumentFailedAndPreservesOriginalFailure() {
        DocumentExtractionClient extractor = mock(DocumentExtractionClient.class);
        DocumentPersistenceService persistence = mock(DocumentPersistenceService.class);
        DocumentEmbeddingService embeddingService = mock(DocumentEmbeddingService.class);
        AuthenticatedUserRegistry userRegistry = mock(AuthenticatedUserRegistry.class);
        UUID id = UUID.randomUUID();
        DocumentUploadException upstream = new DocumentUploadException(HttpStatus.SERVICE_UNAVAILABLE, "Ollama unavailable.");
        when(persistence.createUploadedDocument(any(), eq(null))).thenReturn(id);
        when(extractor.extract(any())).thenReturn(new DocumentExtractionResponse(
                "notes.txt", "text/plain", List.of(new ExtractedPage(null, "body")), 4, null
        ));
        when(embeddingService.generate(id)).thenThrow(upstream);

        DocumentUploadException thrown = assertThrows(DocumentUploadException.class,
                () -> new DocumentUploadService(new DocumentUploadValidator(100), extractor,
                        new DocumentChunker(100, 2), persistence, embeddingService, userRegistry)
                        .upload(new MockMultipartFile("file", "notes.txt", "text/plain", "body".getBytes())));

        assertEquals(upstream, thrown);
        verify(persistence).updateStatus(id, DocumentProcessingStatus.FAILED, "Document processing failed; retry processing.");
    }
}
