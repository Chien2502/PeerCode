package vn.peercode.domain.model;

/** Monotonically increasing revision for one project-relative path. */
public record FileRevision(long value) implements Comparable<FileRevision> {
    public FileRevision {
        if (value < 0) {
            throw new IllegalArgumentException("File revision cannot be negative.");
        }
    }

    public FileRevision next() {
        return new FileRevision(Math.addExact(value, 1));
    }

    @Override
    public int compareTo(FileRevision other) {
        return Long.compare(value, other.value);
    }
}
