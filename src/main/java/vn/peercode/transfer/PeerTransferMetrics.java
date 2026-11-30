package vn.peercode.transfer;

import java.util.concurrent.atomic.AtomicLong;

/** Thread-safe, in-memory counters for one remote endpoint. */
public final class PeerTransferMetrics {
    private final AtomicLong receivedBytes = new AtomicLong();
    private final AtomicLong completedTransfers = new AtomicLong();
    private final AtomicLong failedTransfers = new AtomicLong();

    void completed(long bytes) {
        receivedBytes.addAndGet(bytes);
        completedTransfers.incrementAndGet();
    }

    void failed() {
        failedTransfers.incrementAndGet();
    }

    public long receivedBytes() {
        return receivedBytes.get();
    }

    public long completedTransfers() {
        return completedTransfers.get();
    }

    public long failedTransfers() {
        return failedTransfers.get();
    }
}
