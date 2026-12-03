package com.nexaops.backend.documents;

import java.util.LinkedHashMap;
import java.util.Map;

import com.nexaops.backend.audit.AuditService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/documents")
public class DocumentUploadController {

    private final DocumentUploadService documentUploadService;
    private final ObjectProvider<AuditService> audit;

    public DocumentUploadController(DocumentUploadService documentUploadService, ObjectProvider<AuditService> audit) {
        this.documentUploadService = documentUploadService;
        this.audit = audit;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocumentUploadResponse> upload(
            @RequestPart("file") MultipartFile file
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("filename", file.getOriginalFilename() == null ? "unnamed" : file.getOriginalFilename());
        details.put("sizeBytes", file.getSize());
        try {
            DocumentUploadResponse response = documentUploadService.enqueue(file);
            details.put("status", response.status());
            details.put("duplicate", response.message() != null && response.message().startsWith("An identical"));
            record(response.documentId(), "FAILED".equals(response.status())
                    ? AuditService.Outcome.FAILURE : AuditService.Outcome.SUCCESS, details);
            return ResponseEntity.status("READY".equals(response.status()) ? HttpStatus.OK : HttpStatus.ACCEPTED)
                    .body(response);
        } catch (RuntimeException exception) {
            details.put("reason", exception instanceof DocumentUploadException ? exception.getMessage() : "error");
            record(null, AuditService.Outcome.FAILURE, details);
            throw exception;
        }
    }

    @GetMapping("/{documentId}")
    public DocumentProcessingStatusResponse status(@PathVariable String documentId) {
        return documentUploadService.processingStatus(parseId(documentId));
    }

    private void record(Object documentId, AuditService.Outcome outcome, Map<String, ?> details) {
        AuditService auditService = audit.getIfAvailable();
        if (auditService != null) auditService.record("DOCUMENT_UPLOAD", "DOCUMENT", documentId, outcome, details);
    }

    private static java.util.UUID parseId(String value) {
        try {
            return java.util.UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new DocumentUploadException(HttpStatus.BAD_REQUEST, "A valid document ID is required.");
        }
    }
}
