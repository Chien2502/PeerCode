package vn.peercode.domain.model;

import java.util.Objects;
import java.util.UUID;

/** Immutable compare-and-set request; transport and persistence arrive in later phases. */
public record ChangeProposal(
        UUID proposalId,
        RelativeProjectPath path,
        ChangeOperation operation,
        FileRevision baseRevision,
        boolean baseExists,
        ContentHash baseHash,
        FileRevision expectedHeadRevision,
        ContentHash resultHash,
        long resultSize) {
    public ChangeProposal {
        Objects.requireNonNull(proposalId, "proposalId must not be null");
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(operation, "operation must not be null");
        Objects.requireNonNull(baseRevision, "baseRevision must not be null");
        Objects.requireNonNull(expectedHeadRevision, "expectedHeadRevision must not be null");
        if (!baseRevision.equals(expectedHeadRevision)) {
            throw new IllegalArgumentException("A proposal must use the same base and expected head revision.");
        }
        if (baseExists != (baseHash != null)) {
            throw new IllegalArgumentException("baseExists must agree with baseHash.");
        }
        if (resultSize < 0) {
            throw new IllegalArgumentException("Result size cannot be negative.");
        }
        if (operation == ChangeOperation.UPSERT && resultHash == null) {
            throw new IllegalArgumentException("An upsert requires a result hash.");
        }
        if (operation == ChangeOperation.DELETE && (resultHash != null || resultSize != 0)) {
            throw new IllegalArgumentException("A delete must have no hash and size zero.");
        }
    }
}
