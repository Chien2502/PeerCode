package vn.peercode.workspace;

import java.util.Objects;
import vn.peercode.domain.model.ContentHash;
import vn.peercode.domain.model.RelativeProjectPath;

/** One regular file included in a deterministic baseline manifest. */
public record ManifestEntry(RelativeProjectPath path, long size, ContentHash contentHash) {
    public ManifestEntry {
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(contentHash, "contentHash must not be null");
        if (size < 0) {
            throw new IllegalArgumentException("Manifest entry size cannot be negative.");
        }
    }
}
