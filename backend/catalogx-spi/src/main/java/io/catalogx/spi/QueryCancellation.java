package io.catalogx.spi;

public final class QueryCancellation {
    private boolean cancelled;
    private Runnable action = () -> {};

    public synchronized void attach(Runnable action) {
        this.action = action;
        if (cancelled) action.run();
    }

    public synchronized void cancel() {
        cancelled = true;
        action.run();
    }

    public synchronized boolean cancelled() {
        return cancelled;
    }
}
