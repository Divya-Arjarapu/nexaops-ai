package com.nexaops.backend.security;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthenticatedUserRegistryTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void persistsOnlyVerifiedIssuerAndSubjectAsStableIdentity() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuthenticatedUserRegistry registry = new AuthenticatedUserRegistry(jdbc);
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("verified-token")
                .header("alg", "RS256")
                .issuer("https://login.microsoftonline.com/example/v2.0")
                .subject("pairwise-subject")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        when(jdbc.queryForObject(anyString(), eq(UUID.class), eq(jwt.getIssuer().toString()), eq(jwt.getSubject())))
                .thenReturn(id);

        assertEquals(id, registry.currentEntraUserId());
        verify(jdbc).queryForObject(
                """
                INSERT INTO nexaops.users (identity_issuer, identity_subject)
                VALUES (?, ?)
                ON CONFLICT (identity_issuer, identity_subject)
                DO UPDATE SET last_seen_at = now()
                RETURNING id
                """,
                UUID.class,
                jwt.getIssuer().toString(),
                jwt.getSubject()
        );
    }

    @Test
    void leavesLegacyAndNonJwtSessionsWithoutInventedUploaderIdentity() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuthenticatedUserRegistry registry = new AuthenticatedUserRegistry(jdbc);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("legacy-admin", "opaque", List.of())
        );

        assertNull(registry.currentEntraUserId());
        verify(jdbc, never()).queryForObject(anyString(), eq(UUID.class), org.mockito.ArgumentMatchers.<Object>any());
    }
}
