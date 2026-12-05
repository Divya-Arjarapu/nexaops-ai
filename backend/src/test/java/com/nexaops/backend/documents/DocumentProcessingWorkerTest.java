package com.nexaops.backend.documents;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.nexaops.backend.audit.AuditService;
import com.nexaops.backend.security.SystemPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regression test: queued jobs run on a scheduler thread with no user session. Internal AI-service tokens need an
 * authenticated identity, so without a system identity every queued document failed after its retries.
 */
class DocumentProcessingWorkerTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AuditService> noAudit() {
        return mock(ObjectProvider.class);
    }

    @Test
    void processesQueuedJobUnderSystemIdentityAndClearsItAfterwards() {
        DocumentProcessingJobService jobs = mock(DocumentProcessingJobService.class);
        DocumentUploadService uploads = mock(DocumentUploadService.class);
        UUID documentId = UUID.randomUUID();
        ClaimedDocumentJob job = new ClaimedDocumentJob(documentId, 1, 1);
        when(jobs.claimNext()).thenReturn(job);
        AtomicReference<Authentication> seen = new AtomicReference<>();
        when(uploads.processQueued(documentId)).thenAnswer(invocation -> {
            seen.set(SecurityContextHolder.getContext().getAuthentication());
            return new DocumentUploadResponse(documentId, "policy.txt", "READY", 10, 1, 1, 1, "done");
        });

        new DocumentProcessingWorker(jobs, uploads, noAudit()).poll();

        assertInstanceOf(SystemPrincipal.class, seen.get().getPrincipal());
        assertEquals("system:document-processing-worker", seen.get().getName());
        verify(jobs).complete(documentId);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void failedJobIsScheduledForRetryWithSafeMessage() {
        DocumentProcessingJobService jobs = mock(DocumentProcessingJobService.class);
        DocumentUploadService uploads = mock(DocumentUploadService.class);
        UUID documentId = UUID.randomUUID();
        ClaimedDocumentJob job = new ClaimedDocumentJob(documentId, 1, 1);
        when(jobs.claimNext()).thenReturn(job);
        when(uploads.processQueued(documentId)).thenThrow(
                new DocumentUploadException(HttpStatus.UNPROCESSABLE_ENTITY, "The document contains no extractable text."));

        new DocumentProcessingWorker(jobs, uploads, noAudit()).poll();

        verify(jobs).failOrRetry(job, "The document contains no extractable text.");
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
