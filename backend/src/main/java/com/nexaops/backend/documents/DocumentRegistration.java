package com.nexaops.backend.documents;

import java.util.UUID;

public record DocumentRegistration(
        UUID documentId, String status, String storageKey, int chunkCount, int embeddedChunkCount, boolean duplicate
) { }
