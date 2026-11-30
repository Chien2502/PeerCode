package vn.peercode.branch;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.treewalk.FileTreeIterator;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.PathFilterGroup;
import org.eclipse.jgit.util.io.EolStreamTypeUtil;

import vn.peercode.bootstrap.GitBundleService;
import vn.peercode.domain.model.RelativeProjectPath;
import vn.peercode.integration.RepositoryIntegrationEngine;
import vn.peercode.workspace.ProjectFilePolicy;

/**
 * Saved-draft trees/commits are written only to a private bare object
 * repository.
 */
public final class CheckpointCaptureService {

    private final Path root, cache;
    private final String owner, name;
    private BranchCheckpoint last;
    private String lastGuard = "";
    private long generation;

    public CheckpointCaptureService(Path root, Path cache, String owner, String name) throws IOException {
        this.root = root;
        this.cache = cache;
        this.owner = owner;
        this.name = name;
        Files.createDirectories(cache.resolve("artifacts"));
        Path counter = cache.resolve("generation");
        if (Files.isRegularFile(counter)) {
            generation = Long.parseLong(Files.readString(counter));
        }
        Path saved = cache.resolve("checkpoint.bin");
        if (Files.isRegularFile(saved)) {
            var m = new LinkedHashMap<>(vn.peercode.session.MetadataWire.decode(Files.readAllBytes(saved)));
            String key = m.remove("captureKey");
            var previous = BranchCheckpoint.from(m);
            Path bundle = artifact(previous);
            if (previous.owner().equals(owner) && Files.isRegularFile(bundle) && Files.size(bundle) == previous.size() && GitBundleService.hash(bundle).equals(previous.hash())) {
                last = previous;
                lastGuard = key;
                generation = Math.max(generation, previous.generation());
            }
        }
    }

    private record Draft(Map<String, byte[]> files, String fingerprint, int excluded) {}

    public synchronized BranchCheckpoint capture() throws IOException {
        var state = new BranchWorkspaceInspector().inspect(root);
        if (!state.ready()) {
            throw new IOException("Git đang chờ: " + state.description());
        }
        var draft = readDraft(state);
        String key = BranchWorkspaceInspector.hash(state.branch() + state.head() + state.guard() + draft.fingerprint());
        if (last != null && lastGuard.equals(key)) {
            return last;
        }
        BranchCacheMaintenance.check(cache, BranchCacheMaintenance.DEFAULT_LIMIT);
        long next = ++generation;
        Files.writeString(cache.resolve("generation"), Long.toString(next));
        String id = BranchWorkspaceInspector.hash(owner + state.workspaceId() + key + next);
        Path bundle = cache.resolve("artifacts").resolve(id + ".bundle");
        String tip = state.head();
        if (draft.files().isEmpty()) {
            GitBundleService.exportBundle(root, tip, bundle);
        } else {
            Path baseline = cache.resolve("base.bundle");
            GitBundleService.exportBundle(root, state.head(), baseline);
            tip = writeDraft(state, draft, baseline);
            GitBundleService.exportBundle(cache.resolve("source.git"), tip, bundle);
        }
        var after = new BranchWorkspaceInspector().inspect(root);
        var check = readDraft(after);
        if (!state.guard().equals(after.guard()) || !draft.fingerprint().equals(check.fingerprint())) {
            Files.deleteIfExists(bundle);
            throw new IOException("File/Git đổi trong lúc capture; thử lại");
        }
        String coverage = "saved " + draft.files().size() + (draft.excluded() > 0 ? " · PARTIAL: " + draft.excluded() + " tracked paths ngoài scope" : "");
        last = new BranchCheckpoint(id, owner, state.workspaceId(), name, state.branch(), state.head(), tip,
                GitBundleService.hash(bundle), Files.size(bundle), next, System.currentTimeMillis(), coverage);
        lastGuard = key;
        var fields = new LinkedHashMap<>(last.fields());
        fields.put("captureKey", key);
        Path saved = cache.resolve("checkpoint.bin"), temp = cache.resolve("checkpoint.tmp");
        Files.write(temp, vn.peercode.session.MetadataWire.encode(fields));
        Files.move(temp, saved, StandardCopyOption.REPLACE_EXISTING);
        return last;
    }

