package vn.peercode.storage;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import vn.peercode.domain.model.ContentHash;

/** Stores verified blobs under blobs/&lt;first-two-hex&gt;/&lt;full-hash&gt;. */
public final class LocalBlobStore implements BlobStore {
    private static final int BUFFER_SIZE = 64 * 1024;
    public static final long MAX_BLOB_SIZE = 10L * 1024 * 1024;
    public static final long MAX_TOTAL_BLOB_BYTES = 512L * 1024 * 1024;
    private final java.util.concurrent.atomic.AtomicLong usedBytes = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong projectBytes = new java.util.concurrent.atomic.AtomicLong();
    private volatile long quotaScannedAt;
    private static final Object[] PUBLISH_LOCKS = new Object[64];
    static {
        for (int index = 0; index < PUBLISH_LOCKS.length; index++) {
            PUBLISH_LOCKS[index] = new Object();
        }
    }
    private final Path blobRoot;
    private final Path stateRoot;

    public LocalBlobStore(Path stateRoot) throws IOException {
        this.stateRoot = stateRoot.toAbsolutePath().normalize();
        this.blobRoot = stateRoot.resolve("blobs");
        Files.createDirectories(blobRoot);
        if(Files.isSymbolicLink(blobRoot)||!blobRoot.toRealPath().startsWith(this.stateRoot.toRealPath()))
            throw new IOException("Blob storage link blocked.");
        try (var files = Files.walk(blobRoot)) {
            for (Path path : files.filter(p -> p.getFileName().toString().matches("[0-9a-f]{64}")).toList()) {
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) usedBytes.addAndGet(Files.size(path));
            }
        }
        refreshProjectQuota();
    }
    public synchronized void refreshProjectQuota() throws IOException {
        long total=0;
        try(var files=Files.walk(stateRoot)){
            for(Path file:files.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)&&!p.getFileName().toString().endsWith(".part")).toList())
                try{total+=Files.size(file);}catch(java.nio.file.NoSuchFileException ignored){}
        }
        projectBytes.set(total);quotaScannedAt=System.nanoTime();
    }

    @Override
    public StoredBlob store(Path source) throws IOException {
        long size = Files.size(source);
        checkSize(size);
        try (InputStream input = Files.newInputStream(source, StandardOpenOption.READ)) {
            return storeAndVerify(input, Optional.of(size), Optional.empty());
        }
    }

    @Override
    public StoredBlob store(InputStream source, long expectedSize, ContentHash expectedHash) throws IOException {
        if (expectedSize < 0) {
            throw new IllegalArgumentException("Expected size cannot be negative.");
        }
        checkSize(expectedSize);
        return storeAndVerify(source, Optional.of(expectedSize), Optional.of(expectedHash));
    }

    @Override
    public Optional<StoredBlob> find(ContentHash hash) throws IOException {
        Path location = locationFor(hash);
        if (!Files.isRegularFile(location, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        byte[] verified = readVerified(location, hash);
        return Optional.of(new StoredBlob(hash, verified.length, location));
    }

    @Override
    public InputStream open(ContentHash hash) throws IOException {
        Path location = locationFor(hash);
        if (!Files.isRegularFile(location, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Blob is not available: " + hash.value());
        }
        return new ByteArrayInputStream(readVerified(location, hash));
    }

    private StoredBlob storeAndVerify(InputStream source, Optional<Long> expectedSize, Optional<ContentHash> expectedHash)
            throws IOException {
        Path incoming = blobRoot.resolve("incoming");
        Files.createDirectories(incoming);
        if(Files.isSymbolicLink(incoming)||!incoming.toRealPath().startsWith(blobRoot.toRealPath()))throw new IOException("Incoming storage link blocked.");
        Path temporary = incoming.resolve(UUID.randomUUID() + ".part");
        long size = 0;
        MessageDigest digest = sha256();
        byte[] buffer = new byte[BUFFER_SIZE];

        try (var output = Files.newOutputStream(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            InputStream input = new BufferedInputStream(source);
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > MAX_BLOB_SIZE - size) {
                    throw new IOException("Blob exceeds the 10 MiB limit.");
                }
                output.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                size += read;
            }
        } catch (IOException exception) {
            Files.deleteIfExists(temporary);
            throw exception;
        }

        ContentHash actualHash = new ContentHash(HexFormat.of().formatHex(digest.digest()));
        try (var channel = java.nio.channels.FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
        catch (IOException e) { Files.deleteIfExists(temporary); throw e; }
        if (expectedSize.isPresent() && size != expectedSize.get()) {
            Files.deleteIfExists(temporary);
            throw new IOException("Blob size did not match expected size.");
        }
        if (expectedHash.isPresent() && !actualHash.equals(expectedHash.get())) {
            Files.deleteIfExists(temporary);
            throw new IOException("Blob hash did not match expected hash.");
        }

        Path target = locationFor(actualHash);
        Files.createDirectories(target.getParent());
        if(!target.getParent().toRealPath().equals(target.getParent().toAbsolutePath().normalize())){
            Files.deleteIfExists(temporary);throw new IOException("Blob shard link blocked.");
        }
        try {
            synchronized (PUBLISH_LOCKS[Math.floorMod(target.toAbsolutePath().hashCode(), PUBLISH_LOCKS.length)]) {
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    return new StoredBlob(actualHash, readVerified(target, actualHash).length, target);
                }
                if(System.nanoTime()-quotaScannedAt>30_000_000_000L || projectBytes.get()+size>1024L*1024*1024-16*1024*1024)refreshProjectQuota();
                if(projectBytes.get()+size>1024L*1024*1024)throw new IOException("Project state budget exceeded (1 GiB).");
                long reserved = usedBytes.addAndGet(size);
                if (reserved > MAX_TOTAL_BLOB_BYTES) {
                    usedBytes.addAndGet(-size);
                    throw new IOException("Session blob quota exceeded (512 MiB).");
                }
                try {
                    try {
                        Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException exception) {
                        Files.move(temporary, target);
                    }
                } catch (IOException exception) {
                    usedBytes.addAndGet(-size);
                    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                        return new StoredBlob(actualHash, readVerified(target, actualHash).length, target);
                    }
                    throw exception;
                }
                projectBytes.addAndGet(size);
                return new StoredBlob(actualHash, size, target);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private byte[] readVerified(Path location, ContentHash expectedHash) throws IOException {
        if (!Files.isRegularFile(location, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Stored blob is not a regular file: " + expectedHash.value());
        }
        if(!location.toRealPath().startsWith(blobRoot.toRealPath()))throw new IOException("Blob location escapes storage.");
        long size = Files.size(location);
        checkSize(size);
        byte[] bytes;
        try (InputStream input = Files.newInputStream(location, StandardOpenOption.READ)) {
            bytes = input.readNBytes((int) MAX_BLOB_SIZE + 1);
        }
        checkSize(bytes.length);
        ContentHash actualHash = new ContentHash(HexFormat.of().formatHex(sha256().digest(bytes)));
        if (!actualHash.equals(expectedHash)) {
            throw new IOException("Stored blob failed SHA-256 verification: " + expectedHash.value());
        }
        return bytes;
    }

    private static void checkSize(long size) throws IOException {
        if (size > MAX_BLOB_SIZE) {
            throw new IOException("Blob exceeds the 10 MiB limit.");
        }
    }

    private Path locationFor(ContentHash hash) {
        return blobRoot.resolve(hash.value().substring(0, 2)).resolve(hash.value());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Java runtime does not provide SHA-256.", exception);
        }
    }
}
