package com.nexaops.backend.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RateLimitFilterTest {

    @Test
    void classifiesOnlyExpensiveOrAbusableEndpoints() {
        assertEquals("upload", RateLimitFilter.bucket(new MockHttpServletRequest("POST", "/api/documents")));
        assertEquals("ai", RateLimitFilter.bucket(new MockHttpServletRequest("POST", "/api/rag/answer")));
        assertEquals("ai", RateLimitFilter.bucket(new MockHttpServletRequest("POST", "/api/retrieval/search")));
        assertEquals("login", RateLimitFilter.bucket(new MockHttpServletRequest("POST", "/api/auth/demo/login")));
        assertNull(RateLimitFilter.bucket(new MockHttpServletRequest("GET", "/api/documents/123")));
        assertNull(RateLimitFilter.bucket(new MockHttpServletRequest("GET", "/api/health")));
    }

    @Test
    void returns429AfterTheLimitWithinOneMinuteWindow() throws Exception {
        Clock fixed = Clock.fixed(Instant.parse("2026-12-03T10:00:30Z"), ZoneOffset.UTC);
        RateLimitFilter filter = new RateLimitFilter(true, 2, 30, 10, fixed);
        for (int i = 0; i < 2; i++) {
            MockHttpServletResponse ok = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest("POST", "/api/documents"), ok, new MockFilterChain());
            assertEquals(200, ok.getStatus());
        }
        MockHttpServletResponse limited = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("POST", "/api/documents"), limited, new MockFilterChain());
        assertEquals(429, limited.getStatus());
        assertEquals("60", limited.getHeader("Retry-After"));
    }

    @Test
    void disabledFilterNeverBlocks() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(false, 0, 0, 0, Clock.systemUTC());
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("POST", "/api/rag/answer"), response, new MockFilterChain());
        assertEquals(200, response.getStatus());
    }
}
