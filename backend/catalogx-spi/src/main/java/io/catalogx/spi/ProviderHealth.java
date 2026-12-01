package io.catalogx.spi;

import java.time.Instant;

public record ProviderHealth(State state, String message, Instant checkedAt) {
    public enum State {
        DISABLED,
        AVAILABLE,
        UNREACHABLE
    }
}
