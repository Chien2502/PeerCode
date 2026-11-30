package vn.peercode.domain.model;

import java.util.Locale;
import java.util.Objects;

/** SHA-256 hexadecimal digest of raw file bytes. */
public record ContentHash(String value) {
    private static final String SHA_256_PATTERN = "[0-9a-f]{64}";

    public ContentHash {
        Objects.requireNonNull(value, "value must not be null");
        value = value.toLowerCase(Locale.ROOT);
        if (!value.matches(SHA_256_PATTERN)) {
            throw new IllegalArgumentException("A content hash must be a 64-character lowercase SHA-256 hex digest.");
        }
    }
}
