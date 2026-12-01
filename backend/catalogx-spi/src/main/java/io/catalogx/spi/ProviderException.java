package io.catalogx.spi;

/** Safe public integration failure; messages must not contain endpoints or credentials. */
public final class ProviderException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ProviderException(String message) {
        super(message);
    }
}
