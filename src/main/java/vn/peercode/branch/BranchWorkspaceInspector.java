package vn.peercode.branch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.*;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import vn.peercode.bootstrap.GitBundleService;
import vn.peercode.bootstrap.RepositorySetupService;
import vn.peercode.sync.WorkspaceEngine;

/** Does not refresh/write the source index, refs, config or working files. */
public final class BranchWorkspaceInspector {
    public BranchWorkspaceState inspect(Path selected) throws IOException {
        Path folder = selected.toAbsolutePath().normalize();
        if (!Files.isDirectory(folder)) throw new IOException("Chọn thư mục Git đang code");
        var builder = new FileRepositoryBuilder().findGitDir(folder.toFile());
        if (builder.getGitDir() == null) throw new IOException("Thư mục chưa phải repository Git");
        try (var repository = builder.build(); var git = new Git(repository)) {
            Path root = repository.getWorkTree().toPath().toRealPath();
            if (Files.isRegularFile(root.resolve(".git")))
                throw new IOException("Linked worktree chưa được hỗ trợ; chọn checkout Git riêng");
            if (repository.getConfig().getBoolean("core", "sparseCheckout", false))
                throw new IOException("Sparse checkout chưa được hỗ trợ");
            var index = repository.readDirCache();
            for (int i = 0; i < index.getEntryCount(); i++)
                if (index.getEntry(i).getFileMode().equals(FileMode.GITLINK))
                    throw new IOException("Submodule chưa được hỗ trợ");
            String ref = repository.getFullBranch();
            String branch = ref != null && ref.startsWith(Constants.R_HEADS) ? ref.substring(Constants.R_HEADS.length()) : "";
            var id = repository.resolve(Constants.HEAD);
            var status = git.status().call();
            String remote = repository.getConfig().getString("branch", branch, "remote");
            String merge = repository.getConfig().getString("branch", branch, "merge");
            String upstream = remote == null || merge == null ? "" : remote + "/" + Repository.shortenRefName(merge);
            String origin = repository.getConfig().getString("remote", "origin", "url");
            Path indexFile = repository.getIndexFile().toPath();
            String indexHash = Files.isRegularFile(indexFile) ? GitBundleService.hash(indexFile) : "";
            String head = id == null ? "" : id.name();
            String guard = hash(String.valueOf(ref) + "\n" + head + "\n" + indexHash);
            Set<String> staged = new TreeSet<>(status.getAdded());
            staged.addAll(status.getChanged()); staged.addAll(status.getRemoved());
            Set<String> deleted = new TreeSet<>(status.getMissing()); deleted.addAll(status.getRemoved());
            return new BranchWorkspaceState(root, hash(root.toString()), branch, head, upstream,
                origin == null ? "" : origin, status.getConflicting().isEmpty()?repository.getRepositoryState().name():"UNMERGED_INDEX", guard,
                Set.copyOf(staged), Set.copyOf(status.getModified()), Set.copyOf(status.getUntracked()), Set.copyOf(deleted));
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Không đọc được trạng thái Git: " + e.getMessage(), e); }
    }
    public BranchWorkspaceState validate(Path selected, String url) throws IOException {
        var state = inspect(selected);
        if (!state.origin().isEmpty() && !RepositorySetupService.repositoryKey(state.origin()).equals(RepositorySetupService.repositoryKey(url)))
            throw new IOException("URL GitHub không khớp origin của thư mục");
        if (!state.ready()) throw new IOException("Git chưa sẵn sàng: " + state.description());
        return state;
    }
    public static String hash(String value) {
        return WorkspaceEngine.hash(value.getBytes(StandardCharsets.UTF_8)).value();
    }
}
