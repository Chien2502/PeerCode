package vn.peercode.git;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitRepositoryInspectorTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void inspectsCleanAndDirtyRepositoryWithoutMutatingIt() throws Exception {
        Path repositoryPath = temporaryDirectory.resolve("repository");
        try (Git git = Git.init().setDirectory(repositoryPath.toFile()).call()) {
            Path source = repositoryPath.resolve("App.java");
            Files.writeString(source, "class App {}\n");
            git.add().addFilepattern("App.java").call();
            PersonIdent ident = new PersonIdent("PeerCode Test", "test@example.invalid");
            git.commit().setMessage("baseline").setAuthor(ident).setCommitter(ident).call();

            GitInspection clean = new GitRepositoryInspector().inspect(repositoryPath);
            assertTrue(clean.repositoryFound());
            assertTrue(clean.canCreateOrJoinSession());

            Files.writeString(source, "class App { int revision; }\n");
            GitInspection dirty = new GitRepositoryInspector().inspect(repositoryPath);
            assertFalse(dirty.clean());
            assertFalse(dirty.canCreateOrJoinSession());
            assertTrue(dirty.changedPaths().contains("App.java"));
        }
    }
}
