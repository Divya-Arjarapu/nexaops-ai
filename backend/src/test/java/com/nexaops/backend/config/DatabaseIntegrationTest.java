package com.nexaops.backend.config;

import java.util.Map;
import java.util.UUID;

import com.nexaops.backend.audit.AuditService;
import com.nexaops.backend.documents.DocumentOriginalStore;
import com.nexaops.backend.documents.DocumentStorageException;
import com.nexaops.backend.documents.DatabaseDocumentOriginalStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs against a disposable PostgreSQL + pgvector database (CI service container or a scratch database).
 * Never point NEXAOPS_DB_TESTS at a live database: Flyway migrations are applied.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "nexaops.documents.workers.enabled=false",
        "nexaops.documents.storage-type=database"
})
@EnabledIfEnvironmentVariable(named = "NEXAOPS_DB_TESTS", matches = "true")
class DatabaseIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AuditService audit;
    @Autowired private DocumentOriginalStore originals;

    @Test
    void allMigrationsApplyInOrderAndKeepVectorDimension() {
        assertEquals(5, jdbc.queryForObject(
                "SELECT max(CAST(version AS integer)) FROM nexaops.flyway_schema_history WHERE success", Integer.class));
        assertEquals("vector(768)", jdbc.queryForObject("""
                SELECT format_type(a.atttypid, a.atttypmod) FROM pg_attribute a
                JOIN pg_class c ON c.oid = a.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'nexaops' AND c.relname = 'document_chunks' AND a.attname = 'embedding'
                """, String.class));
    }

    @Test
    void auditEventsAreAppendOnly() {
        audit.recordAs(new AuditService.Actor(null, "integration-test", "SYSTEM"), "INTEGRATION_CHECK", "TEST",
                null, AuditService.Outcome.SUCCESS, Map.of("durationMs", 3));
        Long rows = jdbc.queryForObject(
                "SELECT count(*) FROM nexaops.audit_events WHERE action = 'INTEGRATION_CHECK'", Long.class);
        assertTrue(rows != null && rows >= 1);
        assertThrows(DataAccessException.class,
                () -> jdbc.update("UPDATE nexaops.audit_events SET outcome = 'FAILURE' WHERE action = 'INTEGRATION_CHECK'"));
        assertThrows(DataAccessException.class,
                () -> jdbc.update("DELETE FROM nexaops.audit_events WHERE action = 'INTEGRATION_CHECK'"));
    }

    @Test
    void databaseOriginalStoreRoundTripsAndDeletesFiles() {
        assertInstanceOf(DatabaseDocumentOriginalStore.class, originals);
        String key = UUID.randomUUID() + "/" + "b".repeat(64);
        byte[] content = "Leave policy: 24 days per year.".getBytes();
        originals.put(key, "text/plain", content);
        assertArrayEquals(content, originals.read(key));
        originals.delete(key);
        assertThrows(DocumentStorageException.class, () -> originals.read(key));
        assertThrows(DocumentStorageException.class, () -> originals.put("../escape", "text/plain", content));
    }
}
