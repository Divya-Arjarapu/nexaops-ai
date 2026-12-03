package com.nexaops.backend.retrieval;

import java.util.LinkedHashMap;
import java.util.Map;

import com.nexaops.backend.audit.AuditService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/retrieval")
public class RetrievalSearchController {

    private final RetrievalSearchService retrievalService;
    private final ObjectProvider<AuditService> audit;

    public RetrievalSearchController(RetrievalSearchService retrievalService, ObjectProvider<AuditService> audit) {
        this.retrievalService = retrievalService;
        this.audit = audit;
    }

    @PostMapping(value = "/search", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<RetrievalSearchResponse> search(@RequestBody RetrievalSearchRequest request) {
        long started = System.nanoTime();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("queryChars", request == null || request.query() == null ? 0 : request.query().length());
        try {
            RetrievalSearchResponse response = retrievalService.search(request);
            details.put("durationMs", (System.nanoTime() - started) / 1_000_000);
            details.put("results", response.resultCount());
            record(AuditService.Outcome.SUCCESS, details);
            return ResponseEntity.ok(response);
        } catch (RuntimeException exception) {
            details.put("durationMs", (System.nanoTime() - started) / 1_000_000);
            details.put("error", exception.getClass().getSimpleName());
            record(AuditService.Outcome.FAILURE, details);
            throw exception;
        }
    }

    private void record(AuditService.Outcome outcome, Map<String, ?> details) {
        AuditService auditService = audit.getIfAvailable();
        if (auditService != null) auditService.record("SEARCH_QUERY", "KNOWLEDGE_BASE", null, outcome, details);
    }
}
