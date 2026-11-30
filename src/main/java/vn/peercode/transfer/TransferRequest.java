package vn.peercode.transfer;

import java.util.Objects;
import vn.peercode.domain.model.ContentHash;
import vn.peercode.storage.LocalBlobStore;

/** Immutable request for one content-addressed blob. */
public record TransferRequest(ContentHash hash, long size) {
    public TransferRequest {
        Objects.requireNonNull(hash, "hash must not be null");
        if (size < 0 || size > LocalBlobStore.MAX_BLOB_SIZE) {
            throw new IllegalArgumentException("Blob size is outside the local transfer limit.");
        }
    }
}
