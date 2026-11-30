package vn.peercode.git;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.Status;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.RepositoryState;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;

/** Uses JGit only for inspection; it never stages, resets, commits, stashes or changes a Git repository. */
public final class GitRepositoryInspector {
    public GitInspection inspect(Path projectRoot) throws IOException {
        Path normalizedRoot = projectRoot.toAbsolutePath().normalize();
        FileRepositoryBuilder builder = new FileRepositoryBuilder().findGitDir(normalizedRoot.toFile());
        if (builder.getGitDir() == null) {
            return new GitInspection(false, normalizedRoot, Optional.empty(), false, false, List.of());
        }
        try (Repository repository = builder.build(); Git git = new Git(repository)) {
            Status status;
            try {
                status = git.status().call();
            } catch (Exception exception) {
                throw new IOException("Cannot read Git worktree status.", exception);
            }
            List<String> changed = new ArrayList<>();
            changed.addAll(status.getAdded());
            changed.addAll(status.getChanged());
            changed.addAll(status.getModified());
            changed.addAll(status.getMissing());
            changed.addAll(status.getRemoved());
            changed.addAll(status.getUntracked());
            changed.addAll(status.getConflicting());
            changed.sort(String::compareTo);
            String head = repository.resolve("HEAD") == null ? null : repository.resolve("HEAD").name();
            Path workTree = repository.getWorkTree().toPath().toAbsolutePath().normalize();
            boolean operationInProgress = repository.getRepositoryState() != RepositoryState.SAFE || !status.getConflicting().isEmpty();
            return new GitInspection(true, workTree, Optional.ofNullable(head), status.isClean(), operationInProgress, changed);
        }
    }
}
