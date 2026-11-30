package vn.peercode.runtime;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Multi-JVM verification of quorum head failover, fencing of returning old head, and controlled handoff. */
class BranchHeadFailoverProcessTest {
    @TempDir
    Path dir;

    private static void commit(Git git, String msg) throws Exception {
        git.add().addFilepattern(".").call();
        git.commit().setMessage(msg).setAuthor("Test", "test@example.invalid").setCommitter("Test", "test@example.invalid").call();
    }

    private record RoleInfo(String role, long term, String headPin, String network) {}

    private static RoleInfo parseRole(String statusOut) {
        String network = "";
        for (String line : statusOut.lines().toList()) {
            if (line.startsWith("NETWORK ")) network = line.substring(8);
            if (line.startsWith("ROLE ")) {
                String[] parts = line.split(" ");
                return new RoleInfo(parts[1], Long.parseLong(parts[2]), parts[3], network);
            }
        }
        throw new AssertionError("Missing ROLE in status: " + statusOut);
    }

    private static List<String> parseSources(String statusOut) {
        return statusOut.lines().filter(l -> l.startsWith("SOURCE ")).toList();
    }

    private static void waitRun(BranchChild head, String state, int count) throws Exception {
        long until = System.nanoTime() + 25_000_000_000L;
        String last = "";
        while (System.nanoTime() < until) {
            head.command("tick");
            last = head.command("status");
            if (last.matches("(?s).*RUN [^ ]+ " + state + " " + count + " [0-9]+ false false.*")) return;
            Thread.sleep(150);
        }
        fail("Did not reach " + state + " " + count + ": " + last + "\n" + head.command("activity"));
    }

