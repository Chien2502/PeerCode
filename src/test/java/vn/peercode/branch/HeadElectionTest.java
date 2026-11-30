package vn.peercode.branch;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.peercode.session.AppDiscoveryService;
import vn.peercode.session.SessionAdvertisement;

class HeadElectionTest {

    private static BranchIntegrationStore.Source source(String owner, String name, int controlPort, boolean selected) {
        var cp = new BranchCheckpoint(
            BranchWorkspaceInspector.hash("id-" + name),
            owner,
            BranchWorkspaceInspector.hash("ws-" + name),
            name,
            "feature/" + name,
            "a".repeat(40),
            "b".repeat(40),
            "c".repeat(64),
            128L,
            1L,
            1000L,
            "saved 0"
        );
        return new BranchIntegrationStore.Source(cp, "127.0.0.1", 40000, controlPort, System.currentTimeMillis(), selected);
    }

    @Test
    void enforcesMajorityQuorumAndRejectsTwoPeerSplitBrain() {
        String a = "a".repeat(64), b = "b".repeat(64), c = "c".repeat(64), d = "d".repeat(64), e = "e".repeat(64);
        var twoPeers = new HeadElectionCoordinator(b, HeadElectionCoordinator.Role.FOLLOWER, 1L, a, 0L, 1_000L);
        twoPeers.updateRoster(List.of(source(a, "A", 5001, true), source(b, "B", 5002, true)), a);
        assertEquals(2, twoPeers.quorumSize());
        assertFalse(twoPeers.shouldStartElection(10_000_000_000L), "2-peer session must not self-elect unilaterally");

        var threePeers = new HeadElectionCoordinator(b, HeadElectionCoordinator.Role.FOLLOWER, 1L, a, 0L, 1_000L);
        threePeers.updateRoster(List.of(source(a, "A", 5001, true), source(b, "B", 5002, true), source(c, "C", 5003, true)), a);
        assertEquals(2, threePeers.quorumSize());
        assertTrue(threePeers.shouldStartElection(10_000_000_000L));

        var fourPeers = new HeadElectionCoordinator(b, HeadElectionCoordinator.Role.FOLLOWER, 1L, a, 0L, 1_000L);
        fourPeers.updateRoster(List.of(source(a, "A", 5001, true), source(b, "B", 5002, true), source(c, "C", 5003, true), source(d, "D", 5004, true)), a);
        assertEquals(3, fourPeers.quorumSize());

        var fivePeers = new HeadElectionCoordinator(b, HeadElectionCoordinator.Role.FOLLOWER, 1L, a, 0L, 1_000L);
        fivePeers.updateRoster(List.of(source(a, "A", 5001, true), source(b, "B", 5002, true), source(c, "C", 5003, true), source(d, "D", 5004, true), source(e, "E", 5005, true)), a);
        assertEquals(3, fivePeers.quorumSize());
    }

    @Test
    void rejectsUnknownMembersDoubleVotesAndActiveLeaderInterruptions() {
        String a = "a".repeat(64), b = "b".repeat(64), c = "c".repeat(64), rogue = "f".repeat(64);
        long now = 1_000_000_000L;
        var voter = new HeadElectionCoordinator(c, HeadElectionCoordinator.Role.FOLLOWER, 1L, a, now, 2_000L);
        voter.updateRoster(List.of(source(a, "A", 5001, true), source(b, "B", 5002, true), source(c, "C", 5003, true)), a);

        assertEquals("LEADER_ACTIVE", voter.onVoteRequest(b, 2L, now + 100_000_000L).reason());

        long afterGrace = now + 3_000_000_000L;
        assertEquals("UNKNOWN_MEMBER", voter.onVoteRequest(rogue, 2L, afterGrace).reason());
        var first = voter.onVoteRequest(b, 2L, afterGrace);
        assertTrue(first.granted());
        assertTrue(voter.onVoteRequest(b, 2L, afterGrace).granted());
        assertFalse(voter.onVoteRequest(c, 2L, afterGrace).granted());
        assertEquals("ALREADY_VOTED", voter.onVoteRequest(c, 2L, afterGrace).reason());
        assertEquals("STALE_TERM", voter.onVoteRequest(b, 1L, afterGrace).reason());
        var elected = voter.onLeaderElected(b, 2L, afterGrace);
        assertTrue(elected.accepted(), "Winner of voted term must be accepted even if previous leaderPin was A");
        assertEquals("TERM_CONFLICT", voter.onLeaderElected(c, 2L, afterGrace).reason());
    }

