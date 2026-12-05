package com.nexaops.backend.documents;

import java.util.UUID;

public record StoredDocumentSource(UUID documentId, String filename, String mediaType, String sha256, String storageKey) { }
