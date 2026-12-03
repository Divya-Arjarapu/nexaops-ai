package com.nexaops.backend.audit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nexaops.backend.auth.LocalPrincipal;
import com.nexaops.backend.security.AuthenticatedUserRegistry;
import com.nexaops.backend.security.SystemPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditServiceTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    private static PlatformTransactionManager transactions() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return manager;
    }

    @Test
    void recordsDemoActorRoleOutcomeRequestIdAndSafeMetadata() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuthenticatedUserRegistry users = mock(AuthenticatedUserRegistry.class);
        UUID userId = UUID.randomUUID();
        when(users.currentEntraUserId()).thenReturn(userId);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new LocalPrincipal("demo.admin", "Demo Admin", "ADMIN"), null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        MDC.put("requestId", "req-12345678");

        AuditService service = new AuditService(jdbc, transactions(), users, true);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("filename", "policy \"v2\".txt");
        metadata.put("sizeBytes", 42L);
        service.record("DOCUMENT_UPLOAD", "DOCUMENT", "doc-1", AuditService.Outcome.SUCCESS, metadata);

        verify(jdbc).update(anyString(), eq(userId), eq("Demo Admin (demo.admin)"), eq("ADMIN"),
                eq("DOCUMENT_UPLOAD"), eq("DOCUMENT"), eq("doc-1"), eq("SUCCESS"), eq("req-12345678"),
                eq("{\"filename\":\"policy \\\"v2\\\".txt\",\"sizeBytes\":42}"));
    }

    @Test
    void systemWorkerAndAnonymousActorsAreLabelledWithoutInventedIdentity() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuthenticatedUserRegistry users = mock(AuthenticatedUserRegistry.class);
        AuditService service = new AuditService(jdbc, transactions(), users, true);

        assertEquals("ANONYMOUS", service.currentActor().role());
        SecurityContextHolder.getContext().setAuthentication(SystemPrincipal.authentication("document-processing-worker"));
        AuditService.Actor actor = service.currentActor();
        assertEquals("SYSTEM", actor.role());
        assertEquals("system:document-processing-worker", actor.label());
        assertEquals(null, actor.userId());
    }

    @Test
    void jsonEncodingEscapesControlCharactersAndTruncatesLongValues() {
        assertEquals("{}", AuditService.toJson(Map.of()));
        assertEquals("{\"k\":\"a\\nb\\u0001\"}", AuditService.toJson(Map.of("k", "a\nb\u0001")));
        String encoded = AuditService.toJson(Map.of("k", "x".repeat(500)));
        assertEquals(300 + "{\"k\":\"\"}".length(), encoded.length());
    }

    @Test
    void auditFailureNeverBreaksTheBusinessRequest() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenThrow(new RuntimeException("database down"));
        AuditService service = new AuditService(jdbc, transactions(), mock(AuthenticatedUserRegistry.class), true);
        service.record("RAG_QUERY", "KNOWLEDGE_BASE", null, AuditService.Outcome.SUCCESS, Map.of("durationMs", 5));
    }
}
