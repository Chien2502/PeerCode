package vn.peercode.storage;

import java.nio.file.Path;
import java.util.Objects;
import vn.peercode.domain.model.ContentHash;

/** Immutable blob that has been fully written and verified in local storage. */
public record StoredBlob(ContentHash hash, long size, Path location) {
    public StoredBlob {
        Objects.requireNonNull(hash, "hash must not be null");
        Objects.requireNonNull(location, "location must not be null");
        if (size < 0) {
            throw new IllegalArgumentException("Blob size cannot be negative.");
        }
    }
}
