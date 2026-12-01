package io.catalogx.server.security;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.time.Clock;

class ClientAddressTest {
    @Test
    void directClientsCannotSpoofForwardedAddresses() {
        assertEquals("203.0.113.1", new ClientAddress("").resolve("203.0.113.1", "198.51.100.1"));
        assertEquals(
                "203.0.113.1",
                new ClientAddress("172.29.84.0/24").resolve("203.0.113.1", "198.51.100.1"));
    }

    @Test
    void proxyClientsHaveIndependentLimits() {
        var resolver = new ClientAddress("172.29.84.0/24,::1/128");
        var throttle = new LoginThrottle(Clock.systemUTC(), 1);
        throttle.acquire(resolver.resolve("172.29.84.4", "198.51.100.1"));
        throttle.acquire(resolver.resolve("172.29.84.4", "198.51.100.2"));
        assertThrows(
                RuntimeException.class,
                () -> throttle.acquire(resolver.resolve("172.29.84.4", "198.51.100.1")));
        assertEquals("2001:db8:0:0:0:0:0:1", resolver.resolve("::1", "2001:db8::1"));
    }

    @Test
    void invalidHeadersFallBackToPeerWithoutDnsLookups() {
        var resolver = new ClientAddress("172.29.84.0/24");
        for (String invalid :
                new String[] {"example.com", "198.51.100.1,198.51.100.2", "999.1.1.1", ""})
            assertEquals("172.29.84.4", resolver.resolve("172.29.84.4", invalid));
    }
}
