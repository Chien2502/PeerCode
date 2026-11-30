package vn.peercode.stress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.domain.model.ContentHash;
import vn.peercode.domain.model.RelativeProjectPath;
import vn.peercode.storage.LocalBlobStore;
import vn.peercode.storage.SqliteStateDatabase;
import vn.peercode.storage.StoredBlob;
import vn.peercode.workspace.BaselineManifest;
import vn.peercode.workspace.BaselineManifestBuilder;
import vn.peercode.workspace.ProjectFilePolicy;

/** Explicit stress and abuse suite: run with -Dtest=Stage12StressSpec test. */
class Stage12StressSpec {
    @TempDir
    Path temp;

    @Test
    void rejectsOversizedInputBeforePublishingABlob() throws Exception {
        Path state = temp.resolve("state");
        LocalBlobStore blobs = new LocalBlobStore(state);
        byte[] payload = new byte[10 * 1024 * 1024 + 1];
        ContentHash declared = new ContentHash(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(payload)));
        assertThrows(IOException.class,
                () -> blobs.store(new ByteArrayInputStream(payload), payload.length, declared));
        Path oversizedFile = temp.resolve("oversized.bin");
        Files.write(oversizedFile, payload);
        assertThrows(IOException.class, () -> blobs.store(oversizedFile));
        assertThrows(IOException.class,
                () -> blobs.store(new ByteArrayInputStream(payload), 1, declared));
        assertEquals(0, countCompleteBlobs(state.resolve("blobs")));
        try (var files = Files.list(state.resolve("blobs/incoming"))) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void rejectsCorruptExistingBlobInsteadOfTrustingFilename() throws Exception {
        LocalBlobStore blobs = new LocalBlobStore(temp.resolve("state"));
        byte[] original = "original".getBytes(StandardCharsets.UTF_8);
        Path source = temp.resolve("source.txt");
        Files.write(source, original);
        StoredBlob blob = blobs.store(source);
        Files.writeString(blob.location(), "tampered");
        assertThrows(IOException.class, () -> blobs.open(blob.hash()).close());
        assertThrows(IOException.class, () -> blobs.find(blob.hash()));
        assertThrows(IOException.class, () -> blobs.store(source));
    }

    @Test
    void excludesCaseVariantsOfSecretAndBuildDirectories() throws Exception {
        Files.writeString(temp.resolve(".peercodeignore"), "\uFEFF# BOM comment\nscratch/**\n");
        ProjectFilePolicy policy = ProjectFilePolicy.load(temp);
        assertFalse(policy.includes(new RelativeProjectPath("scratch/temp.txt")));
        assertFalse(policy.includes(new RelativeProjectPath("TARGET/generated.jar")));
        assertFalse(policy.includes(new RelativeProjectPath("src/.ENV.production")));
        assertFalse(policy.includes(new RelativeProjectPath("Keys/PRIVATE.KEY")));
        assertFalse(policy.includes(new RelativeProjectPath("src/.Git/config")));
        assertThrows(IllegalArgumentException.class, () -> new RelativeProjectPath("src/secret.txt:payload"));
        assertThrows(IllegalArgumentException.class, () -> new RelativeProjectPath("src/CON.txt"));
    }

    @Test
    void concurrentSameContentWritesAndDatabaseIndexRemainConsistent() throws Exception {
        Path state = temp.resolve("state");
        List<LocalBlobStore> stores = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            stores.add(new LocalBlobStore(state));
        }
        Path source = temp.resolve("same.bin");
        byte[] bytes = new byte[128 * 1024];
        java.util.Arrays.fill(bytes, (byte) 67);
        Files.write(source, bytes);
        try (SqliteStateDatabase database = new SqliteStateDatabase(state);
                var pool = Executors.newFixedThreadPool(8)) {
            List<Callable<StoredBlob>> tasks = new ArrayList<>();
            for (int index = 0; index < 32; index++) {
                LocalBlobStore blobs = stores.get(index % stores.size());
                tasks.add(() -> {
                    StoredBlob blob = blobs.store(source);
                    database.recordBlob(blob);
                    return blob;
                });
            }
            List<Future<StoredBlob>> futures = pool.invokeAll(tasks);
            for (Future<StoredBlob> future : futures) {
                StoredBlob blob = future.get();
                assertEquals(bytes.length, blob.size());
                assertTrue(database.findBlob(blob.hash()).isPresent());
            }
        }
        assertEquals(1, countCompleteBlobs(state.resolve("blobs")));
    }

    @Test
    void scansTwoThousandFilesDeterministicallyWithoutIncludingState() throws Exception {
        Path project = temp.resolve("project");
        Files.createDirectories(project.resolve("src"));
        for (int index = 0; index < 2_000; index++) {
            Files.writeString(project.resolve("src/F%04d.java".formatted(index)), "class F%04d {}".formatted(index));
        }
        Files.createDirectories(project.resolve("TARGET"));
        Files.writeString(project.resolve("TARGET/generated.txt"), "ignored");
        Files.writeString(project.resolve("src/.ENV.production"), "TOKEN=ignored");
        LocalBlobStore blobs = new LocalBlobStore(project.resolve(".peercode"));
        BaselineManifestBuilder builder = new BaselineManifestBuilder(blobs);
        ProjectFilePolicy policy = ProjectFilePolicy.load(project);
        BaselineManifest first = builder.build(project, policy);
        BaselineManifest second = builder.build(project, policy);
        assertEquals(2_000, first.entries().size());
        assertEquals(first.digest(), second.digest());
        assertEquals(2_000, countCompleteBlobs(project.resolve(".peercode/blobs")));
    }

    private static long countCompleteBlobs(Path root) throws IOException {
        if (!Files.exists(root)) {
            return 0;
        }
        try (var files = Files.walk(root)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().matches("[0-9a-f]{64}"))
                    .count();
        }
    }
}
