package com.nexaops.backend.security;

import java.util.UUID;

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

    public UUID currentEntraUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return null;
        }
        String issuer = jwt.getIssuer() == null ? null : jwt.getIssuer().toString();
        String subject = jwt.getSubject();
        if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
            throw new IllegalStateException("The verified Entra identity is missing its issuer or subject.");
        }
        return jdbcTemplate.queryForObject("""
                INSERT INTO nexaops.users (identity_issuer, identity_subject)
                VALUES (?, ?)
                ON CONFLICT (identity_issuer, identity_subject)
                DO UPDATE SET last_seen_at = now()
                RETURNING id
                """, UUID.class, issuer, subject);
    }
}
