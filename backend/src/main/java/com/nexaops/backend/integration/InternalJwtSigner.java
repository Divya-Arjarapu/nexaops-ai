package com.nexaops.backend.integration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class InternalJwtSigner {

    private final String privateKeyPath;
    private final String issuer;
    private final String audience;
    private final String keyId;
    private final long lifetimeSeconds;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final PrivateKey configuredPrivateKey;

    @Autowired
    public InternalJwtSigner(
            @Value("${nexaops.ai-service.security.signing-key-path:}") String privateKeyPath,
            @Value("${nexaops.ai-service.security.internal-token-issuer:nexaops-backend}") String issuer,
            @Value("${nexaops.ai-service.security.internal-token-audience:nexaops-ai-service}") String audience,
            @Value("${nexaops.ai-service.security.internal-token-key-id:local-key}") String keyId,
            @Value("${nexaops.ai-service.security.internal-token-ttl-seconds:90}") long lifetimeSeconds,
            ObjectMapper objectMapper
    ) {
        this(privateKeyPath, issuer, audience, keyId, lifetimeSeconds, objectMapper, Clock.systemUTC(), null);
    }

    InternalJwtSigner(
            String privateKeyPath,
            String issuer,
            String audience,
            String keyId,
            long lifetimeSeconds,
            ObjectMapper objectMapper,
            Clock clock,
            PrivateKey configuredPrivateKey
    ) {
        if (lifetimeSeconds < 1 || lifetimeSeconds > 300) {
            throw new IllegalArgumentException("Internal token lifetime must be between 1 and 300 seconds.");
        }
        this.privateKeyPath = privateKeyPath == null ? "" : privateKeyPath;
        this.issuer = issuer;
        this.audience = audience;
        this.keyId = keyId;
        this.lifetimeSeconds = lifetimeSeconds;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.configuredPrivateKey = configuredPrivateKey;
    }

    public String tokenForCurrentRequest(String operationScope) {
        Authentication authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new IllegalStateException("A verified user or legacy admin session is required for AI service calls.");
        }

        String subject = authentication.getName();
        String userIssuer = "nexaops:legacy";
        if (authentication.getPrincipal() instanceof Jwt jwt) {
            subject = jwt.getSubject();
            userIssuer = jwt.getIssuer() == null ? "" : jwt.getIssuer().toString();
        } else if (authentication.getPrincipal() instanceof com.nexaops.backend.auth.LocalPrincipal local) {
            subject = local.username();
            userIssuer = com.nexaops.backend.auth.LocalPrincipal.ISSUER;
        } else if (authentication.getPrincipal() instanceof com.nexaops.backend.security.SystemPrincipal system) {
            subject = system.getName();
            userIssuer = com.nexaops.backend.security.SystemPrincipal.ISSUER;
        }
        if (subject == null || subject.isBlank() || userIssuer.isBlank()) {
            throw new IllegalStateException("The authenticated identity is incomplete.");
        }

        List<String> roles = new ArrayList<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String value = authority.getAuthority();
            if ("ROLE_MEMBER".equals(value)) roles.add("MEMBER");
            if ("ROLE_ADMIN".equals(value)) roles.add("ADMIN");
        }
        return sign(subject, userIssuer, roles, operationScope);
    }

    String sign(String subject, String userIssuer, List<String> roles, String operationScope) {
        if (operationScope == null || !operationScope.matches("[a-z]+:[a-z]+")) {
            throw new IllegalArgumentException("An explicit internal operation scope is required.");
        }
        PrivateKey signingKey = configuredPrivateKey == null ? loadPrivateKey() : configuredPrivateKey;
        Instant now = clock.instant();
        Map<String, Object> header = Map.of("alg", "RS256", "typ", "JWT", "kid", keyId);
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", issuer);
        claims.put("aud", audience);
        claims.put("sub", subject);
        claims.put("user_issuer", userIssuer);
        claims.put("roles", roles);
        claims.put("scope", operationScope);
        claims.put("iat", now.getEpochSecond());
        claims.put("nbf", now.getEpochSecond());
        claims.put("exp", now.plusSeconds(lifetimeSeconds).getEpochSecond());
        claims.put("jti", UUID.randomUUID().toString());

        try {
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            String unsigned = encoder.encodeToString(objectMapper.writeValueAsBytes(header)) + "."
                    + encoder.encodeToString(objectMapper.writeValueAsBytes(claims));
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(signingKey);
            signature.update(unsigned.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            return unsigned + "." + encoder.encodeToString(signature.sign());
        } catch (Exception exception) {
            throw new IllegalStateException("The internal AI service token could not be signed.");
        }
    }

    private PrivateKey loadPrivateKey() {
        if (privateKeyPath.isBlank()) {
            throw new IllegalStateException("AI_INTERNAL_JWT_PRIVATE_KEY_PATH is not configured.");
        }
        try {
            String pem = Files.readString(Path.of(privateKeyPath));
            String encoded = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");
            byte[] keyBytes = Base64.getDecoder().decode(encoded);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
        } catch (Exception exception) {
            throw new IllegalStateException("The configured internal signing key could not be loaded.");
        }
    }
}
