package com.nexaops.backend.rag;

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
@RequestMapping("/api/rag")
public class RagAnswerController {

    private final RagAnswerService ragAnswerService;
    private final ObjectProvider<AuditService> audit;

    public RagAnswerController(RagAnswerService ragAnswerService, ObjectProvider<AuditService> audit) {
        this.ragAnswerService = ragAnswerService;
        this.audit = audit;
    }

    /** Audits size, timing and grounding metadata only; the question and answer text are never stored. */
    @PostMapping(value = "/answer", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<RagAnswerResponse> answer(@RequestBody RagAnswerRequest request) {
        long started = System.nanoTime();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("queryChars", request == null || request.query() == null ? 0 : request.query().length());
        try {
            RagAnswerResponse response = ragAnswerService.answer(request);
            details.put("durationMs", (System.nanoTime() - started) / 1_000_000);
            details.put("grounded", response.hasContext());
            details.put("citations", response.citations() == null ? 0 : response.citations().size());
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
        if (auditService != null) auditService.record("RAG_QUERY", "KNOWLEDGE_BASE", null, outcome, details);
    }
}
