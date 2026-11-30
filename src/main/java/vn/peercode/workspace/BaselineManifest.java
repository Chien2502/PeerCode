package vn.peercode.workspace;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import vn.peercode.domain.model.ContentHash;

/** Sorted, byte-stable description of the shareable regular files at session creation/join. */
public record BaselineManifest(List<ManifestEntry> entries, ContentHash digest) {
    public BaselineManifest {
        Objects.requireNonNull(entries, "entries must not be null");
        entries = List.copyOf(entries);
        List<ManifestEntry> sorted = entries.stream().sorted(Comparator.comparing(ManifestEntry::path)).toList();
        if (!entries.equals(sorted)) {
            throw new IllegalArgumentException("Manifest entries must be sorted by portable path.");
        }
        if (entries.stream().map(ManifestEntry::path).distinct().count() != entries.size()) {
            throw new IllegalArgumentException("Manifest cannot contain the same path twice.");
        }
        ContentHash calculated = calculateDigest(entries);
        if (!calculated.equals(digest)) {
            throw new IllegalArgumentException("Manifest digest does not match its entries.");
        }
    }

    public static BaselineManifest fromUnsorted(List<ManifestEntry> unsortedEntries) {
        List<ManifestEntry> sorted = new ArrayList<>(unsortedEntries);
        sorted.sort(Comparator.comparing(ManifestEntry::path));
        return new BaselineManifest(sorted, calculateDigest(sorted));
    }

    private static ContentHash calculateDigest(List<ManifestEntry> entries) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Java runtime does not provide SHA-256.", exception);
        }
        for (ManifestEntry entry : entries) {
            updateField(digest, entry.path().value());
            updateField(digest, Long.toString(entry.size()));
            updateField(digest, entry.contentHash().value());
        }
        return new ContentHash(HexFormat.of().formatHex(digest.digest()));
    }

    private static void updateField(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update((byte) (bytes.length >>> 24));
        digest.update((byte) (bytes.length >>> 16));
        digest.update((byte) (bytes.length >>> 8));
        digest.update((byte) bytes.length);
        digest.update(bytes);
    }
}
