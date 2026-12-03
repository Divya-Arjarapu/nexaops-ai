package com.nexaops.backend.admin;

import java.time.OffsetDateTime;
import java.util.UUID;

public record ManagedDocument(
        UUID documentId,
        String filename,
        OffsetDateTime uploadedAt,
        String status,
        int chunkCount,
        int embeddedChunkCount,
        String statusMessage,
        int processingAttempts
) {
    public ManagedDocument(UUID documentId, String filename, OffsetDateTime uploadedAt,
                          String status, int chunkCount, int embeddedChunkCount) {
        this(documentId, filename, uploadedAt, status, chunkCount, embeddedChunkCount, null, 0);
    }
}
