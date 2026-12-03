package com.nexaops.backend.documents;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/documents")
public class DocumentUploadController {

    private final DocumentUploadService documentUploadService;

    public DocumentUploadController(DocumentUploadService documentUploadService) {
        this.documentUploadService = documentUploadService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocumentUploadResponse> upload(
            @RequestPart("file") MultipartFile file
    ) {
        DocumentUploadResponse response = documentUploadService.enqueue(file);
        return ResponseEntity.status("READY".equals(response.status()) ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .body(response);
    }

    @org.springframework.web.bind.annotation.GetMapping("/{documentId}")
    public DocumentProcessingStatusResponse status(@org.springframework.web.bind.annotation.PathVariable String documentId) {
        return documentUploadService.processingStatus(parseId(documentId));
    }

    private static java.util.UUID parseId(String value) {
        try {
            return java.util.UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new DocumentUploadException(HttpStatus.BAD_REQUEST, "A valid document ID is required.");
        }
    }
}
