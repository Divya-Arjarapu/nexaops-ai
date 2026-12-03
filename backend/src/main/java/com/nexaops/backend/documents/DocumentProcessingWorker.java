package com.nexaops.backend.documents;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DocumentProcessingWorker {
    private static final Logger logger = LoggerFactory.getLogger(DocumentProcessingWorker.class);
    private final DocumentProcessingJobService jobs;
    private final DocumentUploadService uploads;

    public DocumentProcessingWorker(DocumentProcessingJobService jobs, DocumentUploadService uploads) {
        this.jobs = jobs;
        this.uploads = uploads;
    }

    @Scheduled(fixedDelayString = "${nexaops.documents.processing-poll-interval:1000}")
    public void poll() {
        jobs.failExpiredExhaustedLeases();
        ClaimedDocumentJob job = jobs.claimNext();
        if (job == null) return;
        try {
            uploads.processQueued(job.documentId());
            jobs.complete(job.documentId());
        } catch (RuntimeException exception) {
            String safeMessage = exception instanceof DocumentUploadException
                    ? exception.getMessage()
                    : "Document processing failed. Check service logs and retry the document.";
            logger.error("Document processing failed for document {} on attempt {}",
                    job.documentId(), job.attemptCount(), exception);
            jobs.failOrRetry(job, safeMessage);
        }
    }
}
