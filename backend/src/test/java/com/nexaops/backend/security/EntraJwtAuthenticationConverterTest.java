package com.nexaops.backend.security;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EntraJwtAuthenticationConverterTest {
    private final EntraJwtAuthenticationConverter converter = new EntraJwtAuthenticationConverter();

    @Test
    void mapsOnlyConfiguredApplicationRoles() {
        Jwt jwt = Jwt.withTokenValue("signed-token").header("alg", "RS256").subject("subject-42")
                .claim("roles", List.of("MEMBER", "ADMIN", "UNRECOGNIZED")).build();

        assertEquals(List.of("ROLE_ADMIN", "ROLE_MEMBER"), converter.convert(jwt).getAuthorities().stream()
                .map(authority -> authority.getAuthority()).sorted().toList());
    }

    @Test
    void missingRolesGrantNoApplicationAuthority() {
        Jwt jwt = Jwt.withTokenValue("signed-token").header("alg", "RS256").subject("subject-42").build();
        assertEquals(List.of(), converter.convert(jwt).getAuthorities());
    }
}
