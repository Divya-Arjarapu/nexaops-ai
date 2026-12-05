package com.nexaops.backend.security;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.nexaops.backend.admin.AdminAuthService;
import com.nexaops.backend.audit.AuditService;
import com.nexaops.backend.auth.LocalAccountAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableWebSecurity
public class EntraSecurityConfiguration implements WebMvcConfigurer {

    private final List<String> allowedOrigins;

    public EntraSecurityConfiguration(
            @Value("${nexaops.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
            List<String> allowedOrigins
    ) {
        this.allowedOrigins = allowedOrigins;
    }

    @Bean
    JwtDecoder entraJwtDecoder(
            @Value("${nexaops.security.issuer-uri:}") String issuer,
            @Value("${nexaops.security.audience:}") String audience
    ) {
        if (issuer.isBlank() || audience.isBlank()) {
            // No Entra configuration means no bearer JWT can be valid here. BadJwtException maps to a 401
            // (invalid token); a plain JwtException would surface as a 500 authentication-service error.
            return token -> {
                throw new BadJwtException("Microsoft Entra token validation is not configured.");
            };
        }

        // ENTRA_API_AUDIENCE may list several accepted values, e.g. "<api-client-id>,api://<api-client-id>",
        // because v2 access tokens carry the client ID while v1 tokens carry the Application ID URI.
        List<String> acceptedAudiences = Arrays.stream(audience.split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).toList();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).build();
        OAuth2TokenValidator<Jwt> audienceValidator = jwt -> jwt.getAudience() != null
                && jwt.getAudience().stream().anyMatch(acceptedAudiences::contains)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Token audience is invalid.", null));
        OAuth2TokenValidator<Jwt> subjectValidator = jwt -> jwt.getSubject() != null && !jwt.getSubject().isBlank()
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Token subject is missing.", null));
        decoder.setJwtValidator(new org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer), audienceValidator, subjectValidator
        ));
        return decoder;
    }

    @Bean
    SecurityFilterChain applicationSecurity(
            HttpSecurity http,
            JwtDecoder entraJwtDecoder,
            AdminAuthService legacyAdminAuthService,
            ObjectProvider<LocalAccountAuthService> localAccounts,
            ObjectProvider<AuditService> audit
    ) throws Exception {
        JwtAuthenticationProvider jwtProvider = new JwtAuthenticationProvider(entraJwtDecoder);
        jwtProvider.setJwtAuthenticationConverter(new EntraJwtAuthenticationConverter());
        AuthenticationManager jwtManager = jwtProvider::authenticate;
        BearerTokenResolver bearerTokenResolver = new DefaultBearerTokenResolver();
        AuthenticationEntryPoint entryPoint = auditingEntryPoint(audit, bearerTokenResolver);
        AccessDeniedHandler deniedHandler = auditingAccessDeniedHandler(audit);

        http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .referrerPolicy(referrer -> referrer.policy(
                                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter
                                        .ReferrerPolicy.NO_REFERRER)))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/api/health", "/api/admin/login", "/api/auth/options", "/api/auth/demo/login")
                        .permitAll()
                        .requestMatchers("/api/me", "/api/auth/demo/logout").authenticated()
                        .requestMatchers("/api/admin/**", "/api/ai/health").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/documents/*/embeddings").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/documents", "/api/documents/")
                        .hasAnyRole("MEMBER", "ADMIN")
                        .requestMatchers("/api/documents/**", "/api/retrieval/**", "/api/rag/**")
                        .hasAnyRole("MEMBER", "ADMIN")
                        .anyRequest().denyAll()
                )
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .bearerTokenResolver(bearerTokenResolver)
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler)
                        .authenticationManagerResolver(request -> {
                            String token = bearerTokenResolver.resolve(request);
                            if (legacyAdminAuthService.isValid(token)) {
                                return (AuthenticationManager) ignored ->
                                        new UsernamePasswordAuthenticationToken(
                                                "legacy-admin",
                                                token,
                                                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
                                        );
                            }
                            LocalAccountAuthService demo = localAccounts.getIfAvailable();
                            Optional<Authentication> demoSession = demo == null ? Optional.empty() : demo.authenticate(token);
                            if (demoSession.isPresent()) {
                                Authentication authenticated = demoSession.get();
                                return (AuthenticationManager) ignored -> authenticated;
                            }
                            return jwtManager;
                        })
                );
        return http.build();
    }

    /** 401 responses keep the standard Bearer challenge; failed token presentations are audited. */
    private static AuthenticationEntryPoint auditingEntryPoint(ObjectProvider<AuditService> audit,
                                                               BearerTokenResolver resolver) {
        BearerTokenAuthenticationEntryPoint delegate = new BearerTokenAuthenticationEntryPoint();
        return (request, response, exception) -> {
            AuditService auditService = audit.getIfAvailable();
            if (auditService != null && hasBearerToken(request, resolver)) {
                auditService.recordAs(AuditService.Actor.anonymous(), "AUTHENTICATION_FAILED", "API",
                        request.getRequestURI(), AuditService.Outcome.DENIED,
                        Map.of("method", request.getMethod(), "reason", safeReason(exception)));
            }
            delegate.commence(request, response, exception);
        };
    }

    private static AccessDeniedHandler auditingAccessDeniedHandler(ObjectProvider<AuditService> audit) {
        BearerTokenAccessDeniedHandler delegate = new BearerTokenAccessDeniedHandler();
        return (request, response, exception) -> {
            AuditService auditService = audit.getIfAvailable();
            if (auditService != null) {
                auditService.record("AUTHORIZATION_DENIED", "API", request.getRequestURI(),
                        AuditService.Outcome.DENIED, Map.of("method", request.getMethod()));
            }
            delegate.handle(request, response, exception);
        };
    }

    private static boolean hasBearerToken(HttpServletRequest request, BearerTokenResolver resolver) {
        try {
            String token = resolver.resolve(request);
            return token != null && !token.isBlank();
        } catch (RuntimeException malformed) {
            return true;
        }
    }

    private static String safeReason(AuthenticationException exception) {
        String name = exception.getClass().getSimpleName();
        return name.length() > 80 ? name.substring(0, 80) : name;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins.toArray(String[]::new))
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "Accept", "X-Request-Id")
                .exposedHeaders("X-Request-Id", "Retry-After")
                .allowCredentials(false)
                .maxAge(3600);
    }
}
