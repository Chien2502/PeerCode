package vn.peercode.domain.model;

import java.util.Objects;

/**
 * Keeps authoritative metadata, content actually integrated into the workspace,
 * and the bytes currently observed on disk as distinct concepts.
 */
public record WorkspaceFileState(
        RelativeProjectPath path,
        FileHead knownHead,
        FileHead appliedBase,
        ContentHash workingHash) {
    public WorkspaceFileState {
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(knownHead, "knownHead must not be null");
        Objects.requireNonNull(appliedBase, "appliedBase must not be null");
    }

    public WorkspaceSyncStatus synchronizationStatus() {
        boolean workingMatchesBase = Objects.equals(workingHash, appliedBase.contentHash())
                && appliedBase.exists() == (workingHash != null);
        boolean baseMatchesHead = appliedBase.equals(knownHead);
        if (workingMatchesBase && baseMatchesHead) {
            return WorkspaceSyncStatus.SYNCHRONIZED;
        }
        if (workingMatchesBase) {
            return WorkspaceSyncStatus.INCOMING_CHANGE;
        }
        if (baseMatchesHead) {
            return WorkspaceSyncStatus.LOCAL_DRAFT;
        }
        return WorkspaceSyncStatus.DIVERGED;
    }
}
