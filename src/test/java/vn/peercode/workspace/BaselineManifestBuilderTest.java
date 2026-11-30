package vn.peercode.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.storage.LocalBlobStore;

class BaselineManifestBuilderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void buildsSortedManifestAndKeepsBaselineSnapshots() throws Exception {
        Path project = temporaryDirectory.resolve("project");
        Files.createDirectories(project.resolve("src"));
        Files.createDirectories(project.resolve("target"));
        Files.writeString(project.resolve("src/B.java"), "class B {}", StandardCharsets.UTF_8);
        Files.writeString(project.resolve("src/A.java"), "class A {}", StandardCharsets.UTF_8);
        Files.writeString(project.resolve("target/generated.txt"), "generated", StandardCharsets.UTF_8);
        Files.writeString(project.resolve(".env"), "SECRET=do-not-share", StandardCharsets.UTF_8);
        Files.writeString(project.resolve(".peercodeignore"), "notes/**\n", StandardCharsets.UTF_8);
        Files.createDirectories(project.resolve("notes"));
        Files.writeString(project.resolve("notes/private.txt"), "local", StandardCharsets.UTF_8);

        LocalBlobStore store = new LocalBlobStore(project.resolve(".peercode"));
        BaselineManifest manifest = new BaselineManifestBuilder(store).build(project, ProjectFilePolicy.load(project));

        assertEquals(List.of("src/A.java", "src/B.java"),
                manifest.entries().stream().map(entry -> entry.path().value()).toList());
        for (ManifestEntry entry : manifest.entries()) {
            assertTrue(store.find(entry.contentHash()).isPresent());
        }
        assertFalse(manifest.entries().stream().anyMatch(entry -> entry.path().value().contains(".env")));
        assertFalse(manifest.entries().stream().anyMatch(entry -> entry.path().value().contains("target")));
    }

    @Test
    void manifestDigestChangesWhenRawFileBytesChange() throws Exception {
        Path project = temporaryDirectory.resolve("project");
        Files.createDirectories(project);
        Path source = project.resolve("App.txt");
        Files.writeString(source, "line one\n", StandardCharsets.UTF_8);
        LocalBlobStore store = new LocalBlobStore(project.resolve(".peercode"));
        BaselineManifestBuilder builder = new BaselineManifestBuilder(store);

        BaselineManifest first = builder.build(project, ProjectFilePolicy.load(project));
        Files.writeString(source, "line one\r\n", StandardCharsets.UTF_8);
        BaselineManifest second = builder.build(project, ProjectFilePolicy.load(project));

        assertFalse(first.digest().equals(second.digest()));
    }
}
