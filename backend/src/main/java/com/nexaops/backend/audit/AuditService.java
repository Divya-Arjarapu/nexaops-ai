package com.nexaops.backend.audit;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.nexaops.backend.auth.LocalPrincipal;
import com.nexaops.backend.observability.RequestCorrelation;
import com.nexaops.backend.security.AuthenticatedUserRegistry;
import com.nexaops.backend.security.SystemPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes append-only audit events. Callers must invoke it outside their own business transaction (controllers
 * and workers do), so the event commits even when the business operation failed. Metadata must never contain
 * secrets, tokens, document text, prompts or answers: only sizes, counts, durations and identifiers.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    public enum Outcome { SUCCESS, FAILURE, DENIED }

    public record Actor(UUID userId, String label, String role) {
        public static Actor anonymous() {
            return new Actor(null, "anonymous", "ANONYMOUS");
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final AuthenticatedUserRegistry users;
    private final boolean enabled;

    public AuditService(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            AuthenticatedUserRegistry users,
            @Value("${nexaops.audit.enabled:true}") boolean enabled
    ) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.users = users;
        this.enabled = enabled;
    }

    public void record(String action, String resourceType, Object resourceId, Outcome outcome,
                       Map<String, ?> metadata) {
        if (!enabled) return;
        try {
            transaction.executeWithoutResult(status -> insert(currentActor(), action, resourceType, resourceId,
                    outcome, metadata));
        } catch (RuntimeException failure) {
            // Audit is best-effort for availability; the failure itself is logged with the request ID.
            log.error("Audit event {} could not be recorded", action, failure);
        }
    }

    public void recordAs(Actor actor, String action, String resourceType, Object resourceId, Outcome outcome,
                         Map<String, ?> metadata) {
        if (!enabled) return;
        try {
            transaction.executeWithoutResult(status -> insert(actor, action, resourceType, resourceId, outcome,
                    metadata));
        } catch (RuntimeException failure) {
            log.error("Audit event {} could not be recorded", action, failure);
        }
    }

    /** Resolves the actor for the current security context, registering verified users when needed. */
    public Actor currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) return Actor.anonymous();
        Object principal = authentication.getPrincipal();
        String role = highestRole(authentication.getAuthorities());
        if (principal instanceof SystemPrincipal system) {
            return new Actor(null, system.getName(), "SYSTEM");
        }
        if (principal instanceof LocalPrincipal local) {
            return new Actor(users.currentEntraUserId(), local.displayName() + " (" + local.username() + ")", role);
        }
        if (principal instanceof Jwt jwt) {
            String label = AuthenticatedUserRegistry.displayName(jwt);
            if (label == null) {
                String subject = jwt.getSubject() == null ? "unknown" : jwt.getSubject();
                label = "entra:" + (subject.length() > 12 ? subject.substring(0, 12) + "…" : subject);
            }
            return new Actor(users.currentEntraUserId(), label, role);
        }
        if ("anonymousUser".equals(principal)) return Actor.anonymous();
        return new Actor(null, authentication.getName(), role);
    }

    static String highestRole(Collection<? extends GrantedAuthority> authorities) {
        boolean member = false;
        for (GrantedAuthority authority : authorities) {
            if ("ROLE_ADMIN".equals(authority.getAuthority())) return "ADMIN";
            if ("ROLE_MEMBER".equals(authority.getAuthority())) member = true;
        }
        return member ? "MEMBER" : "NONE";
    }

    private void insert(Actor actor, String action, String resourceType, Object resourceId, Outcome outcome,
                        Map<String, ?> metadata) {
        jdbc.update("""
                INSERT INTO nexaops.audit_events
                    (actor_user_id, actor_label, actor_role, action, resource_type, resource_id, outcome,
                     request_id, metadata)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
                """,
                actor.userId(), limit(actor.label(), 200), actor.role(), action, resourceType,
                resourceId == null ? null : limit(resourceId.toString(), 200), outcome.name(),
                RequestCorrelation.currentRequestId(), toJson(metadata));
    }

    private static String limit(String value, int max) {
        if (value == null || value.isBlank()) return "unknown";
        return value.length() > max ? value.substring(0, max) : value;
    }

    /** Serialises a flat metadata map (strings, numbers, booleans) to JSON without external libraries. */
    static String toJson(Map<String, ?> metadata) {
        if (metadata == null || metadata.isEmpty()) return "{}";
        Map<String, Object> ordered = new LinkedHashMap<>(metadata);
        StringBuilder json = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : ordered.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            if (!first) json.append(',');
            first = false;
            json.append(quote(entry.getKey())).append(':');
            Object value = entry.getValue();
            if (value instanceof Number || value instanceof Boolean) {
                json.append(value);
            } else {
                String text = value.toString();
                json.append(quote(text.length() > 300 ? text.substring(0, 300) : text));
            }
        }
        return json.append('}').toString();
    }

    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }
}
