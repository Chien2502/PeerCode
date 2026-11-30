package vn.peercode.branch;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class BranchInspectionTest {
 @TempDir Path dir;
 static void commit(Git git, String message) throws Exception {
  git.add().addFilepattern(".").call();
  git.commit().setMessage(message).setAuthor("Test","test@example.invalid").setCommitter("Test","test@example.invalid").call();
 }
 @Test void detectsDirtyBranchAndUpstreamWithoutChangingIndexOrHead() throws Exception {
  try(var git=Git.init().setDirectory(dir.toFile()).call()){
   Files.writeString(dir.resolve("file.txt"),"base\n");commit(git,"base");
   git.checkout().setCreateBranch(true).setName("feature/auth").call();
   var config=git.getRepository().getConfig();config.setString("remote","origin","url","git@github.com:team/project.git");
   config.setString("branch","feature/auth","remote","origin");config.setString("branch","feature/auth","merge","refs/heads/feature/auth");config.save();
   Files.writeString(dir.resolve("file.txt"),"staged\n");git.add().addFilepattern("file.txt").call();
   byte[] index=Files.readAllBytes(dir.resolve(".git/index"));String head=git.getRepository().resolve("HEAD").name();
   Files.writeString(dir.resolve("file.txt"),"saved\n");Files.createDirectories(dir.resolve("child"));
   var state=new BranchWorkspaceInspector().validate(dir.resolve("child"),"https://github.com/team/project");
   assertEquals("feature/auth",state.branch());assertEquals("origin/feature/auth",state.upstream());
   assertTrue(state.ready());assertTrue(state.staged().contains("file.txt"));assertTrue(state.modified().contains("file.txt"));
   assertArrayEquals(index,Files.readAllBytes(dir.resolve(".git/index")));assertEquals(head,git.getRepository().resolve("HEAD").name());
   assertThrows(java.io.IOException.class,()->new BranchWorkspaceInspector().validate(dir,"https://github.com/team/other"));
  }
 }
 @Test void detectsUnbornDetachedAndNonRepository() throws Exception {
  assertThrows(java.io.IOException.class,()->new BranchWorkspaceInspector().inspect(dir));
  try(var git=Git.init().setDirectory(dir.toFile()).call()){
   assertFalse(new BranchWorkspaceInspector().inspect(dir).ready());
   Files.writeString(dir.resolve("a"),"a");commit(git,"base");
   git.checkout().setName(git.getRepository().resolve("HEAD").name()).call();
   var state=new BranchWorkspaceInspector().inspect(dir);
   assertEquals("",state.branch());assertFalse(state.ready());assertFalse(state.head().isEmpty());
  }
 }
}

