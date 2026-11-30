package vn.peercode.domain.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class DomainModelTest {
    private static final ContentHash HASH_A = new ContentHash("a".repeat(64));
    private static final ContentHash HASH_B = new ContentHash("b".repeat(64));

    @Test
    void pathRejectsTraversalAndAbsolutePaths() {
        assertThrows(IllegalArgumentException.class, () -> new RelativeProjectPath("../secret.env"));
        assertThrows(IllegalArgumentException.class, () -> new RelativeProjectPath("C:/secret.env"));
        assertThrows(IllegalArgumentException.class, () -> new RelativeProjectPath("src\\Main.java"));
        assertThrows(IllegalArgumentException.class, () -> new RelativeProjectPath("a".repeat(256)+".txt"));
        assertThrows(IllegalArgumentException.class, () -> new RelativeProjectPath("e\u0301.txt"));
    }

    @Test
    void proposalRejectsAStaleOrAmbiguousBaseContract() {
        assertThrows(IllegalArgumentException.class, () -> new ChangeProposal(
                UUID.randomUUID(), new RelativeProjectPath("shared/App.java"), ChangeOperation.UPSERT,
                new FileRevision(2), true, HASH_A, new FileRevision(3), HASH_B, 10));
        assertThrows(IllegalArgumentException.class, () -> new ChangeProposal(
                UUID.randomUUID(), new RelativeProjectPath("shared/App.java"), ChangeOperation.DELETE,
                new FileRevision(2), true, null, new FileRevision(2), null, 0));
    }

    @Test
    void workspaceStateDoesNotTreatKnownHeadAsApplied() {
        RelativeProjectPath path = new RelativeProjectPath("frontend/LoginPage.jsx");
        FileHead applied = new FileHead(new FileRevision(3), true, HASH_A);
        FileHead incoming = new FileHead(new FileRevision(4), true, HASH_B);
        WorkspaceFileState state = new WorkspaceFileState(path, incoming, applied, HASH_A);

        assertEquals(WorkspaceSyncStatus.INCOMING_CHANGE, state.synchronizationStatus());
    }

    @Test
    void workspaceStateReportsDivergenceWhenBothSidesChanged() {
        RelativeProjectPath path = new RelativeProjectPath("shared/Settings.java");
        FileHead applied = new FileHead(new FileRevision(3), true, HASH_A);
        FileHead incoming = new FileHead(new FileRevision(4), true, HASH_B);
        WorkspaceFileState state = new WorkspaceFileState(path, incoming, applied, new ContentHash("c".repeat(64)));

        assertEquals(WorkspaceSyncStatus.DIVERGED, state.synchronizationStatus());
    }
}
