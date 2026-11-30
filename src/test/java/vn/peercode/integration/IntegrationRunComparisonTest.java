package vn.peercode.integration;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.branch.BranchWorkspaceInspector;
import vn.peercode.branch.CheckpointCaptureService;

class IntegrationRunComparisonTest {
    @TempDir Path dir;
    private static void commit(Git git,String message)throws Exception{git.add().addFilepattern(".").call();git.commit().setMessage(message).setAuthor("Test","test@example.com").setCommitter("Test","test@example.com").call();}
    @Test void comparesCleanSnapshotsAndRemovesItsTemporaryRepository()throws Exception {
        Path source=dir.resolve("source"),runs=dir.resolve("runs"),cache=dir.resolve("checkpoint"),scratch=dir.resolve("scratch");String url="https://github.com/test/compare.git";
        try(var git=Git.init().setDirectory(source.toFile()).call()){
            Files.writeString(source.resolve(".gitattributes"),"* -text\n");Files.writeString(source.resolve("keep.txt"),"old\n");Files.writeString(source.resolve("delete.txt"),"remove me\n");
            commit(git,"base");var config=git.getRepository().getConfig();config.setString("remote","origin","url",url);config.save();
        }
        var capture=new CheckpointCaptureService(source,cache,BranchWorkspaceInspector.hash("compare-peer"),"Compare");var first=capture.capture();
        var engine=new RepositoryIntegrationEngine();var older=engine.integrate(runs,java.util.List.of(first),capture::artifact,url,1);assertEquals("CLEAN",older.status());
        Files.writeString(source.resolve("keep.txt"),"new\n");Files.writeString(source.resolve("added.txt"),"add\n");Files.delete(source.resolve("delete.txt"));var second=capture.capture();
        var newer=engine.integrate(runs,java.util.List.of(second),capture::artifact,url,2);assertEquals("CLEAN",newer.status());
        var result=IntegrationRunComparison.compare(older,newer,scratch);
        assertEquals(3,result.total());assertFalse(result.truncated());
        Set<String> changes=result.changes().stream().map(c->c.type()+":"+(c.type().equals("DELETE")?c.oldPath():c.newPath())).collect(Collectors.toSet());
        assertTrue(changes.contains("MODIFY:keep.txt"));assertTrue(changes.contains("ADD:added.txt"));assertTrue(changes.contains("DELETE:delete.txt"));
        try(var paths=Files.list(scratch)){assertEquals(0,paths.count(),"Comparison scratch should be cleaned after use");}
    }
}
