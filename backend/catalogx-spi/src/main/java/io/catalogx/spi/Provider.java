package io.catalogx.spi;

/** A long-lived integration owned by the host lifecycle. Never stores per-user sessions. */
public interface Provider extends AutoCloseable {
    ProviderDescriptor descriptor();

    ProviderHealth probe();

    @Override
    default void close() {}
}
