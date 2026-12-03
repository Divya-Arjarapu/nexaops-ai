package com.nexaops.backend.documents;

import java.time.OffsetDateTime;

public record DocumentProcessingAttemptResponse(
        int attemptNumber, String state, OffsetDateTime startedAt, OffsetDateTime completedAt, String errorMessage
) { }
