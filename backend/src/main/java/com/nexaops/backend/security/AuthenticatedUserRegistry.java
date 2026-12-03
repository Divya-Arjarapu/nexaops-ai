package com.nexaops.backend.security;

import java.util.UUID;

import com.nexaops.backend.auth.LocalPrincipal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
public class AuthenticatedUserRegistry {

    private final JdbcTemplate jdbcTemplate;

    public AuthenticatedUserRegistry(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Registers (or refreshes) the verified user behind the current request and returns the internal user ID.
     * Microsoft Entra users are keyed by verified issuer + subject. Demo accounts are recorded under the
     * {@link LocalPrincipal#ISSUER} issuer so they are never confused with Entra identities. Legacy admin and
     * system sessions return {@code null}: no identity is invented for them.
     */
    public UUID currentEntraUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        if (authentication.getPrincipal() instanceof LocalPrincipal local) {
            return jdbcTemplate.queryForObject("""
                    INSERT INTO nexaops.users (identity_issuer, identity_subject, display_name, identity_provider)
                    VALUES (?, ?, ?, 'DEMO')
                    ON CONFLICT (identity_issuer, identity_subject)
                    DO UPDATE SET last_seen_at = now(), display_name = EXCLUDED.display_name
                    RETURNING id
                    """, UUID.class, LocalPrincipal.ISSUER, local.username(), local.displayName());
        }
        if (!(authentication.getPrincipal() instanceof Jwt jwt)) {
            return null;
        }
        String issuer = jwt.getIssuer() == null ? null : jwt.getIssuer().toString();
        String subject = jwt.getSubject();
        if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
            throw new IllegalStateException("The verified Entra identity is missing its issuer or subject.");
        }
        UUID id = jdbcTemplate.queryForObject("""
                INSERT INTO nexaops.users (identity_issuer, identity_subject)
                VALUES (?, ?)
                ON CONFLICT (identity_issuer, identity_subject)
                DO UPDATE SET last_seen_at = now()
                RETURNING id
                """, UUID.class, issuer, subject);
        String displayName = displayName(jwt);
        String email = email(jwt);
        if (id != null && (displayName != null || email != null)) {
            jdbcTemplate.update("""
                    UPDATE nexaops.users
                    SET display_name = COALESCE(?, display_name), email = COALESCE(?, email)
                    WHERE id = ?
                    """, displayName, email, id);
        }
        return id;
    }

    /** Human-readable, non-secret label for the verified identity (used in audit records and the UI). */
    public static String displayName(Jwt jwt) {
        return firstText(jwt.getClaimAsString("name"), jwt.getClaimAsString("preferred_username"));
    }

    static String email(Jwt jwt) {
        String candidate = firstText(jwt.getClaimAsString("email"), jwt.getClaimAsString("preferred_username"));
        return candidate != null && candidate.contains("@") ? candidate : null;
    }

    private static String firstText(String first, String second) {
        if (first != null && !first.isBlank()) return truncate(first.trim());
        if (second != null && !second.isBlank()) return truncate(second.trim());
        return null;
    }

    private static String truncate(String value) {
        return value.length() > 200 ? value.substring(0, 200) : value;
    }
}
