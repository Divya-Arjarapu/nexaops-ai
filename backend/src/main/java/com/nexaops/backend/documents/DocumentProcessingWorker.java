package com.nexaops.backend.documents;

import java.util.LinkedHashMap;
import java.util.Map;

import com.nexaops.backend.audit.AuditService;
import com.nexaops.backend.observability.RequestCorrelation;
import com.nexaops.backend.security.SystemPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Polls the durable job table and processes one document at a time. The scheduler thread has no user session,
 * so each job runs under a dedicated system identity: internal AI-service tokens are then signed for that service
 * identity with the narrow per-call scopes (document:extract, embedding:generate) instead of failing.
 */
@Component
public class DocumentProcessingWorker {
    private static final Logger logger = LoggerFactory.getLogger(DocumentProcessingWorker.class);
    static final String SERVICE_NAME = "document-processing-worker";

    private final DocumentProcessingJobService jobs;
    private final DocumentUploadService uploads;
    private final ObjectProvider<AuditService> audit;

    public DocumentProcessingWorker(DocumentProcessingJobService jobs, DocumentUploadService uploads,
                                    ObjectProvider<AuditService> audit) {
        this.jobs = jobs;
        this.uploads = uploads;
        this.audit = audit;
    }

    @Scheduled(fixedDelayString = "${nexaops.documents.processing-poll-interval:1000}")
    public void poll() {
        jobs.failExpiredExhaustedLeases();
        ClaimedDocumentJob job = jobs.claimNext();
        if (job == null) return;

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(SystemPrincipal.authentication(SERVICE_NAME));
        SecurityContextHolder.setContext(context);
        MDC.put(RequestCorrelation.MDC_KEY, "job-" + job.documentId() + "-" + job.totalAttemptCount());
        long started = System.nanoTime();
        try {
            record("DOCUMENT_PROCESSING_STARTED", job, AuditService.Outcome.SUCCESS, Map.of());
            DocumentUploadResponse result = uploads.processQueued(job.documentId());
            jobs.complete(job.documentId());
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("durationMs", elapsedMs(started));
            details.put("chunks", result.chunkCount());
            details.put("embeddedChunks", result.embeddingCount());
            if (result.pageCount() != null) details.put("pages", result.pageCount());
            record("DOCUMENT_PROCESSING_COMPLETED", job, AuditService.Outcome.SUCCESS, details);
        } catch (RuntimeException exception) {
            String safeMessage = exception instanceof DocumentUploadException
                    ? exception.getMessage()
                    : "Document processing failed. Check service logs and retry the document.";
            logger.error("Document processing failed for document {} on attempt {}",
                    job.documentId(), job.attemptCount(), exception);
            jobs.failOrRetry(job, safeMessage);
            record("DOCUMENT_PROCESSING_FAILED", job, AuditService.Outcome.FAILURE,
                    Map.of("durationMs", elapsedMs(started), "willRetry", job.attemptCount() < 3,
                            "reason", safeMessage));
        } finally {
            SecurityContextHolder.clearContext();
            MDC.remove(RequestCorrelation.MDC_KEY);
        }
    }

    private void record(String action, ClaimedDocumentJob job, AuditService.Outcome outcome, Map<String, ?> extra) {
        AuditService auditService = audit.getIfAvailable();
        if (auditService == null) return;
        Map<String, Object> metadata = new LinkedHashMap<>(extra);
        metadata.put("attempt", job.totalAttemptCount());
        auditService.record(action, "DOCUMENT", job.documentId(), outcome, metadata);
    }

    private static long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
