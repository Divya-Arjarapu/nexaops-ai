package com.nexaops.backend.admin;

import java.util.UUID;

import com.nexaops.backend.documents.DocumentOriginalStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DocumentStorageCleanupWorker {
    private static final Logger logger = LoggerFactory.getLogger(DocumentStorageCleanupWorker.class);
    private final DocumentStorageCleanupJobService jobs;
    private final DocumentOriginalStore store;

    public DocumentStorageCleanupWorker(DocumentStorageCleanupJobService jobs, DocumentOriginalStore store) {
        this.jobs = jobs;
        this.store = store;
    }

    @Scheduled(fixedDelayString = "${nexaops.documents.processing-poll-interval:1000}")
    public void poll() {
        String claimed = jobs.claimNext();
        if (claimed == null) return;
        int separator = claimed.indexOf(':');
        UUID id = UUID.fromString(claimed.substring(0, separator));
        String key = claimed.substring(separator + 1);
        try {
            store.delete(key);
            jobs.complete(id);
        } catch (RuntimeException exception) {
            logger.error("Original file cleanup failed for cleanup job {}", id, exception);
            jobs.retryOrFail(id, "Original file cleanup failed; automatic retry is scheduled.");
        }
    }
}
