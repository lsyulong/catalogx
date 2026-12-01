package io.catalogx.server.security;

import io.catalogx.core.DomainException;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

/** Single-node bounded login limiter; reverse proxies must also limit traffic in production. */
public final class LoginThrottle {
    private final Map<String, Window> windows = new HashMap<>();
    private final Clock clock;
    private final int limit;
    private final io.catalogx.core.identity.EnterpriseIdentityRepository shared;

    public LoginThrottle(Clock clock, int limit) {
        this(clock, limit, null);
    }

    public LoginThrottle(
            Clock clock, int limit, io.catalogx.core.identity.EnterpriseIdentityRepository shared) {
        this.clock = clock;
        this.limit = limit;
        this.shared = shared;
    }

    public synchronized void acquire(String clientAddress) {
        long now = clock.millis();
        if (shared != null) {
            if (!shared.throttle(OidcLoginService.hash(clientAddress), now / 60000 * 60, limit))
                throw rejected();
            return;
        }
        Window bucket = windows.get(clientAddress);
        if (bucket == null || now - bucket.started >= 60000) {
            windows.values().removeIf(w -> now - w.started >= 60000);
            if (windows.size() >= 4096) throw rejected();
            bucket = new Window(now);
            windows.put(clientAddress, bucket);
        }
        if (++bucket.attempts > limit) throw rejected();
    }

    private static DomainException rejected() {
        return new DomainException(429, "LOGIN_RATE_LIMITED", "登录尝试过于频繁，请稍后重试");
    }

    private static final class Window {
        private final long started;
        private int attempts;

        private Window(long started) {
            this.started = started;
        }
    }
}
