package vn.peercode.git;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Read-only repository compatibility result used before creating or joining a session. */
public record GitInspection(
        boolean repositoryFound,
        Path workTree,
        Optional<String> headCommit,
        boolean clean,
        boolean operationInProgress,
        List<String> changedPaths) {
    public GitInspection {
        Objects.requireNonNull(workTree, "workTree must not be null");
        Objects.requireNonNull(headCommit, "headCommit must not be null");
        changedPaths = List.copyOf(changedPaths);
    }

    public boolean canCreateOrJoinSession() {
        return repositoryFound && headCommit.isPresent() && clean && !operationInProgress;
    }
}
