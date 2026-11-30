package vn.peercode.ui;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import vn.peercode.domain.model.RelativeProjectPath;

/** Private, bounded drafts tied to one exact conflict input. */
public final class ConflictDraftStore {
    public static final int MAX_DRAFT_BYTES = 256 * 1024;
    private static final int MAGIC = 0x50434452;
    private static final int VERSION = 1;
    private static final int MAX_DRAFTS = 256;
    private static final long MAX_TOTAL_BYTES = 64L * 1024 * 1024;
    private final Path root;

    public ConflictDraftStore(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        Files.createDirectories(this.root);
        if (Files.isSymbolicLink(this.root) || !this.root.toRealPath().equals(this.root)) {
            throw new IOException("Conflict draft folder link blocked");
        }
    }

    public synchronized void save(String runId, String path, byte[] base, byte[] left,
                                  byte[] right, String text) throws IOException {
        validate(runId, path);
        byte[] contents = text.getBytes(StandardCharsets.UTF_8);
        if (!PreviewText.editable(contents) || contents.length > MAX_DRAFT_BYTES) {
            throw new IOException("Bản nháp phải là text UTF-8 không quá 256 KiB");
        }
        Path target = draftPath(runId, path);
        byte[] encoded = encode(runId, path, fingerprint(base), fingerprint(left), fingerprint(right), contents);
        checkCapacity(target, encoded.length);
        Path temp = root.resolve(target.getFileName() + "." + UUID.randomUUID() + ".tmp");
        try {
            Files.write(temp, encoded, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public synchronized Optional<String> load(String runId, String path, byte[] base,
                                               byte[] left, byte[] right) throws IOException {
        validate(runId, path);
        Path file = draftPath(runId, path);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        if (Files.isSymbolicLink(file) || !file.toRealPath().startsWith(root)) {
            throw new IOException("Conflict draft path escaped its folder");
        }
        long size = Files.size(file);
        if (size > MAX_DRAFT_BYTES + 1024) throw new IOException("Conflict draft exceeds size limit");
        try (var in = new DataInputStream(new ByteArrayInputStream(Files.readAllBytes(file)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) throw new IOException("Invalid conflict draft");
            String storedRun = readString(in, 128), storedPath = readString(in, 16 * 1024);
            String storedBase = readString(in, 64), storedLeft = readString(in, 64), storedRight = readString(in, 64);
            int length = in.readInt();
            if (length < 0 || length > MAX_DRAFT_BYTES || length != in.available()) throw new IOException("Invalid conflict draft size");
            byte[] contents = in.readNBytes(length);
            if (!storedRun.equals(runId) || !storedPath.equals(path) ||
                    !storedBase.equals(fingerprint(base)) || !storedLeft.equals(fingerprint(left)) ||
                    !storedRight.equals(fingerprint(right))) return Optional.empty();
            if (!PreviewText.editable(contents)) throw new IOException("Invalid conflict draft text");
            return Optional.of(new String(contents, StandardCharsets.UTF_8));
        } catch (java.io.EOFException e) {
            throw new IOException("Truncated conflict draft", e);
        }
    }

    public synchronized void delete(String runId, String path) throws IOException {
        validate(runId, path);
        Files.deleteIfExists(draftPath(runId, path));
    }

    private void checkCapacity(Path target, long incoming) throws IOException {
        long total = 0;
        int count = 0;
        try (var files = Files.list(root)) {
            for (Path path : files.toList()) {
                if (!path.getFileName().toString().endsWith(".draft")) continue;
                if (Files.isSymbolicLink(path) || !path.toRealPath().startsWith(root)) throw new IOException("Conflict draft link blocked");
                count++;
                if (!path.equals(target)) total += Files.size(path);
            }
        }
        if (!Files.exists(target) && count >= MAX_DRAFTS) throw new IOException("Đã đầy chỗ lưu bản nháp conflict");
        if (total + incoming > MAX_TOTAL_BYTES) throw new IOException("Bản nháp conflict vượt 64 MiB tổng");
    }

    private Path draftPath(String runId, String path) throws IOException {
        return root.resolve(hash(runId + "\n" + path) + ".draft");
    }

    private static void validate(String runId, String path) throws IOException {
        try { UUID.fromString(runId); new RelativeProjectPath(path); }
        catch (RuntimeException e) { throw new IOException("Invalid conflict draft key", e); }
    }

    private static String fingerprint(byte[] bytes) throws IOException {
        return bytes == null ? "-" : hash(bytes);
    }

    private static String hash(byte[] bytes) throws IOException {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IOException("SHA-256 unavailable", e); }
    }

    private static String hash(String value) throws IOException { return hash(value.getBytes(StandardCharsets.UTF_8)); }

    private static byte[] encode(String run, String path, String base, String left,
                                 String right, byte[] text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC); out.writeInt(VERSION);
            writeString(out, run); writeString(out, path); writeString(out, base);
            writeString(out, left); writeString(out, right); out.writeInt(text.length); out.write(text);
        }
        return bytes.toByteArray();
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length); out.write(bytes);
    }

    private static String readString(DataInputStream in, int limit) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > limit || length > in.available()) throw new IOException("Invalid conflict draft metadata");
        return new String(in.readNBytes(length), StandardCharsets.UTF_8);
    }
}
