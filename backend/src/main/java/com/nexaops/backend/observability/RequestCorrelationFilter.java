package com.nexaops.backend.observability;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs before Spring Security: assigns every request an ID (reusing a safe caller-supplied X-Request-Id), puts it
 * in the logging context, returns it in the response header and writes one access-log line per API request with
 * method, path, status and duration. Query strings, headers and bodies are never logged.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestCorrelationFilter extends OncePerRequestFilter {

    private static final Logger accessLog = LoggerFactory.getLogger("nexaops.access");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = RequestCorrelation.acceptOrCreate(request.getHeader(RequestCorrelation.HEADER));
        long started = System.nanoTime();
        MDC.put(RequestCorrelation.MDC_KEY, requestId);
        response.setHeader(RequestCorrelation.HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            String path = request.getRequestURI();
            if (path != null && path.startsWith("/api/")) {
                long durationMs = (System.nanoTime() - started) / 1_000_000;
                MDC.put("http.method", request.getMethod());
                MDC.put("url.path", path);
                MDC.put("http.status", Integer.toString(response.getStatus()));
                MDC.put("durationMs", Long.toString(durationMs));
                accessLog.info("{} {} -> {} in {} ms", request.getMethod(), path, response.getStatus(), durationMs);
                MDC.remove("http.method");
                MDC.remove("url.path");
                MDC.remove("http.status");
                MDC.remove("durationMs");
            }
            MDC.remove(RequestCorrelation.MDC_KEY);
        }
    }
}