    @Test
    void fourJvmHeadCrashElectsNewHeadAndFencesReturningOldHead() throws Exception {
        String url = "https://github.com/test/failover-" + dir.getFileName() + ".git";
        Path seed = dir.resolve("seed");
        String base;
        try (var git = Git.init().setDirectory(seed.toFile()).call()) {
            Files.writeString(seed.resolve(".gitattributes"), "* -text\n");
            Files.writeString(seed.resolve(".gitignore"), ".peercode/\n");
            Files.writeString(seed.resolve("shared.txt"), "base\n");
            commit(git, "base");
            base = git.getRepository().resolve("HEAD").name();
        }

        var roots = new ArrayList<Path>();
        var indices = new ArrayList<byte[]>();
        var heads = new ArrayList<String>();
        for (int i = 0; i < 4; i++) {
            Path p = dir.resolve("P" + i);
            roots.add(p);
            try (var git = Git.cloneRepository().setURI(seed.toString()).setDirectory(p.toFile()).call()) {
                var config = git.getRepository().getConfig();
                config.setString("remote", "origin", "url", url);
                config.save();
                git.checkout().setCreateBranch(true).setName("feature/" + i).setStartPoint(base).call();
                Files.writeString(p.resolve("peer" + i + ".txt"), "committed " + i + "\n");
                commit(git, "feature " + i);
                heads.add(git.getRepository().resolve("HEAD").name());
            }
            indices.add(Files.readAllBytes(p.resolve(".git/index")));
        }

        BranchChild headA = new BranchChild("branch-create", roots.get(0), "A", url);
        BranchChild b = null, c = null, d = null;
        BranchChild restartedA = null;
        try {
            b = new BranchChild("branch-join", roots.get(1), "B", url);
            c = new BranchChild("branch-join", roots.get(2), "C", url);
            d = new BranchChild("branch-join", roots.get(3), "D", url);

            // Ensure all peers settle and exchange roster/controlPorts
            for (int i = 0; i < 2; i++) {
                headA.command("tick");
                b.command("tick");
                c.command("tick");
                d.command("tick");
            }
            waitRun(headA, "CLEAN", 4);
            String initialHeadPin = headA.id;

            // Simulate sudden crash / network drop of Head A
            headA.killForcibly();

            // Wait for remaining 3 peers (quorum 3/4) to elect exactly 1 new head at term >= 2
            long deadline = System.nanoTime() + 25_000_000_000L;
            BranchChild elected = null;
            List<BranchChild> followers = List.of();
            long electedTerm = 1L;
            List<BranchChild> survivors = List.of(b, c, d);
            while (System.nanoTime() < deadline) {
                for (var peer : survivors) {
                    try { peer.command("tick"); } catch (Exception ignored) {}
                }
                var roles = new ArrayList<RoleInfo>();
                for (var peer : survivors) roles.add(parseRole(peer.command("status")));
                var hostIndices = new ArrayList<Integer>();
                for (int i = 0; i < survivors.size(); i++) {
                    if ("HOST".equals(roles.get(i).role()) && roles.get(i).term() >= 2L) hostIndices.add(i);
                }
                if (hostIndices.size() == 1) {
                    BranchChild candidate = survivors.get(hostIndices.getFirst());
                    long term = roles.get(hostIndices.getFirst()).term();
                    var others = new ArrayList<BranchChild>();
                    boolean allSynced = true;
                    for (int i = 0; i < survivors.size(); i++) {
                        if (i == hostIndices.getFirst()) continue;
                        var r = roles.get(i);
                        if (!"GUEST".equals(r.role()) || r.term() != term || !candidate.id.equals(r.headPin()) || !"ACTIVE".equals(r.network())) {
                            allSynced = false;
                            break;
                        }
                        others.add(survivors.get(i));
                    }
                    if (allSynced) {
                        elected = candidate;
                        followers = others;
                        electedTerm = term;
                        break;
                    }
                }
                Thread.sleep(250);
            }
            if (elected == null) {
                var diag = new StringBuilder();
                for (int i = 0; i < survivors.size(); i++) {
                    diag.append("\n--- SURVIVOR ").append(i).append(" ---\n");
                    try { diag.append(survivors.get(i).command("status")); } catch (Exception e) { diag.append("status err: ").append(e.getMessage()); }
                    try { diag.append(survivors.get(i).command("activity")); } catch (Exception e) { diag.append("activity err: ").append(e.getMessage()); }
                }
                fail("Quorum of 3/4 survivors must elect exactly one new head" + diag);
            }
            assertEquals(2, followers.size());
            assertTrue(electedTerm >= 2L);

            // Deselect crashed A so the new head produces CLEAN 3/3 with new changes
            String electedStatus = elected.command("status");
            String sourceKeyA = parseSources(electedStatus).stream()
                .filter(l -> l.contains(" feature/0 "))
                .map(l -> l.split(" ")[1])
                .findFirst().orElseThrow(() -> new AssertionError("Missing A in sources: " + electedStatus));
            assertFalse(elected.command("select " + sourceKeyA + " false").contains("ERROR"));

            int followerIdx = followers.getFirst() == b ? 1 : followers.getFirst() == c ? 2 : 3;
            Files.writeString(roots.get(followerIdx).resolve("after-failover.txt"), "saved after failover\n");
            followers.getFirst().command("tick");
            waitRun(elected, "CLEAN", 3);

            String preview = followers.get(1).command("preview");
            assertFalse(preview.contains("ERROR"), preview);
            Path previewFolder = Path.of(preview.lines().filter(l -> l.startsWith("PREVIEW_FOLDER ")).findFirst().orElseThrow().substring(15));
            assertEquals("saved after failover\n", Files.readString(previewFolder.resolve("after-failover.txt")));

            // Restart old Head A: it must discover higher term and step down as GUEST (fenced)
            restartedA = new BranchChild("branch-create", roots.get(0), "A", url);
            RoleInfo roleA = parseRole(restartedA.command("status"));
            assertEquals("GUEST", roleA.role(), "Returning old head must step down to GUEST");
            assertEquals(electedTerm, roleA.term());
            assertEquals(elected.id, roleA.headPin());

            // Re-enable A and send new draft from A -> CLEAN 4/4 under new head
            assertFalse(elected.command("select " + sourceKeyA + " true").contains("ERROR"));
            Files.writeString(roots.get(0).resolve("old-head-rejoined.txt"), "from old head\n");
            restartedA.command("tick");
            waitRun(elected, "CLEAN", 4);

            preview = restartedA.command("preview");
            assertFalse(preview.contains("ERROR"), preview);
            previewFolder = Path.of(preview.lines().filter(l -> l.startsWith("PREVIEW_FOLDER ")).findFirst().orElseThrow().substring(15));
            assertEquals("saved after failover\n", Files.readString(previewFolder.resolve("after-failover.txt")));
            assertEquals("from old head\n", Files.readString(previewFolder.resolve("old-head-rejoined.txt")));

            for (int i = 0; i < 4; i++) {
                assertArrayEquals(indices.get(i), Files.readAllBytes(roots.get(i).resolve(".git/index")));
                try (var git = Git.open(roots.get(i).toFile())) {
                    assertEquals(heads.get(i), git.getRepository().resolve("HEAD").name());
                }
            }
        } finally {
            for (var child : new BranchChild[]{restartedA, d, c, b, headA}) {
                if (child != null) try { child.close(); } catch (Exception ignored) {}
            }
        }
    }

