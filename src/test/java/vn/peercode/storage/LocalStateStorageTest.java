package vn.peercode.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.domain.model.ContentHash;

class LocalStateStorageTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void storesVerifiesAndFindsAnImmutableBlob() throws Exception {
        LocalBlobStore store = new LocalBlobStore(temporaryDirectory.resolve(".peercode"));
        byte[] source = "xin chào PeerCode".getBytes(StandardCharsets.UTF_8);
        ContentHash hash = new ContentHash("c4155f55dd62766b75c9ad1b7b5480822ba75a4947d7c7c6135b51a4627aef5d");

        StoredBlob stored = store.store(new ByteArrayInputStream(source), source.length, hash);

        assertTrue(Files.isRegularFile(stored.location()));
        assertEquals(hash, stored.hash());
        assertEquals(source.length, stored.size());
        try (var input = store.open(hash)) {
            assertArrayEquals(source, input.readAllBytes());
        }
        assertEquals(stored, store.find(hash).orElseThrow());
    }

    @Test
    void rejectsBlobWithWrongExpectedHashWithoutLeavingACompleteBlob() throws Exception {
        LocalBlobStore store = new LocalBlobStore(temporaryDirectory.resolve(".peercode"));
        byte[] source = "not the expected bytes".getBytes(StandardCharsets.UTF_8);
        ContentHash wrongHash = new ContentHash("a".repeat(64));

        assertThrows(IOException.class, () -> store.store(new ByteArrayInputStream(source), source.length, wrongHash));

        assertFalse(store.find(wrongHash).isPresent());
    }

    @Test
    void persistsBlobIndexAcrossDatabaseReopen() throws Exception {
        Path state = temporaryDirectory.resolve(".peercode");
        LocalBlobStore store = new LocalBlobStore(state);
        Path source = temporaryDirectory.resolve("Example.java");
        Files.writeString(source, "class Example {}", StandardCharsets.UTF_8);
        StoredBlob stored = store.store(source);

        try (SqliteStateDatabase database = new SqliteStateDatabase(state)) {
            database.recordBlob(stored);
        }
        try (SqliteStateDatabase database = new SqliteStateDatabase(state)) {
            StoredBlob restored = database.findBlob(stored.hash()).orElseThrow();
            assertEquals(stored.hash(), restored.hash());
            assertEquals(stored.size(), restored.size());
            assertEquals(stored.location(), restored.location());
        }
    }
}