    private Draft readDraft(BranchWorkspaceState state) throws IOException {
        var policy = ProjectFilePolicy.load(root);
        var paths = new TreeSet<>(state.staged());
        paths.addAll(state.modified());
        paths.addAll(state.untracked());
        paths.addAll(state.deleted());
        var data = new TreeMap<String, byte[]>();
        var fingerprint = new StringBuilder(policy.fingerprint());
        int excluded = 0;
        long total = 0;
        for (String path : paths) {
            GitBundleService.checkCancelled();
            new RelativeProjectPath(path);
            if (!policy.includes(new RelativeProjectPath(path))) {
                if (!state.untracked().contains(path)) {
                    excluded++;
                    fingerprint.append("\nexcluded:").append(path);
                }
                continue;
            }
            if (data.size() >= 10000) {
                throw new IOException("Draft vượt 10000 paths");
            }
            Path file = root.resolve(path).normalize();
            if (!file.startsWith(root)) {
                throw new IOException("Invalid capture path");
            }
            if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                data.put(path, null);
                fingerprint.append("\n").append(path).append(":deleted");
                continue;
            }
            Path cursor = root;
            for (Path segment : root.relativize(file)) {
                cursor = cursor.resolve(segment);
                if (Files.isSymbolicLink(cursor) || !cursor.toRealPath().equals(cursor.toAbsolutePath().normalize())) {
                    throw new IOException("Source link blocked: " + path);
                }
                if (!cursor.equals(root) && Files.isDirectory(cursor) && Files.exists(cursor.resolve(".git"))) {
                    throw new IOException("Nested repository: " + path);
                }
            }
            if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS) && state.deleted().contains(path)) {
                data.put(path, null);
                fingerprint.append("\n").append(path).append(":deleted");
                continue;
            }
            if (!Files.isRegularFile(file)) {
                throw new IOException("Unsupported source entry: " + path);
            }
            long size = Files.size(file);
            if (size > 10L * 1024 * 1024) {
                throw new IOException("Draft vượt snapshot budget");
            }
            byte[] bytes = GitBundleService.readBounded(file, 10 * 1024 * 1024);
            if ((total += bytes.length) > 64L * 1024 * 1024) {
                throw new IOException("Draft vượt snapshot budget");
            }
            data.put(path, bytes);
            fingerprint.append("\n").append(path).append(":").append(vn.peercode.sync.WorkspaceEngine.hash(bytes).value());
        }
        return new Draft(Collections.unmodifiableMap(data), BranchWorkspaceInspector.hash(fingerprint.toString()), excluded);
    }

    private String writeDraft(BranchWorkspaceState state, Draft draft, Path baseline) throws IOException {
        Path objects = cache.resolve("source.git");
        try (var git = Files.isRegularFile(objects.resolve("HEAD")) ? Git.open(objects.toFile()) : Git.init().setBare(true).setDirectory(objects.toFile()).call()) {
            git.fetch().setRemote(baseline.toAbsolutePath().toString()).setRefSpecs(new RefSpec("+" + GitBundleService.REF + ":refs/peercode/base")).call();
            var repo = git.getRepository();
            RepositoryIntegrationEngine.validateTree(repo, state.head());
            var entries = new HashMap<String, DirCacheEntry>();
            try (var walk = new org.eclipse.jgit.revwalk.RevWalk(repo); var tree = new TreeWalk(repo)) {
                tree.addTree(walk.parseCommit(ObjectId.fromString(state.head())).getTree());
                tree.setRecursive(true);
                while (tree.next()) {
                    var entry = new DirCacheEntry(tree.getPathString());
                    entry.setFileMode(tree.getFileMode(0));
                    entry.setObjectId(tree.getObjectId(0));
                    entries.put(tree.getPathString(), entry);
                }
            }
            var canonical = canonicalize(draft.files());
            try (var inserter = repo.newObjectInserter()) {
                for (var e : canonical.entrySet()) {
                    if (e.getValue() == null) {
                        entries.remove(e.getKey());
                        entries.keySet().removeIf(k -> k.startsWith(e.getKey() + "/"));
                        continue;
                    }
                    String path = e.getKey();
                    entries.keySet().removeIf(k -> k.startsWith(path + "/") || path.startsWith(k + "/"));
                    var old = entries.get(path);
                    var entry = new DirCacheEntry(path);
                    entry.setFileMode(old == null ? FileMode.REGULAR_FILE : old.getFileMode());
                    entry.setObjectId(inserter.insert(Constants.OBJ_BLOB, e.getValue()));
                    entries.put(path, entry);
                }
                var index = DirCache.newInCore();
                var builder = index.builder();
                entries.values().stream().sorted((a, b) -> Arrays.compareUnsigned(a.getRawPath(), b.getRawPath())).forEach(builder::add);
                builder.finish();
                ObjectId tree = index.writeTree(inserter);
                var commit = new CommitBuilder();
                commit.setTreeId(tree);
                commit.setParentId(ObjectId.fromString(state.head()));
                var author = new PersonIdent(name, "checkpoint@peercode.invalid");
                commit.setAuthor(author);
                commit.setCommitter(author);
                commit.setMessage("PeerCode saved draft " + draft.fingerprint());
                ObjectId tip = inserter.insert(commit);
                inserter.flush();
                return tip.name();
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Cannot create saved checkpoint: " + e.getMessage(), e);
        }
    }

    private Map<String, byte[]> canonicalize(Map<String, byte[]> raw) throws IOException {
        var data = new TreeMap<>(raw);
        var present = raw.entrySet().stream().filter(e -> e.getValue() != null).map(Map.Entry::getKey).toList();
        if (present.isEmpty()) {
            return data;
        }
        try (var git = Git.open(root.toFile()); var tree = new TreeWalk(git.getRepository())) {
            var working = new FileTreeIterator(git.getRepository());
            tree.addTree(working);
            tree.setRecursive(true);
            tree.setOperationType(TreeWalk.OperationType.CHECKIN_OP);
            tree.setFilter(PathFilterGroup.createFromStrings(present));
            var found = new HashSet<String>();
            while (tree.next()) {
                String path = tree.getPathString();
                if (!raw.containsKey(path) || raw.get(path) == null) {
                    continue;
                }
                if (tree.getFileMode(0).equals(FileMode.SYMLINK) || tree.getFileMode(0).equals(FileMode.GITLINK)) {
                    throw new IOException("Unsupported working mode: " + path);
                }
                if (tree.getFilterCommand("clean") != null || tree.getAttributes().containsKey("working-tree-encoding")) {
                    throw new IOException("Custom filter/encoding chưa được hỗ trợ: " + path);
                }
                try (var stream = EolStreamTypeUtil.wrapInputStream(new ByteArrayInputStream(raw.get(path)), tree.getEolStreamType(TreeWalk.OperationType.CHECKIN_OP))) {
                    data.put(path, stream.readAllBytes());
                }
                found.add(path);
            }
            if (found.size() != present.size()) {
                throw new IOException("File đổi trong lúc normalize");
            }
        }
        return data;
    }

    public Path artifact(BranchCheckpoint c) {
        return cache.resolve("artifacts").resolve(c.id() + ".bundle");
    }
}
