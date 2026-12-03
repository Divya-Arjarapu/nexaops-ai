package com.nexaops.backend.integration;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InternalJwtSignerTest {

    @Test
    void signsShortLivedScopedTokenWithAsymmetricKeyAndVerifiedIdentityClaims() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        Instant now = Instant.parse("2026-12-03T10:00:00Z");
        InternalJwtSigner signer = new InternalJwtSigner(
                "", "nexaops-backend", "nexaops-ai-service", "test-key", 90,
                new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC), keyPair.getPrivate()
        );

        String[] parts = signer.sign("stable-subject", "https://entra.example/issuer", List.of("MEMBER"),
                "retrieval:search").split("\\.");
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(keyPair.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));

        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])));
        String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        assertTrue(claims.contains("nexaops-ai-service"));
        assertTrue(claims.contains("stable-subject"));
        assertTrue(claims.contains("https://entra.example/issuer"));
        assertTrue(claims.contains("retrieval:search"));
        assertTrue(claims.contains("MEMBER"));
        assertTrue(claims.contains("\"exp\":1796292090"));
        assertEquals("RS256", new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8)
                .contains("RS256") ? "RS256" : "missing");
    }
}
