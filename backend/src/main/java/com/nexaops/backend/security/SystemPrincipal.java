package com.nexaops.backend.security;

import java.security.Principal;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

/**
 * Service identity used by background jobs (for example the document processing worker). It carries no
 * user roles; the AI service only accepts it for the narrow scope encoded in each signed internal token.
 */
public record SystemPrincipal(String serviceName) implements Principal {

    public static final String ISSUER = "nexaops:system";

    @Override
    public String getName() {
        return "system:" + serviceName;
    }

    public static Authentication authentication(String serviceName) {
        return UsernamePasswordAuthenticationToken.authenticated(new SystemPrincipal(serviceName), null, List.of());
    }
}
