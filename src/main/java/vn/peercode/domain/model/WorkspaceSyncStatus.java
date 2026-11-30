package vn.peercode.domain.model;

/** User-facing state derived from known, applied and local working snapshots. */
public enum WorkspaceSyncStatus {
    SYNCHRONIZED("Đã đồng bộ"),
    INCOMING_CHANGE("Có thay đổi nhận vào"),
    LOCAL_DRAFT("Có thay đổi cục bộ"),
    DIVERGED("Cần hợp nhất");

    private final String displayName;

    WorkspaceSyncStatus(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
