package io.catalogx.server.security;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.DomainException;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

class LoginThrottleTest {
    @Test
    void clientsAreIndependentAndExpiredWindowsRecover() {
        AtomicLong millis = new AtomicLong();
        Clock clock =
                new Clock() {
                    @Override
                    public ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    @Override
                    public Clock withZone(ZoneId zone) {
                        return this;
                    }

                    @Override
                    public Instant instant() {
                        return Instant.ofEpochMilli(millis.get());
                    }
                };
        var throttle = new LoginThrottle(clock, 2);
        throttle.acquire("one");
        throttle.acquire("one");
        assertEquals(
                429, assertThrows(DomainException.class, () -> throttle.acquire("one")).status());
        assertDoesNotThrow(() -> throttle.acquire("two"));
        millis.set(60001);
        assertDoesNotThrow(() -> throttle.acquire("one"));
    }
}
