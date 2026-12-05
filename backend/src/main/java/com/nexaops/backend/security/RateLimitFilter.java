package com.nexaops.backend.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Fixed-window, per-identity request limits for the expensive or abusable endpoints: uploads, AI calls and
 * sign-in. Authenticated callers are keyed by identity, anonymous callers by client address. State is held in
 * memory, so limits apply per application instance (documented limitation for multi-instance deployments).
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final boolean enabled;
    private final int uploadsPerMinute;
    private final int aiPerMinute;
    private final int loginsPerMinute;
    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    private record Window(long minute, AtomicInteger count) {
    }

    @Autowired
    public RateLimitFilter(
            @Value("${nexaops.rate-limit.enabled:true}") boolean enabled,
            @Value("${nexaops.rate-limit.uploads-per-minute:20}") int uploadsPerMinute,
            @Value("${nexaops.rate-limit.ai-requests-per-minute:30}") int aiPerMinute,
            @Value("${nexaops.rate-limit.logins-per-minute:10}") int loginsPerMinute
    ) {
        this(enabled, uploadsPerMinute, aiPerMinute, loginsPerMinute, Clock.systemUTC());
    }

    RateLimitFilter(boolean enabled, int uploadsPerMinute, int aiPerMinute, int loginsPerMinute, Clock clock) {
        this.enabled = enabled;
        this.uploadsPerMinute = uploadsPerMinute;
        this.aiPerMinute = aiPerMinute;
        this.loginsPerMinute = loginsPerMinute;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String bucket = enabled ? bucket(request) : null;
        if (bucket == null) {
            chain.doFilter(request, response);
            return;
        }
        int limit = switch (bucket) {
            case "upload" -> uploadsPerMinute;
            case "ai" -> aiPerMinute;
            default -> loginsPerMinute;
        };
        if (!tryAcquire(bucket + "|" + identity(request), limit)) {
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            response.setContentType("application/json");
            response.getOutputStream().write(
                    "{\"message\":\"Too many requests. Please wait a minute and try again.\"}"
                            .getBytes(StandardCharsets.UTF_8));
            return;
        }
        chain.doFilter(request, response);
    }

    static String bucket(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) return null;
        String path = request.getRequestURI();
        if (path == null) return null;
        if (path.equals("/api/documents") || path.equals("/api/documents/")) return "upload";
        if (path.startsWith("/api/rag/") || path.startsWith("/api/retrieval/")) return "ai";
        if (path.equals("/api/auth/demo/login") || path.equals("/api/admin/login")) return "login";
        return null;
    }

    private static String identity(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && !"anonymousUser".equals(authentication.getPrincipal())) {
            return "user:" + authentication.getName();
        }
        return "ip:" + request.getRemoteAddr();
    }

    boolean tryAcquire(String key, int limit) {
        long minute = clock.millis() / 60_000;
        if (windows.size() > 10_000) windows.values().removeIf(window -> window.minute() < minute);
        Window window = windows.compute(key, (ignored, existing) ->
                existing == null || existing.minute() != minute ? new Window(minute, new AtomicInteger()) : existing);
        return window.count().incrementAndGet() <= limit;
    }
}