    @Test
    void fencesOldLeaderAndSupportsTwoPeerControlledHandoff() {
        String a = "a".repeat(64), b = "b".repeat(64);
        long now = 1_000_000_000L;
        var oldHead = new HeadElectionCoordinator(a, HeadElectionCoordinator.Role.LEADER, 1L, a, now, 2_000L);
        oldHead.updateRoster(List.of(source(a, "A", 5001, true), source(b, "B", 5002, true)), a);

        var stale = oldHead.onLeaderElected(b, 0L, now);
        assertFalse(stale.accepted());

        var update = oldHead.onLeaderElected(b, 2L, now);
        assertTrue(update.accepted());
        assertTrue(update.steppedDown());
        assertEquals(HeadElectionCoordinator.Role.FOLLOWER, oldHead.role());
        assertEquals(2L, oldHead.term());
        assertEquals(b, oldHead.leaderPin());

        var follower = new HeadElectionCoordinator(b, HeadElectionCoordinator.Role.FOLLOWER, 1L, a, now, 2_000L);
        follower.updateRoster(List.of(source(a, "A", 5001, true), source(b, "B", 5002, true)), a);
        assertFalse(follower.onHandoff(b, b, 2L, now).accepted());
        var handoff = follower.onHandoff(a, b, 2L, now);
        assertTrue(handoff.accepted());
        assertEquals(HeadElectionCoordinator.Role.LEADER, follower.role());
        assertEquals(2L, follower.term());
    }

    @Test
    void discoveryPrefersHigherTermAndPreventsStaleHeadClosedFromErasingNewLeader() throws Exception {
        String sessionId = UUID.randomUUID().toString();
        String oldPin = "1".repeat(64);
        String newPin = "2".repeat(64);
        try (var oldHead = new AppDiscoveryService(0);
             var newHead = new AppDiscoveryService(oldHead.port());
             var listener = new AppDiscoveryService(oldHead.port())) {
            var adTerm1 = new SessionAdvertisement(sessionId, "Demo", "OldHead", "repo", oldPin,
                List.of("127.0.0.1"), 11111, 11112, 0, "BRANCH_INTEGRATION", 10L, System.currentTimeMillis(), 1L);
            var adTerm2 = new SessionAdvertisement(sessionId, "Demo", "NewHead", "repo", newPin,
                List.of("127.0.0.1"), 22222, 22223, 0, "BRANCH_INTEGRATION", 5L, System.currentTimeMillis(), 2L);

            oldHead.publish(adTerm1);
            listener.query();
            long until = System.nanoTime() + 5_000_000_000L;
            while (listener.sessions().isEmpty() && System.nanoTime() < until) Thread.sleep(50);
            assertEquals(1, listener.sessions().size());
            assertEquals(oldPin, listener.sessions().getFirst().pin());

            newHead.publish(adTerm2);
            listener.query();
            until = System.nanoTime() + 5_000_000_000L;
            while (System.nanoTime() < until) {
                var cur = listener.sessions();
                if (!cur.isEmpty() && cur.getFirst().term() == 2L) break;
                Thread.sleep(50);
            }
            assertEquals(1, listener.sessions().size());
            assertEquals(newPin, listener.sessions().getFirst().pin());
            assertEquals(2L, listener.sessions().getFirst().term());

            // Closing old head (term 1) must not remove term 2 advertisement
            oldHead.close();
            Thread.sleep(200);
            assertEquals(1, listener.sessions().size());
            assertEquals(newPin, listener.sessions().getFirst().pin());
        }
    }

    @Test
    void preVoteDoesNotInflateTermAndRejectsActiveLeaderOrStaleCandidate() {
        String a = "a".repeat(64), b = "b".repeat(64), c = "c".repeat(64);
        long now = 1_000_000_000L;
        var voter = new HeadElectionCoordinator(c, HeadElectionCoordinator.Role.FOLLOWER, 1L, a, now, 2_000L);
        voter.updateRoster(List.of(source(a, "A", 5001, true), source(b, "B", 5002, true), source(c, "C", 5003, true)), a);

        assertEquals("LEADER_ACTIVE", voter.onPreVoteRequest(b, 2L, now + 100_000_000L).reason());
        assertEquals(1L, voter.term());

        long afterGrace = now + 3_000_000_000L;
        assertEquals("STALE_TERM", voter.onPreVoteRequest(b, 1L, afterGrace).reason());
        var preOk = voter.onPreVoteRequest(b, 2L, afterGrace);
        assertTrue(preOk.granted());
        assertEquals(1L, voter.term());
        assertEquals(0L, voter.votedTerm());
        assertEquals("", voter.votedFor());

        voter.recordPreVoteFailure(afterGrace);
        assertEquals(1L, voter.term());
        assertEquals(HeadElectionCoordinator.Role.FOLLOWER, voter.role());
    }
}
