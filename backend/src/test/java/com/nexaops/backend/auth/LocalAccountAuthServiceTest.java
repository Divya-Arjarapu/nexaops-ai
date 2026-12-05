package com.nexaops.backend.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalAccountAuthServiceTest {

    private static final String MEMBER_PASSWORD = "member-password-123";
    private static final String ADMIN_PASSWORD = "admin-password-456";

    private LocalAccountAuthService service(boolean enabled, Clock clock) {
        return new LocalAccountAuthService(enabled, "demo.member", MEMBER_PASSWORD, "demo.admin", ADMIN_PASSWORD,
                Duration.ofHours(1), clock);
    }

    @Test
    void memberAndAdminSessionsCarryOnlyTheirConfiguredRole() {
        LocalAccountAuthService service = service(true, Clock.systemUTC());
        var member = service.login("Demo.Member", MEMBER_PASSWORD);
        var admin = service.login("demo.admin", ADMIN_PASSWORD);

        Authentication memberAuth = service.authenticate(member.token()).orElseThrow();
        Authentication adminAuth = service.authenticate(admin.token()).orElseThrow();
        assertEquals("ROLE_MEMBER", memberAuth.getAuthorities().iterator().next().getAuthority());
        assertEquals("ROLE_ADMIN", adminAuth.getAuthorities().iterator().next().getAuthority());
        assertEquals("demo.member", memberAuth.getName());
        assertTrue(member.token().startsWith("demo_"));
    }

    @Test
    void wrongPasswordUnknownUserAndDisabledDemoAreRejected() {
        LocalAccountAuthService service = service(true, Clock.systemUTC());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(LocalAuthException.class, () -> service.login("demo.member", "wrong-password-000")).status());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(LocalAuthException.class, () -> service.login("nobody", MEMBER_PASSWORD)).status());

        LocalAccountAuthService disabled = service(false, Clock.systemUTC());
        assertFalse(disabled.isEnabled());
        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(LocalAuthException.class, () -> disabled.login("demo.member", MEMBER_PASSWORD)).status());
        assertTrue(disabled.authenticate("demo_anything").isEmpty());
    }

    @Test
    void shortPasswordsNeverCreateAnAccount() {
        LocalAccountAuthService weak = new LocalAccountAuthService(true, "demo.member", "short", "demo.admin", "",
                Duration.ofHours(1), Clock.systemUTC());
        assertFalse(weak.isEnabled());
    }

    @Test
    void repeatedFailuresAreThrottledAndSessionsExpireAndLogOut() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-03T10:00:00Z"));
        LocalAccountAuthService service = service(true, clock);
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThrows(LocalAuthException.class, () -> service.login("demo.admin", "wrong-password-000"));
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                assertThrows(LocalAuthException.class, () -> service.login("demo.admin", ADMIN_PASSWORD)).status());

        clock.advance(Duration.ofMinutes(16));
        var session = service.login("demo.admin", ADMIN_PASSWORD);
        assertTrue(service.authenticate(session.token()).isPresent());
        service.logout(session.token());
        assertTrue(service.authenticate(session.token()).isEmpty());

        var expiring = service.login("demo.member", MEMBER_PASSWORD);
        clock.advance(Duration.ofHours(2));
        assertTrue(service.authenticate(expiring.token()).isEmpty());
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
