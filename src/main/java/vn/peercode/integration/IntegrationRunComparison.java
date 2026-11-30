package vn.peercode.integration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.revwalk.RevWalk;
import vn.peercode.branch.BranchCacheMaintenance;
import vn.peercode.bootstrap.GitBundleService;

/** Compares immutable clean run snapshots in a temporary, app-owned repository. */
public final class IntegrationRunComparison {
    public record FileChange(String type,String oldPath,String newPath) {}
    public record Result(int total,List<FileChange> changes,boolean truncated) {
        public Result { changes=List.copyOf(changes); }
    }
    private static final int MAX_VISIBLE = 500;
    private IntegrationRunComparison() {}

    public static Result compare(IntegrationRun older,IntegrationRun newer,Path owner)throws IOException {
        if(!"CLEAN".equals(older.status())||!"CLEAN".equals(newer.status()))throw new IOException("Chỉ có thể so sánh hai lượt CLEAN");
        if(older.id().equals(newer.id()))throw new IOException("Chọn hai lượt khác nhau");
        requireSnapshot(older);requireSnapshot(newer);
        Path root=owner.toAbsolutePath().normalize();Files.createDirectories(root);
        if(Files.isSymbolicLink(root)||!root.toRealPath().equals(root))throw new IOException("Comparison cache link blocked");
        Path stage=root.resolve("stage-"+UUID.randomUUID());Files.createDirectory(stage);
        try {
            Path before=stage.resolve("before.bundle"),after=stage.resolve("after.bundle"),repo=stage.resolve("repository");
            GitBundleService.exportBundle(older.repository(),older.commit(),before);
            GitBundleService.exportBundle(newer.repository(),newer.commit(),after);
            try(var git=Git.init().setDirectory(repo.toFile()).call()) {
                String beforeRef="refs/peercode/compare/before",afterRef="refs/peercode/compare/after";
                fetch(git,before,beforeRef);fetch(git,after,afterRef);
                var beforeId=git.getRepository().resolve(beforeRef);var afterId=git.getRepository().resolve(afterRef);
                if(beforeId==null||afterId==null||!older.commit().equals(beforeId.name())||!newer.commit().equals(afterId.name()))throw new IOException("Run bundle commit mismatch");
                try(var walk=new RevWalk(git.getRepository());var formatter=new DiffFormatter(java.io.OutputStream.nullOutputStream())) {
                    formatter.setRepository(git.getRepository());formatter.setDetectRenames(true);
                    var entries=formatter.scan(walk.parseCommit(beforeId).getTree(),walk.parseCommit(afterId).getTree());
                    var changes=entries.stream().limit(MAX_VISIBLE).map(e->new FileChange(e.getChangeType().name(),e.getOldPath(),e.getNewPath())).toList();
                    return new Result(entries.size(),changes,entries.size()>MAX_VISIBLE);
                }
            } catch(org.eclipse.jgit.api.errors.GitAPIException e){throw new IOException("Cannot compare integration runs",e);}
        } finally { BranchCacheMaintenance.discardPreviewStage(stage,root); }
    }

    private static void fetch(Git git,Path bundle,String ref)throws IOException,org.eclipse.jgit.api.errors.GitAPIException {
        git.fetch().setRemote(bundle.toAbsolutePath().toString()).setRefSpecs(new org.eclipse.jgit.transport.RefSpec("+"+GitBundleService.REF+":"+ref)).call();
    }
    private static void requireSnapshot(IntegrationRun run)throws IOException {
        Path repository=run.repository().toAbsolutePath().normalize();Path dotGit=repository.resolve(".git");
        if(Files.isSymbolicLink(repository)||Files.isSymbolicLink(dotGit)||!Files.isDirectory(dotGit,LinkOption.NOFOLLOW_LINKS))throw new IOException("Snapshot của lượt "+run.generation()+" đã được dọn");
    }
}