    @Test
    void twoPeerControlledHandoffTransfersLeadershipCleanly() throws Exception {
        String url = "https://github.com/test/handoff-" + dir.getFileName() + ".git";
        Path seed = dir.resolve("seed");
        String base;
        try (var git = Git.init().setDirectory(seed.toFile()).call()) {
            Files.writeString(seed.resolve(".gitattributes"), "* -text\n");
            Files.writeString(seed.resolve(".gitignore"), ".peercode/\n");
            Files.writeString(seed.resolve("base.txt"), "base\n");
            commit(git, "base");
            base = git.getRepository().resolve("HEAD").name();
        }
        Path aRoot = dir.resolve("A"), bRoot = dir.resolve("B");
        for (int i = 0; i < 2; i++) {
            Path p = i == 0 ? aRoot : bRoot;
            try (var git = Git.cloneRepository().setURI(seed.toString()).setDirectory(p.toFile()).call()) {
                var config = git.getRepository().getConfig();
                config.setString("remote", "origin", "url", url);
                config.save();
                git.checkout().setCreateBranch(true).setName("branch-" + i).setStartPoint(base).call();
                Files.writeString(p.resolve("p" + i + ".txt"), "p" + i + "\n");
                commit(git, "p" + i);
            }
        }

        try (var a = new BranchChild("branch-create", aRoot, "A", url);
             var b = new BranchChild("branch-join", bRoot, "B", url)) {
            a.command("tick");
            b.command("tick");
            waitRun(a, "CLEAN", 2);

            String handoffOut = a.command("handoff " + b.id);
            assertFalse(handoffOut.contains("ERROR"), handoffOut);

            a.command("tick");
            b.command("tick");
            RoleInfo roleA = parseRole(a.command("status"));
            RoleInfo roleB = parseRole(b.command("status"));
            assertEquals("HOST", roleB.role());
            assertEquals(2L, roleB.term());
            assertEquals("GUEST", roleA.role());
            assertEquals(2L, roleA.term());
            assertEquals(b.id, roleA.headPin());

            Files.writeString(aRoot.resolve("handed-off.txt"), "after handoff\n");
            a.command("tick");
            waitRun(b, "CLEAN", 2);

            String preview = a.command("preview");
            assertFalse(preview.contains("ERROR"), preview);
            Path folder = Path.of(preview.lines().filter(l -> l.startsWith("PREVIEW_FOLDER ")).findFirst().orElseThrow().substring(15));
            assertEquals("after handoff\n", Files.readString(folder.resolve("handed-off.txt")));
        }
    }

    private static final class BranchChild implements AutoCloseable {
        final Process process;
        final BufferedWriter input;
        final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        final String id;
        boolean closed;

        BranchChild(String mode, Path project, String name, String url) throws Exception {
            String cp = System.getProperty("jdk.module.path", "") + java.io.File.pathSeparator
                + System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
            var args = List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dpeercode.failover.timeoutMs=1800",
                "-cp", cp,
                "vn.peercode.BranchIntegrationCli",
                mode, "--project", project.toString(), "--name", name, "--url", url
            );
            process = new ProcessBuilder(args).redirectErrorStream(true).start();
            input = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            Thread.ofVirtual().start(() -> {
                try (var reader = process.inputReader(StandardCharsets.UTF_8)) {
                    for (String line; (line = reader.readLine()) != null; ) lines.add(line);
                } catch (IOException ignored) {}
            });
            long deadline = System.nanoTime() + 20_000_000_000L;
            StringBuilder log = new StringBuilder();
            while (System.nanoTime() < deadline) {
                String line = lines.poll(1, TimeUnit.SECONDS);
                if (line != null) {
                    log.append(line).append('\n');
                    if (line.startsWith("READY ")) {
                        id = line.split(" ")[1];
                        return;
                    }
                }
                if (!process.isAlive()) break;
            }
            process.destroyForcibly();
            throw new IOException("Branch peer did not start: " + log);
        }

        String command(String command) throws Exception {
            input.write(command);
            input.newLine();
            input.flush();
            long deadline = System.nanoTime() + 30_000_000_000L;
            StringBuilder out = new StringBuilder();
            while (System.nanoTime() < deadline) {
                String line = lines.poll(1, TimeUnit.SECONDS);
                if (line == null) {
                    if (!process.isAlive()) throw new IOException("Peer exited: " + out);
                    continue;
                }
                out.append(line).append('\n');
                if (line.startsWith("DONE ") || line.startsWith("ERROR ")) return out.toString();
            }
            throw new IOException("Command timed out: " + command + " " + out);
        }

        void killForcibly() throws Exception {
            closed = true;
            process.destroyForcibly();
            process.waitFor(10, TimeUnit.SECONDS);
        }

        @Override
        public void close() throws Exception {
            if (closed) return;
            closed = true;
            if (process.isAlive()) {
                try {
                    input.write("quit\n");
                    input.flush();
                } catch (IOException ignored) {}
                if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly();
            }
        }
    }
}
