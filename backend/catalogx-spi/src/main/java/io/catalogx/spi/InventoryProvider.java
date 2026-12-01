package io.catalogx.spi;

import java.time.Duration;
import java.util.function.Consumer;

/**
 * Full inventory stream, not a fabricated cursor over a truncated response. Completion means EOF
 * and a valid protocol envelope.
 */
public interface InventoryProvider extends Provider {
    long identifiers(
            String metalake,
            String catalog,
            String schema,
            String kind,
            long maxEntries,
            Duration timeout,
            Consumer<String> consumer);
}
