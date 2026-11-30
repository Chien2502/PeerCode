package vn.peercode.integration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.MergeCommand;
import org.eclipse.jgit.api.ResetCommand;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.merge.MergeStrategy;
import org.eclipse.jgit.merge.ResolveMerger;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.treewalk.TreeWalk;

import vn.peercode.bootstrap.GitBundleService;
import vn.peercode.branch.BranchCheckpoint;
import vn.peercode.branch.BranchWorkspaceInspector;
import vn.peercode.domain.model.RelativeProjectPath;

/**
 * Repository merges use actual commit ancestry, entirely in an app-owned
 * checkout.
 */
public final class RepositoryIntegrationEngine {

    @FunctionalInterface
    public interface BundleProvider {

        Path get(BranchCheckpoint c) throws IOException;
    }

    public static String inputKey(List<BranchCheckpoint> inputs) {
        return BranchWorkspaceInspector.hash(inputs.stream().sorted(Comparator.comparing(BranchCheckpoint::sourceKey).thenComparing(BranchCheckpoint::id)).map(c -> c.sourceKey() + ":" + c.id()).reduce("", (a, b) -> a + "\n" + b));
    }

    public IntegrationRun integrate(Path runs, List<BranchCheckpoint> inputs, BundleProvider bundles, String url, long generation) throws IOException {
        if (inputs.isEmpty() || inputs.size() > 8) {
            throw new IOException("Chọn 1–8 nguồn");
        }
        inputs = inputs.stream().sorted(Comparator.comparing(BranchCheckpoint::sourceKey)).toList();
        String id = UUID.randomUUID().toString();
        Path repo = runs.resolve(id).resolve("repository");
        var run = new IntegrationRun(id, generation, inputKey(inputs), "RUNNING", "", "", repo, inputs, 0, List.of(), List.of(), "Đang nhập checkpoint", System.currentTimeMillis());
        run.save();
        try (var git = Git.init().setDirectory(repo.toFile()).call()) {
            var config = git.getRepository().getConfig();
            config.setString("user", null, "name", "PeerCode Integration");
            config.setString("user", null, "email", "integration@peercode.invalid");
            config.setBoolean("core", null, "autocrlf", false);
            config.setString("merge", null, "conflictStyle", "merge");
            config.save();
            for (var c : inputs) {
                GitBundleService.checkCancelled();
                Path bundle = bundles.get(c);
                if (Files.size(bundle) != c.size() || !GitBundleService.hash(bundle).equals(c.hash())) {
                    throw new IOException("Checkpoint bundle hash/size mismatch");
                }
                String ref = "refs/peercode/inputs/" + c.id();
                git.fetch().setRemote(bundle.toAbsolutePath().toString()).setRefSpecs(new RefSpec("+" + GitBundleService.REF + ":" + ref)).setProgressMonitor(GitBundleService.monitor(s -> {
                })).call();
                if (!c.tip().equals(git.getRepository().resolve(ref).name())) {
                    throw new IOException("Checkpoint tip mismatch");
                }
                validateTree(git.getRepository(), c.tip());
            }
            String target = commonBase(git.getRepository(), inputs);
            git.checkout().setCreateBranch(true).setName("peercode/integration/" + id).setStartPoint(target).call();
            List<String> pairs = preflight(git.getRepository(), inputs);
            run = run.state("RUNNING", target, target, 0, List.of(), pairs, "Đang merge");
            run.save();
            return continueMerges(git, run);
        } catch (Exception e) {
            boolean interrupted = e instanceof java.io.InterruptedIOException || Thread.currentThread().isInterrupted();
            if (interrupted) {
                Thread.interrupted();
            }
            String message = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
            String status = interrupted ? "INTERRUPTED" : message.startsWith("WAITING_ARTIFACT:") ? "WAITING_ARTIFACT" : "BLOCKED";
            run = run.state(status, run.target(), run.commit(), run.completed(), run.conflicts(), run.pairwise(), message);
            try {
                run.save();
                return run;
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();

                }
            }
        }
    }

    private IntegrationRun continueMerges(Git git, IntegrationRun run) throws Exception {
        for (int i = run.completed(); i < run.inputs().size(); i++) {
            GitBundleService.checkCancelled();
            var c = run.inputs().get(i);
            var result = git.merge().include(ObjectId.fromString(c.tip())).setStrategy(MergeStrategy.RECURSIVE)
                    .setFastForward(MergeCommand.FastForwardMode.NO_FF).setMessage("PeerCode checkpoint " + c.id()).call();
            String commit = git.getRepository().resolve("HEAD").name();
            if (!result.getMergeStatus().isSuccessful()) {
                var paths = new TreeSet<String>();
                if (result.getConflicts() != null) {
                    paths.addAll(result.getConflicts().keySet());
                }
                if (result.getFailingPaths() != null) {
                    paths.addAll(result.getFailingPaths().keySet());
                }
                var index = git.getRepository().readDirCache();
                for (int n = 0; n < index.getEntryCount(); n++) {
                    if (index.getEntry(n).getStage() != 0) {
                        paths.add(index.getEntry(n).getPathString());
                    }
                }
                boolean treeConflict = hasFileDirectoryConflict(git.getRepository(), commit, c.tip(), paths);
                boolean resolvable = result.getMergeStatus() == org.eclipse.jgit.api.MergeResult.MergeStatus.CONFLICTING && !paths.isEmpty() && !treeConflict;
                run = run.state(resolvable ? "CONFLICT" : "BLOCKED", run.target(), commit, i, visibleConflicts(paths), run.pairwise(), result.getMergeStatus() + " · " + paths.size() + " paths; " + (resolvable ? "hiển thị tối đa 1000 đường dẫn / 48 KiB" : "Git chưa thể ghép; xử lý ở nhánh nguồn rồi Save/commit lại"));
                run.save();
                return run;
            }
            validateTree(git.getRepository(), commit);
            if (!git.status().call().isClean()) {
                git.reset().setMode(ResetCommand.ResetType.HARD).call();
            }
            run = run.state("RUNNING", run.target(), commit, i + 1, List.of(), run.pairwise(), "Đang merge");
            run.save();
        }
        run = run.state("CLEAN", run.target(), git.getRepository().resolve("HEAD").name(), run.inputs().size(), List.of(), run.pairwise(), "Đã ghép các checkpoint đã công bố; xem phạm vi từng nguồn. Không kiểm tra build/API");
        run.save();
        return run;
    }

    public IntegrationRun resolve(IntegrationRun run, String path, byte[] bytes) throws IOException {
        if (!run.status().equals("CONFLICT") || !run.conflicts().contains(path)) {
            throw new IOException("Không thuộc conflict của run");
        }
        new RelativeProjectPath(path);
        Path file = run.repository().resolve(path).normalize();
        if (!file.startsWith(run.repository()) || Files.isSymbolicLink(file)) {
            throw new IOException("Invalid resolution path");
        }
        if (bytes != null && bytes.length > 10 * 1024 * 1024) {
            throw new IOException("Resolution vượt 10 MiB");
        }
        try (var git = Git.open(run.repository().toFile())) {
            Path repoRoot = run.repository().toAbsolutePath().normalize();
            if (bytes == null) {
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    deleteDirectoryRecursively(file, repoRoot);
                } else {
                    Files.deleteIfExists(file);
                }
                removeIndexEntry(git.getRepository(), path);
            } else {
                Path rel = repoRoot.relativize(file);
                Path cursor = repoRoot;
                for (int i = 0; i < rel.getNameCount() - 1; i++) {
                    cursor = cursor.resolve(rel.getName(i));
                    if (Files.isSymbolicLink(cursor)) {
                        throw new IOException("Invalid resolution path");
                    }
                    if (Files.isRegularFile(cursor, LinkOption.NOFOLLOW_LINKS)) {
                        Files.delete(cursor);
                        String relParent = repoRoot.relativize(cursor).toString().replace('\\', '/');
                        removeIndexEntry(git.getRepository(), relParent);
                    }
                }
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    deleteDirectoryRecursively(file, repoRoot);
                    removeIndexEntry(git.getRepository(), path);
                }
                Files.createDirectories(file.getParent());
                Files.write(file, bytes);
                git.add().addFilepattern(path).call();
            }
            var remaining = git.status().call().getConflicting();
            if (!remaining.isEmpty()) {
                var updated = run.state("CONFLICT", run.target(), run.commit(), run.completed(), visibleConflicts(remaining), run.pairwise(), "Đã xử lý một file · còn " + remaining.size() + " paths");
                updated.save();
                return updated;
            }
            git.commit().setMessage("PeerCode resolution " + run.id()).call();
            validateTree(git.getRepository(), git.getRepository().resolve("HEAD").name());
            var resumed = run.state("RUNNING", run.target(), git.getRepository().resolve("HEAD").name(), run.completed() + 1, List.of(), run.pairwise(), "Tiếp tục sau resolution");
            resumed.save();
            return continueMerges(git, resumed);
        } catch (Exception e) {
            if (e instanceof IOException io) {
                throw io;

            }
            throw new IOException("Không hoàn tất resolution: " + e.getMessage(), e);
        }
    }

    private static void removeIndexEntry(Repository repo, String exactPath) throws IOException {
        var dc = repo.lockDirCache();
        try {
            var builder = dc.builder();
            for (int i = 0; i < dc.getEntryCount(); i++) {
                var entry = dc.getEntry(i);
                if (!entry.getPathString().equals(exactPath)) {
                    builder.add(entry);
                }
            }
            builder.commit();
        } finally {
            dc.unlock();
        }
    }

    private static void deleteDirectoryRecursively(Path dir, Path repoRoot) throws IOException {
        Path base = repoRoot.toRealPath();
        if (!dir.toRealPath().startsWith(base)) {
            throw new IOException("Invalid resolution path");
        }
        try (var paths = Files.walk(dir)) {
            var entries = paths.toList();
            for (Path p : entries) {
                if (Files.isSymbolicLink(p) || !p.toRealPath().startsWith(base) || !p.toRealPath().equals(p.toAbsolutePath().normalize())) {
                    throw new IOException("Invalid resolution path");
                }
            }
            for (Path p : entries.reversed()) {
                var dos = Files.getFileAttributeView(p, java.nio.file.attribute.DosFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
                if (dos != null && dos.readAttributes().isReadOnly()) {
                    dos.setReadOnly(false);
                }
                Files.deleteIfExists(p);
            }
        }
    }

    private static boolean hasFileDirectoryConflict(Repository repo, String headCommit, String tipCommit, Collection<String> paths) throws IOException {
        try (var walk = new RevWalk(repo)) {
            var headTree = walk.parseCommit(ObjectId.fromString(headCommit)).getTree();
            var tipTree = walk.parseCommit(ObjectId.fromString(tipCommit)).getTree();
            for (String path : paths) {
                if (isDirectory(repo, headTree, path) || isDirectory(repo, tipTree, path)) {
                    return true;
                }
                for (int slash = path.indexOf('/'); slash > 0; slash = path.indexOf('/', slash + 1)) {
                    String ancestor = path.substring(0, slash);
                    if (isRegularEntry(repo, headTree, ancestor) || isRegularEntry(repo, tipTree, ancestor)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private static boolean isDirectory(Repository repo, RevTree tree, String path) throws IOException {
        try (var tw = TreeWalk.forPath(repo, path, tree)) {
            return tw != null && tw.getFileMode(0).equals(FileMode.TREE);
        }
    }

    private static boolean isRegularEntry(Repository repo, RevTree tree, String path) throws IOException {
        try (var tw = TreeWalk.forPath(repo, path, tree)) {
            return tw != null && !tw.getFileMode(0).equals(FileMode.TREE);
        }
    }

    private static List<String> preflight(Repository repo, List<BranchCheckpoint> inputs) throws IOException {
        var pairs = new ArrayList<String>();
        for (int i = 0; i < inputs.size(); i++) {
            for (int j = i + 1; j < inputs.size(); j++) {
                GitBundleService.checkCancelled();
                var a = inputs.get(i);
                var b = inputs.get(j);
                var merger = (ResolveMerger) MergeStrategy.RECURSIVE.newMerger(repo, true);
                try {
                    boolean clean = merger.merge(ObjectId.fromString(a.tip()), ObjectId.fromString(b.tip()));
                    var unmerged = merger.getUnmergedPaths() == null ? List.<String>of() : merger.getUnmergedPaths();
                    String detail = clean ? "CLEAN" : "CONFLICT · " + unmerged.size() + " paths · " + unmerged.stream().limit(3).map(p -> p.substring(0, Math.min(p.length(), 160))).toList();
                    pairs.add(a.name() + "/" + a.branch() + " ↔ " + b.name() + "/" + b.branch() + ": " + detail);
                } catch (IOException e) {
                    String message = Objects.toString(e.getMessage(), "Merge unavailable");
                    pairs.add(a.name() + " ↔ " + b.name() + ": UNSUPPORTED " + message.substring(0, Math.min(message.length(), 512)));
                }
            }

        }
        return List.copyOf(pairs);
    }

    private static List<String> visibleConflicts(Collection<String> paths) {
        var result = new ArrayList<String>();
        int bytes = 0;
        for (String path : new TreeSet<>(paths)) {
            int length = path.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if (result.size() >= 1000 || bytes + length > 48 * 1024) {
                break;
            }
            result.add(path);
            bytes += length;
        }
        return List.copyOf(result);
    }

    private static String commonBase(Repository repo, List<BranchCheckpoint> inputs) throws IOException {
        var tips = inputs.stream().map(BranchCheckpoint::head).distinct().toList();
        if (tips.size() == 1) {
            return tips.getFirst();
        }
        try (var walk = new RevWalk(repo)) {
            walk.setRevFilter(RevFilter.MERGE_BASE);
            for (String tip : tips) {
                walk.markStart(walk.parseCommit(ObjectId.fromString(tip)));
            }
            var bases = new ArrayList<String>();
            for (var c : walk) {
                GitBundleService.checkCancelled();
                bases.add(c.name());
                if (bases.size() > 1) {
                    break;

                }
            }
            if (bases.isEmpty()) {
                throw new IOException("Không có tổ tiên chung; không merge lịch sử không liên quan");
            }
            if (bases.size() != 1) {
                throw new IOException("Nhiều merge base chưa được hỗ trợ cho target tự động");
            }
            return bases.getFirst();
        }
    }

    public static void validateTree(Repository repo, String commit) throws IOException {
        long total = 0;
        Set<String> names = new HashSet<>();
        try (var walk = new RevWalk(repo); var tree = new TreeWalk(repo)) {
            tree.addTree(walk.parseCommit(ObjectId.fromString(commit)).getTree());
            tree.setRecursive(true);
            while (tree.next()) {
                GitBundleService.checkCancelled();
                String path = tree.getPathString();
                new RelativeProjectPath(path);
                if (Arrays.stream(path.split("/")).anyMatch(p -> p.equalsIgnoreCase(".git") || p.equalsIgnoreCase(".peercode"))
                        || !names.add(path.toLowerCase(Locale.ROOT)) || tree.getFileMode(0).equals(FileMode.GITLINK) || tree.getFileMode(0).equals(FileMode.SYMLINK)) {
                    throw new IOException("Unsupported Git path/mode: " + path);
                }
                var object = repo.open(tree.getObjectId(0));
                total += object.getSize();
                if (total > GitBundleService.MAX_WORKSPACE || names.size() > 100000) {
                    throw new IOException("Tree vượt integration budget");
                }
                if (object.getSize() < 512) {
                    String value = new String(object.getBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    if (value.startsWith("version https://git-lfs.github.com/spec/v1")) {
                        throw new IOException("LFS pointer chưa materialize: " + path);
                    }
                }
            }
        }
    }
}
