package vn.peercode.transfer;

import java.time.Duration;
import java.util.Objects;
import vn.peercode.storage.StoredBlob;

/** Result and locally useful metrics of one verified transfer. */
public record TransferReceipt(StoredBlob blob, int attempts, Duration elapsed) {
    public TransferReceipt {
        Objects.requireNonNull(blob, "blob must not be null");
        if (attempts < 1 || elapsed.isNegative()) {
            throw new IllegalArgumentException("Transfer receipt has invalid metrics.");
        }
    }
}
