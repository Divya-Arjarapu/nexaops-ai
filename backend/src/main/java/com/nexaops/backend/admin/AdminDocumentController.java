package com.nexaops.backend.admin;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;

@RestController
@RequestMapping("/api/admin/documents")
public class AdminDocumentController {

    private final AdminDocumentService documentService;

    public AdminDocumentController(AdminDocumentService documentService) {
        this.documentService = documentService;
    }

    @GetMapping
    public List<ManagedDocument> list() {
        return documentService.list();
    }

    @DeleteMapping("/{documentId}")
    public ResponseEntity<Void> delete(@PathVariable String documentId) {
        UUID id;
        try {
            id = UUID.fromString(documentId);
        } catch (IllegalArgumentException exception) {
            throw new AdminDocumentException(HttpStatus.BAD_REQUEST, "A valid document ID is required.");
        }
        documentService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{documentId}/retry")
    public ResponseEntity<Void> retry(@PathVariable String documentId) {
        UUID id;
        try {
            id = UUID.fromString(documentId);
        } catch (IllegalArgumentException exception) {
            throw new AdminDocumentException(HttpStatus.BAD_REQUEST, "A valid document ID is required.");
        }
        documentService.retry(id);
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/{documentId}/history")
    public List<com.nexaops.backend.documents.DocumentProcessingAttemptResponse> history(
            @PathVariable String documentId
    ) {
        UUID id;
        try {
            id = UUID.fromString(documentId);
        } catch (IllegalArgumentException exception) {
            throw new AdminDocumentException(HttpStatus.BAD_REQUEST, "A valid document ID is required.");
        }
        return documentService.history(id);
    }
}
