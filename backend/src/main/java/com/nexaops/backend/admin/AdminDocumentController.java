package com.nexaops.backend.admin;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nexaops.backend.audit.AuditService;
import com.nexaops.backend.documents.DocumentProcessingAttemptResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/documents")
public class AdminDocumentController {

    private final AdminDocumentService documentService;
    private final ObjectProvider<AuditService> audit;

    public AdminDocumentController(AdminDocumentService documentService, ObjectProvider<AuditService> audit) {
        this.documentService = documentService;
        this.audit = audit;
    }

    @GetMapping
    public List<ManagedDocument> list() {
        return documentService.list();
    }

    @DeleteMapping("/{documentId}")
    public ResponseEntity<Void> delete(@PathVariable String documentId) {
        UUID id = parseId(documentId);
        try {
            documentService.delete(id);
        } catch (RuntimeException exception) {
            record("DOCUMENT_DELETE", id, AuditService.Outcome.FAILURE, Map.of("reason", safe(exception)));
            throw exception;
        }
        record("DOCUMENT_DELETE", id, AuditService.Outcome.SUCCESS, Map.of());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{documentId}/retry")
    public ResponseEntity<Void> retry(@PathVariable String documentId) {
        UUID id = parseId(documentId);
        try {
            documentService.retry(id);
        } catch (RuntimeException exception) {
            record("DOCUMENT_RETRY", id, AuditService.Outcome.FAILURE, Map.of("reason", safe(exception)));
            throw exception;
        }
        record("DOCUMENT_RETRY", id, AuditService.Outcome.SUCCESS, Map.of());
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/{documentId}/history")
    public List<DocumentProcessingAttemptResponse> history(@PathVariable String documentId) {
        return documentService.history(parseId(documentId));
    }

    private void record(String action, UUID id, AuditService.Outcome outcome, Map<String, ?> details) {
        AuditService auditService = audit.getIfAvailable();
        if (auditService != null) auditService.record(action, "DOCUMENT", id, outcome, details);
    }

    private static String safe(RuntimeException exception) {
        return exception instanceof AdminDocumentException || exception instanceof
                com.nexaops.backend.documents.DocumentUploadException ? exception.getMessage() : "error";
    }

    private static UUID parseId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new AdminDocumentException(HttpStatus.BAD_REQUEST, "A valid document ID is required.");
        }
    }
}
