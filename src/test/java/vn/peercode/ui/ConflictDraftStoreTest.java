package vn.peercode.ui;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConflictDraftStoreTest {
    @TempDir Path dir;

    @Test void draftSurvivesReopenAndOnlyLoadsForSameRunAndInputs() throws Exception {
        Path drafts = dir.resolve("drafts"); String run = UUID.randomUUID().toString();
        byte[] base = "base\n".getBytes(), left = "left\n".getBytes(), right = "right\n".getBytes();
        var first = new ConflictDraftStore(drafts);
        first.save(run, "src/Hello.java", base, left, right, "combined\n");
        var reopened = new ConflictDraftStore(drafts);
        assertEquals("combined\n", reopened.load(run, "src/Hello.java", base, left, right).orElseThrow());
        assertTrue(reopened.load(UUID.randomUUID().toString(), "src/Hello.java", base, left, right).isEmpty());
        assertTrue(reopened.load(run, "src/Hello.java", base, left, "new input\n".getBytes()).isEmpty());
        reopened.delete(run, "src/Hello.java");
        assertTrue(reopened.load(run, "src/Hello.java", base, left, right).isEmpty());
    }

    @Test void rejectsOversizeAndPathEscapeAndKeepsUnresolvedTextAsDraft() throws Exception {
        var store = new ConflictDraftStore(dir.resolve("drafts")); String run = UUID.randomUUID().toString();
        byte[] base = "base".getBytes(), left = "left".getBytes(), right = "right".getBytes();
        store.save(run, "file.txt", base, left, right, "<<<<<<< draft\n");
        assertEquals("<<<<<<< draft\n", store.load(run, "file.txt", base, left, right).orElseThrow());
        assertThrows(java.io.IOException.class, () -> store.save(run, "../outside", base, left, right, "text"));
        assertThrows(java.io.IOException.class, () -> store.save(run, "file.txt", base, left, right, "x".repeat(ConflictDraftStore.MAX_DRAFT_BYTES + 1)));
        try(var files=Files.list(dir.resolve("drafts"))){assertEquals(1, files.filter(path -> path.toString().endsWith(".draft")).count());}
    }
}
