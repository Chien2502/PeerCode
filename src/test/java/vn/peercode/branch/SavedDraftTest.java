package vn.peercode.branch;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.integration.RepositoryIntegrationEngine;
class SavedDraftTest{
 @TempDir Path dir;
 @Test void savedDraftIncludesDiskVersionDeletesAndUntrackedWithoutWritingSourceGit()throws Exception {
  Path root=dir.resolve("source"),cache=dir.resolve("cache");byte[] originalIndex;String head;
  try(var git=Git.init().setDirectory(root.toFile()).call()){
   Files.writeString(root.resolve(".gitattributes"),"* -text\n");Files.writeString(root.resolve("modified"),"base");
   Files.writeString(root.resolve("deleted"),"delete me");BranchInspectionTest.commit(git,"base");head=git.getRepository().resolve("HEAD").name();
   Files.writeString(root.resolve("modified"),"staged");git.add().addFilepattern("modified").call();originalIndex=Files.readAllBytes(root.resolve(".git/index"));
   Files.writeString(root.resolve("modified"),"saved");Files.delete(root.resolve("deleted"));Files.writeString(root.resolve("new.txt"),"new");
   var capture=new CheckpointCaptureService(root,cache,BranchWorkspaceInspector.hash("owner"),"Test");
   var c=capture.capture();assertNotEquals(c.head(),c.tip());assertEquals(c,capture.capture());
   var result=new RepositoryIntegrationEngine().integrate(dir.resolve("runs"),List.of(c),capture::artifact,"https://github.com/test/project.git",1);
   assertEquals("CLEAN",result.status(),result.message());assertEquals("saved",Files.readString(result.repository().resolve("modified")));
   assertEquals("new",Files.readString(result.repository().resolve("new.txt")));assertFalse(Files.exists(result.repository().resolve("deleted")));
   assertArrayEquals(originalIndex,Files.readAllBytes(root.resolve(".git/index")));assertEquals(head,git.getRepository().resolve("HEAD").name());
   git.checkout().setCreateBranch(true).setName("feature/switched").call();
   var switched=capture.capture();assertEquals("feature/switched",switched.branch());assertTrue(switched.generation()>c.generation());assertEquals(c.head(),switched.head());
  }
 }
 @Test void crlfAndAttributesAreCanonicalizedAndExcludedTrackedChangeIsVisible()throws Exception{
  Path root=dir.resolve("source");
  try(var git=Git.init().setDirectory(root.toFile()).call()){
   Files.writeString(root.resolve(".gitattributes"),"*.txt text eol=lf\n");Files.writeString(root.resolve("a.txt"),"base\n");Files.writeString(root.resolve(".env"),"old");BranchInspectionTest.commit(git,"base");
   Files.writeString(root.resolve("a.txt"),"changed\r\n");Files.writeString(root.resolve(".env"),"new");
   var capture=new CheckpointCaptureService(root,dir.resolve("cache"),BranchWorkspaceInspector.hash("owner"),"Test");var c=capture.capture();
   assertTrue(c.coverage().contains("PARTIAL"));
   var result=new RepositoryIntegrationEngine().integrate(dir.resolve("runs"),List.of(c),capture::artifact,"https://github.com/test/project.git",1);
   assertEquals("CLEAN",result.status(),result.message());assertEquals("changed\n",Files.readString(result.repository().resolve("a.txt")));
   assertEquals("old",Files.readString(result.repository().resolve(".env")));
  }
 }
 @Test void handlesFileReplacedByDirectoryAndDirectoryReplacedByFileInSavedDraft()throws Exception{
  Path root=dir.resolve("type-change");
  try(var git=Git.init().setDirectory(root.toFile()).call()){
   Files.writeString(root.resolve(".gitattributes"),"* -text\n");
   Files.writeString(root.resolve("wasFile"),"file content\n");
   Files.createDirectories(root.resolve("wasDir"));
   Files.writeString(root.resolve("wasDir/child.txt"),"child content\n");
   BranchInspectionTest.commit(git,"base");
   Files.delete(root.resolve("wasFile"));
   Files.createDirectories(root.resolve("wasFile"));
   Files.writeString(root.resolve("wasFile/nested.txt"),"nested content\n");
   Files.delete(root.resolve("wasDir/child.txt"));
   Files.delete(root.resolve("wasDir"));
   Files.writeString(root.resolve("wasDir"),"now a file\n");
   var capture=new CheckpointCaptureService(root,dir.resolve("cache-type-change"),BranchWorkspaceInspector.hash("owner"),"Test");
   var c=capture.capture();
   var result=new RepositoryIntegrationEngine().integrate(dir.resolve("runs-type-change"),List.of(c),capture::artifact,"https://github.com/test/project.git",1);
   assertEquals("CLEAN",result.status(),result.message());
   assertTrue(Files.isDirectory(result.repository().resolve("wasFile")));
   assertEquals("nested content\n",Files.readString(result.repository().resolve("wasFile/nested.txt")));
   assertTrue(Files.isRegularFile(result.repository().resolve("wasDir")));
   assertEquals("now a file\n",Files.readString(result.repository().resolve("wasDir")));
  }
 }
}

