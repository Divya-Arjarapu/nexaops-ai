package com.nexaops.backend.security;

import java.util.List;

import com.nexaops.backend.admin.AdminAuthService;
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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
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
            return token -> {
                throw new JwtException("Microsoft Entra token validation is not configured.");
            };
        }

        NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).build();
        OAuth2TokenValidator<Jwt> audienceValidator = jwt -> jwt.getAudience().contains(audience)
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
            AdminAuthService legacyAdminAuthService
    ) throws Exception {
        JwtAuthenticationProvider jwtProvider = new JwtAuthenticationProvider(entraJwtDecoder);
        jwtProvider.setJwtAuthenticationConverter(new EntraJwtAuthenticationConverter());
        AuthenticationManager jwtManager = jwtProvider::authenticate;
        BearerTokenResolver bearerTokenResolver = new DefaultBearerTokenResolver();

        http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/api/health", "/api/admin/login").permitAll()
                        .requestMatchers("/api/admin/logout", "/api/admin/documents/**", "/api/ai/health")
                        .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/documents/*/embeddings").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/documents", "/api/documents/")
                        .hasAnyRole("MEMBER", "ADMIN")
                        .requestMatchers("/api/documents/**", "/api/retrieval/**", "/api/rag/**")
                        .hasAnyRole("MEMBER", "ADMIN")
                        .anyRequest().denyAll()
                )
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .bearerTokenResolver(bearerTokenResolver)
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
                            return jwtManager;
                        })
                );
        return http.build();
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins.toArray(String[]::new))
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "Accept")
                .allowCredentials(false)
                .maxAge(3600);
    }
}
