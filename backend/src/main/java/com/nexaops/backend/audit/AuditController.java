package com.nexaops.backend.audit;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Administrator-only views of the audit trail and operational metrics (secured under /api/admin/**). */
@RestController
@RequestMapping("/api/admin")
public class AuditController {

    public record AuditEventView(UUID id, OffsetDateTime occurredAt, String actor, String actorRole, String action,
                                 String resourceType, String resourceId, String outcome, String requestId,
                                 String metadata) {
    }

    public record AuditPage(List<AuditEventView> items, int page, int size, long total) {
    }

    public record ErrorResponse(String message) {
    }

    private static final Set<String> OUTCOMES = Set.of("SUCCESS", "FAILURE", "DENIED");

    private final JdbcTemplate jdbc;

    public AuditController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/audit")
    public AuditPage audit(
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        int safePage = Math.max(0, Math.min(page, 10_000));
        int safeSize = Math.max(1, Math.min(size, 100));
        String actorFilter = blankToNull(actor);
        String actionFilter = blankToNull(action);
        String outcomeFilter = blankToNull(outcome);
        if (actionFilter != null && !actionFilter.matches("[A-Z_]{2,64}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The action filter is invalid.");
        }
        if (outcomeFilter != null && !OUTCOMES.contains(outcomeFilter)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The outcome filter is invalid.");
        }
        OffsetDateTime fromTime = parseTime(from);
        OffsetDateTime toTime = parseTime(to);
        String actorPattern = actorFilter == null ? null : "%" + escapeLike(actorFilter) + "%";

        String where = """
                WHERE (CAST(? AS text) IS NULL OR actor_label ILIKE CAST(? AS text) ESCAPE '\\')
                  AND (CAST(? AS text) IS NULL OR action = CAST(? AS text))
                  AND (CAST(? AS text) IS NULL OR outcome = CAST(? AS text))
                  AND (CAST(? AS timestamptz) IS NULL OR occurred_at >= CAST(? AS timestamptz))
                  AND (CAST(? AS timestamptz) IS NULL OR occurred_at < CAST(? AS timestamptz))
                """;
        Object[] filterArgs = {actorPattern, actorPattern, actionFilter, actionFilter, outcomeFilter, outcomeFilter,
                fromTime, fromTime, toTime, toTime};
        Long total = jdbc.queryForObject("SELECT count(*) FROM nexaops.audit_events " + where, Long.class, filterArgs);

        List<Object> pageArgs = new ArrayList<>(java.util.Arrays.asList(filterArgs));
        pageArgs.add(safeSize);
        pageArgs.add(safePage * safeSize);
        List<AuditEventView> items = jdbc.query("""
                SELECT id, occurred_at, actor_label, actor_role, action, resource_type, resource_id, outcome,
                       request_id, metadata::text AS metadata
                FROM nexaops.audit_events
                """ + where + " ORDER BY occurred_at DESC, id LIMIT ? OFFSET ?",
                (result, row) -> new AuditEventView(
                        result.getObject("id", UUID.class),
                        result.getObject("occurred_at", OffsetDateTime.class),
                        result.getString("actor_label"),
                        result.getString("actor_role"),
                        result.getString("action"),
                        result.getString("resource_type"),
                        result.getString("resource_id"),
                        result.getString("outcome"),
                        result.getString("request_id"),
                        result.getString("metadata")),
                pageArgs.toArray());
        return new AuditPage(items, safePage, safeSize, total == null ? 0 : total);
    }

    /** Operational metrics computed from persisted data (documents, jobs and audit events). */
    @GetMapping("/metrics")
    public Map<String, Object> metrics() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("documentsByStatus", countsBy(
                "SELECT status AS key, count(*) AS value FROM nexaops.documents GROUP BY status"));
        metrics.put("chunks", jdbc.queryForMap("""
                SELECT count(*) AS total, count(*) FILTER (WHERE embedding IS NOT NULL) AS embedded
                FROM nexaops.document_chunks
                """));
        metrics.put("processingJobsByState", countsBy(
                "SELECT state AS key, count(*) AS value FROM nexaops.document_processing_jobs GROUP BY state"));
        metrics.put("auditEventsLast24hByAction", countsBy("""
                SELECT action AS key, count(*) AS value FROM nexaops.audit_events
                WHERE occurred_at > now() - interval '24 hours' GROUP BY action
                """));
        metrics.put("deniedRequestsLast24h", jdbc.queryForObject("""
                SELECT count(*) FROM nexaops.audit_events
                WHERE outcome = 'DENIED' AND occurred_at > now() - interval '24 hours'
                """, Long.class));
        metrics.put("ragLatencyLast24hMs", jdbc.queryForMap("""
                SELECT count(*) AS answers,
                       round(avg((metadata->>'durationMs')::numeric)) AS average,
                       round(CAST(percentile_cont(0.95) WITHIN GROUP (ORDER BY (metadata->>'durationMs')::numeric)
                             AS numeric)) AS p95
                FROM nexaops.audit_events
                WHERE action = 'RAG_QUERY' AND outcome = 'SUCCESS'
                  AND occurred_at > now() - interval '24 hours' AND metadata->>'durationMs' IS NOT NULL
                """));
        metrics.put("generatedAt", OffsetDateTime.now());
        return metrics;
    }

    private Map<String, Long> countsBy(String sql) {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbc.query(sql, result -> {
            counts.put(result.getString("key"), result.getLong("value"));
        });
        return counts;
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ErrorResponse> unavailable(DataAccessException exception) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ErrorResponse("Audit data is temporarily unavailable. Please try again."));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> badRequest(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .body(new ErrorResponse(exception.getReason() == null ? "Invalid request." : exception.getReason()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static OffsetDateTime parseTime(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return OffsetDateTime.parse(value.trim());
        } catch (DateTimeParseException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dates must be ISO-8601 with an offset.");
        }
    }

    private static String escapeLike(String value) {
        String limited = value.length() > 100 ? value.substring(0, 100) : value;
        return limited.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
