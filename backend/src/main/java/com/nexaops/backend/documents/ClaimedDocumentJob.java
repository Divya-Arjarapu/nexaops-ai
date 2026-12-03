package com.nexaops.backend.documents;

import java.util.UUID;

public record ClaimedDocumentJob(UUID documentId, int attemptCount, int totalAttemptCount) { }
