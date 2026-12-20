package ge.kadri.tv;

/** Elapsed-realtime deadlines for a single stall, including user-requested extra time. */
final class BufferingWatchdog {
    static final long WAIT_MS = 30_000;
    static final long EXTRA_WAIT_MS = 60_000;
    private static final long RETRY_MS = 5_000;
    private long deadline = -1, retryAt = -1;
    private boolean offered, extended;

    boolean shouldOffer(long now, boolean buffering, boolean wantsPlayback) {
        if (!buffering || !wantsPlayback) { reset(); return false; }
        if (deadline < 0) deadline = now + WAIT_MS;
        if (!offered && now >= deadline) { offered = true; return true; }
        return false;
    }

    void waitLonger(long now) {
        deadline = now + EXTRA_WAIT_MS;
        offered = false;
        extended = true;
        retryAt = -1;
    }

    // Only retry a failed request during the extra minute. Never restart a live load.
    boolean scheduleRetry(long now) {
        if (!extended || now >= deadline) return false;
        retryAt = now + RETRY_MS;
        return true;
    }

    boolean retryPending() { return retryAt >= 0; }

    boolean shouldRetry(long now) {
        if (!retryPending() || now < retryAt || now >= deadline) return false;
        retryAt = -1;
        return true;
    }

    void reset() {
        deadline = retryAt = -1;
        offered = extended = false;
    }
}
