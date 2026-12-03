package com.nexaops.backend.auth;

import java.security.Principal;

/**
 * Identity of a clearly labelled demo account. It is never presented as a Microsoft Entra identity:
 * the internal service token and the user registry record it under the {@value #ISSUER} issuer.
 */
public record LocalPrincipal(String username, String displayName, String role) implements Principal {

    public static final String ISSUER = "nexaops:demo";

    @Override
    public String getName() {
        return username;
    }
}
