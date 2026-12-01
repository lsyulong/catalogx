package io.catalogx.spi;

/** A safe integration error; an uncertain mutation must be reconciled, not blindly retried. */
public final class ProviderCallException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final int status;
    private final boolean uncertain;

    public ProviderCallException(int status, boolean uncertain, String message) {
        super(message);
        this.status = status;
        this.uncertain = uncertain;
    }

    public int status() {
        return status;
    }

    public boolean uncertain() {
        return uncertain;
    }
}
