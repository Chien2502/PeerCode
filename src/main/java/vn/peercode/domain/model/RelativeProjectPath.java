package vn.peercode.domain.model;

import java.util.List;
import java.util.Objects;
import java.util.Locale;
import java.util.Set;

/** Portable path used by the protocol; it is always relative and uses '/' separators. */
public record RelativeProjectPath(String value) implements Comparable<RelativeProjectPath> {
    private static final Set<String> WINDOWS_RESERVED_NAMES = Set.of(
            "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    public RelativeProjectPath {
        Objects.requireNonNull(value, "value must not be null");
        if (!java.text.Normalizer.isNormalized(value,java.text.Normalizer.Form.NFC) || value.length() > 1024 || value.isBlank() || value.startsWith("/") || value.startsWith("\\") || value.contains("\\")
                || value.contains("\u0000") || value.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException("Path must be a non-empty portable relative path.");
        }
        List<String> segments = List.of(value.split("/", -1));
        if (segments.stream().anyMatch(RelativeProjectPath::invalidSegment)) {
            throw new IllegalArgumentException("Path contains a non-portable segment.");
        }
    }

    private static boolean invalidSegment(String segment) {
        if (segment.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 255 || segment.isEmpty() || segment.equals(".") || segment.equals("..")
                || segment.endsWith(".") || segment.endsWith(" ")
                || segment.chars().anyMatch(character -> character < 32 || "<>:\"|?*".indexOf(character) >= 0)) {
            return true;
        }
        String stem = segment.split("\\.", 2)[0].toUpperCase(Locale.ROOT);
        return WINDOWS_RESERVED_NAMES.contains(stem);
    }

    @Override
    public int compareTo(RelativeProjectPath other) {
        return java.util.Arrays.compareUnsigned(value.getBytes(java.nio.charset.StandardCharsets.UTF_8),other.value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
