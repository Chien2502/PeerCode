package vn.peercode.branch;

import java.nio.file.Path;
import java.util.Set;

/** Read-only source metadata. Branch labels are never used as source identity. */
public record BranchWorkspaceState(Path root, String workspaceId, String branch, String head,
        String upstream, String origin, String gitState, String guard,
        Set<String> staged, Set<String> modified, Set<String> untracked, Set<String> deleted) {
    public BranchWorkspaceState {
        staged=Set.copyOf(staged);modified=Set.copyOf(modified);untracked=Set.copyOf(untracked);deleted=Set.copyOf(deleted);
    }
    public boolean ready() { return !head.isEmpty() && !branch.isEmpty() && gitState.equals("SAFE"); }
    public int changedCount() {
        var paths = new java.util.HashSet<>(staged);
        paths.addAll(modified); paths.addAll(untracked); paths.addAll(deleted);
        return paths.size();
    }
    public String description() {
        return (branch.isEmpty() ? "Detached HEAD" : branch) + " · " +
            (head.isEmpty() ? "Chưa có commit" : head.substring(0, 8)) +
            " · " + changedCount() + " thay đổi đã lưu · " + gitState;
    }
}
