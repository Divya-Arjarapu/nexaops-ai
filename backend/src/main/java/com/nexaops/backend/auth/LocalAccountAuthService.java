package com.nexaops.backend.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Service;

/**
 * Demo accounts for the public portfolio deployment. They exist so that reviewers who are not members of the
 * company's Microsoft Entra tenant can try the MEMBER and ADMIN experiences. They are disabled by default,
 * require explicitly configured passwords (minimum 12 characters), use opaque random session tokens, and
 * throttle repeated failed sign-ins.
 */
@Service
public class LocalAccountAuthService {

    private static final Logger log = LoggerFactory.getLogger(LocalAccountAuthService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final int MAX_FAILURES = 5;
    private static final Duration FAILURE_WINDOW = Duration.ofMinutes(15);
    private static final int MAX_SESSIONS = 5_000;

    private final boolean enabled;
    private final Map<String, Account> accounts;
    private final Duration sessionLifetime;
    private final Clock clock;
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

    record Account(String username, String password, String role, String displayName) {
    }

    public record Session(String token, LocalPrincipal principal, Instant expiresAt) {
    }

    @Autowired
    public LocalAccountAuthService(
            @Value("${nexaops.demo.enabled:false}") boolean enabled,
            @Value("${nexaops.demo.member.username:demo.member}") String memberUsername,
            @Value("${nexaops.demo.member.password:}") String memberPassword,
            @Value("${nexaops.demo.admin.username:demo.admin}") String adminUsername,
            @Value("${nexaops.demo.admin.password:}") String adminPassword,
            @Value("${nexaops.demo.session-hours:8}") long sessionHours
    ) {
        this(enabled, memberUsername, memberPassword, adminUsername, adminPassword,
                Duration.ofHours(Math.max(1, Math.min(sessionHours, 24))), Clock.systemUTC());
    }

    LocalAccountAuthService(
            boolean enabled,
            String memberUsername,
            String memberPassword,
            String adminUsername,
            String adminPassword,
            Duration sessionLifetime,
            Clock clock
    ) {
        this.enabled = enabled;
        this.sessionLifetime = sessionLifetime;
        this.clock = clock;
        Map<String, Account> configured = new LinkedHashMap<>();
        register(configured, memberUsername, memberPassword, "MEMBER", "Demo Member");
        register(configured, adminUsername, adminPassword, "ADMIN", "Demo Admin");
        this.accounts = Map.copyOf(configured);
        if (enabled && accounts.isEmpty()) {
            log.warn("Demo sign-in is enabled but no demo account has a password of at least {} characters.",
                    MIN_PASSWORD_LENGTH);
        }
    }

    private static void register(Map<String, Account> target, String username, String password,
                                 String role, String displayName) {
        if (username == null || username.isBlank() || password == null) return;
        if (password.length() < MIN_PASSWORD_LENGTH) {
            if (!password.isEmpty()) {
                log.warn("Ignoring demo account '{}': password shorter than {} characters.", username,
                        MIN_PASSWORD_LENGTH);
            }
            return;
        }
        String key = username.trim().toLowerCase(Locale.ROOT);
        target.put(key, new Account(username.trim(), password, role, displayName));
    }

    public boolean isEnabled() {
        return enabled && !accounts.isEmpty();
    }

    public Session login(String username, String password) {
        if (!isEnabled()) {
            throw new LocalAuthException(HttpStatus.NOT_FOUND, "Demo sign-in is not available on this deployment.");
        }
        String key = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty() || key.length() > 128 || password == null || password.length() > 256) {
            throw new LocalAuthException(HttpStatus.UNAUTHORIZED, "The username or password is incorrect.");
        }
        Instant now = clock.instant();
        if (recentFailures(key, now) >= MAX_FAILURES) {
            throw new LocalAuthException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many failed sign-in attempts. Wait a few minutes and try again.");
        }
        Account account = accounts.get(key);
        // Compare against a constant when the account is unknown so response timing does not reveal usernames.
        String expected = account == null ? "unknown-account-placeholder-value" : account.password();
        if (!constantTimeEquals(expected, password) || account == null) {
            if (failures.size() > 10_000) failures.clear();
            Deque<Instant> attempts = failures.computeIfAbsent(key, ignored -> new ArrayDeque<>());
            synchronized (attempts) {
                attempts.addLast(now);
            }
            throw new LocalAuthException(HttpStatus.UNAUTHORIZED, "The username or password is incorrect.");
        }
        failures.remove(key);
        purgeExpiredSessions(now);
        if (sessions.size() >= MAX_SESSIONS) {
            throw new LocalAuthException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Demo sign-in is temporarily unavailable. Please try again later.");
        }
        byte[] tokenBytes = new byte[32];
        RANDOM.nextBytes(tokenBytes);
        String token = "demo_" + Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        LocalPrincipal principal = new LocalPrincipal(account.username(), account.displayName(), account.role());
        Session session = new Session(token, principal, now.plus(sessionLifetime));
        sessions.put(token, session);
        return session;
    }

    public Optional<Authentication> authenticate(String token) {
        if (!isEnabled() || token == null || !token.startsWith("demo_")) return Optional.empty();
        Session session = sessions.get(token);
        if (session == null) return Optional.empty();
        if (!clock.instant().isBefore(session.expiresAt())) {
            sessions.remove(token, session);
            return Optional.empty();
        }
        LocalPrincipal principal = session.principal();
        return Optional.of(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.role()))));
    }

    public void logout(String token) {
        if (token != null) sessions.remove(token);
    }

    private int recentFailures(String key, Instant now) {
        Deque<Instant> attempts = failures.get(key);
        if (attempts == null) return 0;
        synchronized (attempts) {
            Instant cutoff = now.minus(FAILURE_WINDOW);
            while (!attempts.isEmpty() && attempts.peekFirst().isBefore(cutoff)) attempts.pollFirst();
            return attempts.size();
        }
    }

    private void purgeExpiredSessions(Instant now) {
        sessions.values().removeIf(session -> !now.isBefore(session.expiresAt()));
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
    }
}
