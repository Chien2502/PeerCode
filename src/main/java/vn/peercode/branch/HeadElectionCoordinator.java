package vn.peercode.branch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Deterministic quorum-based election & fencing state machine for BRANCH_INTEGRATION.
 * Only peers already authenticated by the current session (tracked in roster) may vote or lead.
 */
public final class HeadElectionCoordinator {
    public static final long DEFAULT_FAILOVER_TIMEOUT_MS = 8_000L;

    public enum Role { LEADER, CANDIDATE, FOLLOWER }

    public record PeerNode(String pin, String name, String host, int controlPort, int artifactPort, boolean selected, long seen) {}
    public record VoteDecision(boolean granted, String reason, long term, String leaderPin) {}
    public record LeaderUpdate(boolean accepted, boolean steppedDown, String reason, long term, String leaderPin) {}

    private final String selfPin;
    private final long failoverTimeoutNanos;
    private final Map<String, PeerNode> roster = new LinkedHashMap<>();

    private Role role;
    private long term;
    private long votedTerm;
    private String votedFor = "";
    private long leaderTerm;
    private String leaderPin = "";
    private long lastLeaderContactNanos;
    private long electionResetNanos;
    private long lastElectionAttemptNanos;
    private long nextRetryDelayNanos;

    public HeadElectionCoordinator(String selfPin, Role initialRole, long initialTerm, String initialLeaderPin, long nowNanos) {
        this(selfPin, initialRole, initialTerm, initialLeaderPin, nowNanos, configuredTimeoutMs());
    }

    public HeadElectionCoordinator(String selfPin, Role initialRole, long initialTerm, String initialLeaderPin, long nowNanos, long failoverTimeoutMs) {
        this.selfPin = Objects.requireNonNull(selfPin, "selfPin");
        this.role = Objects.requireNonNull(initialRole, "initialRole");
        this.term = Math.max(1L, initialTerm);
        this.leaderPin = Objects.toString(initialLeaderPin, "");
        this.leaderTerm = this.leaderPin.isBlank() ? 0L : this.term;
        long clampedMs = Math.max(500L, Math.min(120_000L, failoverTimeoutMs));
        this.failoverTimeoutNanos = clampedMs * 1_000_000L;
        this.lastLeaderContactNanos = nowNanos;
        this.electionResetNanos = nowNanos;
    }

    public static long configuredTimeoutMs() {
        long val = Long.getLong("peercode.failover.timeoutMs", DEFAULT_FAILOVER_TIMEOUT_MS);
        return Math.max(500L, Math.min(120_000L, val));
    }

    public synchronized Role role() { return role; }
    public synchronized long term() { return term; }
    public synchronized long leaderTerm() { return leaderTerm; }
    public synchronized long votedTerm() { return votedTerm; }
    public synchronized String votedFor() { return votedFor; }
    public synchronized String leaderPin() { return leaderPin; }
    public synchronized long failoverTimeoutMs() { return failoverTimeoutNanos / 1_000_000L; }

    public synchronized List<PeerNode> roster() {
        return List.copyOf(roster.values());
    }

    public synchronized int quorumSize() {
        int n = Math.max(1, roster.size());
        return (n / 2) + 1;
    }

    public synchronized boolean isKnownMember(String pin) {
        if (pin == null || pin.isBlank()) return false;
        return pin.equals(selfPin) || pin.equals(leaderPin) || roster.containsKey(pin);
    }

    public synchronized void recordLeaderContact(long nowNanos) {
        lastLeaderContactNanos = nowNanos;
        electionResetNanos = nowNanos;
    }

    public synchronized void updateRoster(List<BranchIntegrationStore.Source> sources, String currentLeaderPin) {
        if (currentLeaderPin != null && !currentLeaderPin.isBlank()) {
            this.leaderPin = currentLeaderPin;
        }
        if (sources == null || sources.isEmpty()) return;
        for (var s : sources) {
            String pin = s.checkpoint().owner();
            PeerNode existing = roster.get(pin);
            int ctrl = s.controlPort() > 0 ? s.controlPort() : (existing == null ? 0 : existing.controlPort());
            String host = (s.host() == null || s.host().isBlank()) && existing != null ? existing.host() : s.host();
            boolean selected = s.selected() || (existing != null && existing.selected());
            long seen = Math.max(s.seen(), existing == null ? 0L : existing.seen());
            roster.put(pin, new PeerNode(pin, s.checkpoint().name(), host, ctrl, s.port(), selected, seen));
        }
        while (roster.size() > 8) {
            String oldest = roster.keySet().stream()
                .filter(k -> !k.equals(selfPin) && !k.equals(leaderPin))
                .findFirst()
                .orElse(null);
            if (oldest == null) break;
            roster.remove(oldest);
        }
    }

