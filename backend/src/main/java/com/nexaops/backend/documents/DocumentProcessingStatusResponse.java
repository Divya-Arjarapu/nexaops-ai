package com.nexaops.backend.documents;

import java.util.UUID;

public record DocumentProcessingStatusResponse(
        UUID documentId,
        String filename,
        String status,
        String message,
        int chunkCount,
        int embeddedChunkCount,
        int attemptCount,
        String lastError
) { }
