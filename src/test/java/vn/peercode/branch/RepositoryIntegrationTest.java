package vn.peercode.branch;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.integration.*;
class RepositoryIntegrationTest{
 @TempDir Path dir;
 record Fixture(List<BranchCheckpoint> inputs,Map<String,Path> bundles,List<Path> roots){}
 Fixture fixture(boolean conflict)throws Exception{
  Path base=dir.resolve("base");String common;
  try(var git=Git.init().setDirectory(base.toFile()).call()){
   Files.writeString(base.resolve("shared.txt"),"base\n");Files.writeString(base.resolve(".gitattributes"),"* -text\n");BranchInspectionTest.commit(git,"base");common=git.getRepository().resolve("HEAD").name();
  }
  var inputs=new ArrayList<BranchCheckpoint>();var bundles=new HashMap<String,Path>();var roots=new ArrayList<Path>();
  for(int i=0;i<4;i++){
   Path p=dir.resolve("peer"+i);roots.add(p);
   try(var git=Git.cloneRepository().setURI(base.toString()).setDirectory(p.toFile()).call()){
    git.checkout().setCreateBranch(true).setName("feature/"+i).setStartPoint(common).call();
    Files.writeString(p.resolve(conflict&&i<2?"shared.txt":"file"+i+".txt"),"peer"+i+"\n");BranchInspectionTest.commit(git,"peer "+i);
   }
   var capture=new CheckpointCaptureService(p,dir.resolve("cache"+i),BranchWorkspaceInspector.hash("peer"+i),"Peer "+i);
   var c=capture.capture();inputs.add(c);bundles.put(c.id(),capture.artifact(c));
  }return new Fixture(inputs,bundles,roots);
 }
 @Test void integratesFourBranchesWithoutTouchingTheirIndicesOrHeads()throws Exception{
  var f=fixture(false);var indices=new ArrayList<byte[]>();var heads=new ArrayList<String>();
  for(Path p:f.roots()){indices.add(Files.readAllBytes(p.resolve(".git/index")));try(var git=Git.open(p.toFile())){heads.add(git.getRepository().getFullBranch()+git.getRepository().resolve("HEAD").name());}}
  var result=new RepositoryIntegrationEngine().integrate(dir.resolve("runs"),f.inputs(),c->f.bundles().get(c.id()),"https://github.com/test/demo.git",1);
  assertEquals("CLEAN",result.status(),result.message());assertEquals(4,result.completed());assertEquals(6,result.pairwise().size());
  for(int i=0;i<4;i++)assertEquals("peer"+i+"\n",Files.readString(result.repository().resolve("file"+i+".txt")));
  for(int i=0;i<4;i++){Path p=f.roots().get(i);assertArrayEquals(indices.get(i),Files.readAllBytes(p.resolve(".git/index")));try(var git=Git.open(p.toFile())){assertEquals(heads.get(i),git.getRepository().getFullBranch()+git.getRepository().resolve("HEAD").name());}}
 }
 @Test void conflictKeepsPendingSourcesAndResolutionCompletesFrozenRun()throws Exception{
  var f=fixture(true);var engine=new RepositoryIntegrationEngine();
  var result=engine.integrate(dir.resolve("runs"),f.inputs(),c->f.bundles().get(c.id()),"https://github.com/test/demo.git",1);
  assertEquals("CONFLICT",result.status(),result.message());assertTrue(result.completed()<4);assertTrue(result.conflicts().contains("shared.txt"));
  var resolved=engine.resolve(result,"shared.txt","resolved\n".getBytes());
  assertEquals("CLEAN",resolved.status(),resolved.message());assertEquals(4,resolved.completed());assertEquals(result.inputs(),resolved.inputs());
 }
}

