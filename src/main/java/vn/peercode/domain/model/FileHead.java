package vn.peercode.domain.model;

import java.util.Objects;

/** Authoritative or locally applied version of one path. A deleted path has no content hash. */
public record FileHead(FileRevision revision, boolean exists, ContentHash contentHash) {
    public FileHead {
        Objects.requireNonNull(revision, "revision must not be null");
        if (exists && contentHash == null) {
            throw new IllegalArgumentException("An existing file head requires a content hash.");
        }
        if (!exists && contentHash != null) {
            throw new IllegalArgumentException("A tombstone must not carry a content hash.");
        }
    }
}