    public synchronized int candidateRank() {
        var candidates = roster.values().stream()
            .filter(p -> !p.pin().equals(leaderPin))
            .filter(p -> p.pin().equals(selfPin) || p.controlPort() > 0)
            .sorted(Comparator.comparing(PeerNode::selected).reversed().thenComparing(PeerNode::pin))
            .toList();
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).pin().equals(selfPin)) return i;
        }
        return -1;
    }

    public synchronized boolean shouldStartElection(long nowNanos) {
        if (role != Role.FOLLOWER) return false;
        if (roster.size() < 3) return false;
        int rank = candidateRank();
        if (rank < 0) return false;
        long stepNanos = Math.max(1_500_000_000L, failoverTimeoutNanos);
        long extraDelayNanos = rank * stepNanos;
        long referenceNanos = Math.max(lastLeaderContactNanos, electionResetNanos);
        if (nowNanos - referenceNanos < failoverTimeoutNanos + extraDelayNanos) return false;
        return lastElectionAttemptNanos == 0L || (nowNanos - lastElectionAttemptNanos >= nextRetryDelayNanos);
    }

    public synchronized long beginCandidacy(long nowNanos) {
        term++;
        role = Role.CANDIDATE;
        votedTerm = term;
        votedFor = selfPin;
        lastElectionAttemptNanos = nowNanos;
        return term;
    }

    public synchronized void recordPreVoteFailure(long nowNanos) {
        lastElectionAttemptNanos = nowNanos;
        int rank = Math.max(0, candidateRank());
        long baseMs = Math.max(1_200L, failoverTimeoutNanos / 1_000_000L);
        long jitterMs = java.util.concurrent.ThreadLocalRandom.current().nextLong(200L, 900L);
        nextRetryDelayNanos = (baseMs + rank * 700L + jitterMs) * 1_000_000L;
    }

    public synchronized void abortCandidacyToFollower(long nowNanos) {
        if (role == Role.CANDIDATE) {
            role = Role.FOLLOWER;
            recordPreVoteFailure(nowNanos);
        }
    }

    public synchronized VoteDecision onPreVoteRequest(String candidatePin, long proposedTerm, long nowNanos) {
        if (!isKnownMember(candidatePin)) {
            return new VoteDecision(false, "UNKNOWN_MEMBER", term, leaderPin);
        }
        if (proposedTerm < term || (leaderTerm > 0 && proposedTerm <= leaderTerm)) {
            return new VoteDecision(false, "STALE_TERM", term, leaderPin);
        }
        if (role == Role.LEADER || (role == Role.FOLLOWER && nowNanos - lastLeaderContactNanos < failoverTimeoutNanos / 2L)) {
            return new VoteDecision(false, "LEADER_ACTIVE", term, leaderPin);
        }
        return new VoteDecision(true, "OK", term, leaderPin);
    }

    public synchronized VoteDecision onVoteRequest(String candidatePin, long proposedTerm, long nowNanos) {
        if (!isKnownMember(candidatePin)) {
            return new VoteDecision(false, "UNKNOWN_MEMBER", term, leaderPin);
        }
        if (proposedTerm < term) {
            return new VoteDecision(false, "STALE_TERM", term, leaderPin);
        }
        if (proposedTerm == term) {
            if (votedTerm == term && candidatePin.equals(votedFor)) {
                return new VoteDecision(true, "OK", term, leaderPin);
            }
            return new VoteDecision(false, "ALREADY_VOTED", term, leaderPin);
        }
        // proposedTerm > term: reject disruptive elections if leader is actively in contact
        if (role == Role.LEADER || (role == Role.FOLLOWER && nowNanos - lastLeaderContactNanos < failoverTimeoutNanos / 2L)) {
            return new VoteDecision(false, "LEADER_ACTIVE", term, leaderPin);
        }
        term = proposedTerm;
        votedTerm = proposedTerm;
        votedFor = candidatePin;
        role = Role.FOLLOWER;
        electionResetNanos = nowNanos;
        return new VoteDecision(true, "OK", term, leaderPin);
    }

    public synchronized LeaderUpdate onLeaderElected(String newLeaderPin, long newTerm, long nowNanos) {
        if (!isKnownMember(newLeaderPin)) {
            return new LeaderUpdate(false, false, "UNKNOWN_MEMBER", term, leaderPin);
        }
        if (newTerm < term) {
            return new LeaderUpdate(false, false, "STALE_TERM", term, leaderPin);
        }
        if (newTerm == leaderTerm && !leaderPin.isBlank() && !leaderPin.equals(newLeaderPin)) {
            return new LeaderUpdate(false, false, "TERM_CONFLICT", term, leaderPin);
        }
        boolean steppedDown = (role == Role.LEADER && !selfPin.equals(newLeaderPin));
        term = newTerm;
        leaderTerm = newTerm;
        leaderPin = newLeaderPin;
        role = selfPin.equals(newLeaderPin) ? Role.LEADER : Role.FOLLOWER;
        lastLeaderContactNanos = nowNanos;
        electionResetNanos = nowNanos;
        return new LeaderUpdate(true, steppedDown, "OK", term, leaderPin);
    }

    public synchronized LeaderUpdate onHandoff(String fromLeaderPin, String targetPin, long newTerm, long nowNanos) {
        if (fromLeaderPin == null || !fromLeaderPin.equals(leaderPin)) {
            return new LeaderUpdate(false, false, "NOT_CURRENT_LEADER", term, leaderPin);
        }
        if (!selfPin.equals(targetPin)) {
            return new LeaderUpdate(false, false, "WRONG_TARGET", term, leaderPin);
        }
        if (newTerm <= term) {
            return new LeaderUpdate(false, false, "STALE_TERM", term, leaderPin);
        }
        term = newTerm;
        leaderTerm = newTerm;
        leaderPin = selfPin;
        role = Role.LEADER;
        votedTerm = newTerm;
        votedFor = selfPin;
        lastLeaderContactNanos = nowNanos;
        electionResetNanos = nowNanos;
        return new LeaderUpdate(true, false, "OK", term, leaderPin);
    }

    public synchronized Map<String, String> encode() {
        var out = new LinkedHashMap<String, String>();
        out.put("term", Long.toString(term));
        out.put("votedTerm", Long.toString(votedTerm));
        out.put("votedFor", votedFor);
        out.put("leaderTerm", Long.toString(leaderTerm));
        out.put("leaderPin", leaderPin);
        var list = new ArrayList<>(roster.values());
        out.put("count", Integer.toString(list.size()));
        for (int i = 0; i < list.size(); i++) {
            PeerNode p = list.get(i);
            String pre = "r" + i + ".";
            out.put(pre + "pin", p.pin());
            out.put(pre + "name", p.name());
            out.put(pre + "host", p.host());
            out.put(pre + "ctrl", Integer.toString(p.controlPort()));
            out.put(pre + "art", Integer.toString(p.artifactPort()));
            out.put(pre + "sel", Boolean.toString(p.selected()));
        }
        return out;
    }

    public synchronized void restore(Map<String, String> m) {
        if (m == null || m.isEmpty()) return;
        long savedTerm = Long.parseLong(m.getOrDefault("term", "1"));
        if (savedTerm >= term) {
            term = savedTerm;
            String savedLeader = m.getOrDefault("leaderPin", "");
            if (!savedLeader.isBlank()) {
                leaderPin = savedLeader;
                leaderTerm = Math.max(leaderTerm, Long.parseLong(m.getOrDefault("leaderTerm", Long.toString(savedTerm))));
                if (role == Role.LEADER && !selfPin.equals(savedLeader)) {
                    role = Role.FOLLOWER;
                }
            }
        }
        long savedVotedTerm = Long.parseLong(m.getOrDefault("votedTerm", "0"));
        if (savedVotedTerm >= votedTerm) {
            votedTerm = savedVotedTerm;
            votedFor = m.getOrDefault("votedFor", "");
        }
        int count = Math.min(8, Math.max(0, Integer.parseInt(m.getOrDefault("count", "0"))));
        for (int i = 0; i < count; i++) {
            String pre = "r" + i + ".";
            String pin = m.get(pre + "pin");
            if (pin == null || pin.isBlank()) continue;
            roster.putIfAbsent(pin, new PeerNode(
                pin,
                m.getOrDefault(pre + "name", "Peer"),
                m.getOrDefault(pre + "host", ""),
                Integer.parseInt(m.getOrDefault(pre + "ctrl", "0")),
                Integer.parseInt(m.getOrDefault(pre + "art", "0")),
                Boolean.parseBoolean(m.getOrDefault(pre + "sel", "true")),
                0L
            ));
        }
    }
}
