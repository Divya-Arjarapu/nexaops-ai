package com.nexaops.backend.auth;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.nexaops.backend.audit.AuditService;
import com.nexaops.backend.security.AuthenticatedUserRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authentication helpers for the SPA: which sign-in options exist, demo-account sign-in/out, and the server's
 * view of the current user (roles are always derived from the verified token or session, never from the client).
 */
@RestController
public class AuthController {

    public record AuthOptions(boolean demoEnabled, boolean entraConfigured) {
    }

    public record DemoLoginRequest(String username, String password) {
    }

    public record DemoLoginResponse(String token, Instant expiresAt, String username, String displayName,
                                    List<String> roles) {
    }

    public record CurrentUser(String displayName, String authMethod, List<String> roles) {
    }

    public record AuthErrorResponse(String message) {
    }

    private final LocalAccountAuthService localAccounts;
    private final ObjectProvider<AuditService> audit;
    private final boolean entraConfigured;

    public AuthController(
            LocalAccountAuthService localAccounts,
            ObjectProvider<AuditService> audit,
            @Value("${nexaops.security.issuer-uri:}") String issuer,
            @Value("${nexaops.security.audience:}") String audience
    ) {
        this.localAccounts = localAccounts;
        this.audit = audit;
        this.entraConfigured = !issuer.isBlank() && !audience.isBlank();
    }

    @GetMapping("/api/auth/options")
    public AuthOptions options() {
        return new AuthOptions(localAccounts.isEnabled(), entraConfigured);
    }

    @PostMapping(value = "/api/auth/demo/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<DemoLoginResponse> login(@RequestBody DemoLoginRequest request) {
        String attempted = request == null || request.username() == null ? "" : request.username().trim();
        try {
            LocalAccountAuthService.Session session = localAccounts.login(
                    request == null ? null : request.username(), request == null ? null : request.password());
            LocalPrincipal principal = session.principal();
            record(new AuditService.Actor(null, principal.displayName() + " (" + principal.username() + ")",
                    principal.role()), "DEMO_SIGN_IN", AuditService.Outcome.SUCCESS, Map.of("method", "demo"));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new DemoLoginResponse(
                    session.token(), session.expiresAt(), principal.username(), principal.displayName(),
                    List.of(principal.role())));
        } catch (LocalAuthException exception) {
            record(AuditService.Actor.anonymous(), "DEMO_SIGN_IN", AuditService.Outcome.FAILURE,
                    Map.of("username", attempted.length() > 64 ? attempted.substring(0, 64) : attempted,
                            "status", exception.status().value()));
            throw exception;
        }
    }

    @PostMapping("/api/auth/demo/logout")
    public ResponseEntity<Void> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        if (authorization != null && authorization.startsWith("Bearer ")) {
            localAccounts.logout(authorization.substring("Bearer ".length()).trim());
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/me")
    public ResponseEntity<CurrentUser> me(Authentication authentication) {
        List<String> roles = new ArrayList<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String value = authority.getAuthority();
            if ("ROLE_MEMBER".equals(value)) roles.add("MEMBER");
            if ("ROLE_ADMIN".equals(value)) roles.add("ADMIN");
        }
        Object principal = authentication.getPrincipal();
        String displayName;
        String method;
        if (principal instanceof Jwt jwt) {
            String name = AuthenticatedUserRegistry.displayName(jwt);
            displayName = name == null ? "Microsoft Entra user" : name;
            method = "ENTRA";
        } else if (principal instanceof LocalPrincipal local) {
            displayName = local.displayName();
            method = "DEMO";
        } else {
            displayName = authentication.getName();
            method = "LEGACY";
        }
        AuditService auditService = audit.getIfAvailable();
        if (auditService != null) {
            auditService.record("SESSION_START", "USER", null, AuditService.Outcome.SUCCESS,
                    Map.of("method", method, "roles", String.join(",", roles)));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new CurrentUser(displayName, method, List.copyOf(roles)));
    }

    @ExceptionHandler(LocalAuthException.class)
    public ResponseEntity<AuthErrorResponse> handle(LocalAuthException exception) {
        return ResponseEntity.status(exception.status()).cacheControl(CacheControl.noStore())
                .body(new AuthErrorResponse(exception.getMessage()));
    }

    private void record(AuditService.Actor actor, String action, AuditService.Outcome outcome, Map<String, ?> metadata) {
        AuditService auditService = audit.getIfAvailable();
        if (auditService != null) auditService.recordAs(actor, action, "USER", null, outcome, metadata);
    }
}
