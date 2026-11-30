package vn.peercode.branch;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.integration.*;
class BranchFaultTest {
 @TempDir Path dir;
 BranchCheckpoint capture(Path root,String name)throws Exception{return new CheckpointCaptureService(root,dir.resolve("cache-"+name),BranchWorkspaceInspector.hash(name),name).capture();}
 Path initialize(String name)throws Exception{
  Path p=dir.resolve(name);try(var git=Git.init().setDirectory(p.toFile()).call()){
   Files.writeString(p.resolve(".gitattributes"),"* -text\n");Files.writeString(p.resolve("file.txt"),"base\n");BranchInspectionTest.commit(git,"base "+name);
  }return p;
 }
 @Test void rejectsStaleGenerationPayloadMutationWrongOwnerAndExcessSources()throws Exception{
  var a=capture(initialize("source"),"Owner");Path db=dir.resolve("registry.db");
  try(var store=new BranchIntegrationStore(db)){
   store.register(a.owner(),a,"127.0.0.1",1234);
   var next=new BranchCheckpoint(BranchWorkspaceInspector.hash("new"),a.owner(),a.workspace(),a.name(),a.branch(),a.head(),a.tip(),a.hash(),a.size(),a.generation()+1,a.captured(),a.coverage());
   store.register(next.owner(),next,"127.0.0.1",1234);
   assertThrows(java.io.IOException.class,()->store.register(a.owner(),a,"127.0.0.1",1234));
   var changed=new BranchCheckpoint(next.id(),next.owner(),next.workspace(),"Changed",next.branch(),next.head(),next.tip(),next.hash(),next.size(),next.generation(),next.captured(),next.coverage());
   assertThrows(java.io.IOException.class,()->store.register(changed.owner(),changed,"127.0.0.1",1234));
   assertThrows(java.io.IOException.class,()->store.register(BranchWorkspaceInspector.hash("wrong"),next,"127.0.0.1",1234));
   for(int i=1;i<8;i++){String owner=BranchWorkspaceInspector.hash("owner"+i);var c=new BranchCheckpoint(BranchWorkspaceInspector.hash("cp"+i),owner,a.workspace(),a.name(),a.branch(),a.head(),a.tip(),a.hash(),a.size(),1,a.captured(),a.coverage());store.register(owner,c,"127.0.0.1",1234);}
   String ninth=BranchWorkspaceInspector.hash("ninth");var c=new BranchCheckpoint(BranchWorkspaceInspector.hash("ninth-cp"),ninth,a.workspace(),a.name(),a.branch(),a.head(),a.tip(),a.hash(),a.size(),1,a.captured(),a.coverage());
   assertThrows(java.io.IOException.class,()->store.register(ninth,c,"127.0.0.1",1234));
   store.select(next.sourceKey(),false);
  }
  try(var store=new BranchIntegrationStore(db)){assertEquals(8,store.sources().size());assertFalse(store.sources().stream().filter(s->s.checkpoint().owner().equals(a.owner())).findFirst().orElseThrow().selected());}
 }
 @Test void captureIsStableAcrossRestartAndCannotOverwritePriorCheckpoint()throws Exception {
  Path p=initialize("source"),cache=dir.resolve("cache");String owner=BranchWorkspaceInspector.hash("owner");
  var first=new CheckpointCaptureService(p,cache,owner,"Test");var a=first.capture();byte[] bundle=Files.readAllBytes(first.artifact(a));
  var restarted=new CheckpointCaptureService(p,cache,owner,"Test");assertEquals(a,restarted.capture());
  Files.writeString(p.resolve("file.txt"),"second\n");var b=restarted.capture();
  assertNotEquals(a.id(),b.id());assertTrue(b.generation()>a.generation());assertArrayEquals(bundle,Files.readAllBytes(first.artifact(a)));
 }
 @Test void unrelatedHistoriesAndCorruptBundlesNeverProduceCleanResult()throws Exception {
  Path a=initialize("a"),b=initialize("b");var ac=new CheckpointCaptureService(a,dir.resolve("ac"),BranchWorkspaceInspector.hash("A"),"A");var bc=new CheckpointCaptureService(b,dir.resolve("bc"),BranchWorkspaceInspector.hash("B"),"B");
  var ca=ac.capture();var cb=bc.capture();var engine=new RepositoryIntegrationEngine();
  var run=engine.integrate(dir.resolve("runs"),List.of(ca,cb),c->c.id().equals(ca.id())?ac.artifact(c):bc.artifact(c),"https://github.com/test/demo.git",1);
  assertEquals("BLOCKED",run.status());assertTrue(run.message().contains("tổ tiên chung"),run.message());
  Files.writeString(ac.artifact(ca),"corrupt");
  run=engine.integrate(dir.resolve("runs"),List.of(ca),ac::artifact,"https://github.com/test/demo.git",2);
  assertEquals("BLOCKED",run.status());assertTrue(run.message().contains("hash/size"),run.message());
 }
 @Test void renameVersusModifyAndDirectoryVersusFileDoNotSilentlyLoseCode()throws Exception{
  Path base=initialize("base"),a=dir.resolve("a"),b=dir.resolve("b");
  try(var git=Git.cloneRepository().setURI(base.toString()).setDirectory(a.toFile()).call()){
   Files.move(a.resolve("file.txt"),a.resolve("renamed.txt"));git.rm().addFilepattern("file.txt").call();BranchInspectionTest.commit(git,"rename");
  }
  try(var git=Git.cloneRepository().setURI(base.toString()).setDirectory(b.toFile()).call()){Files.writeString(b.resolve("file.txt"),"modified\n");BranchInspectionTest.commit(git,"modify");}
  var ac=new CheckpointCaptureService(a,dir.resolve("ac"),BranchWorkspaceInspector.hash("A"),"A");var bc=new CheckpointCaptureService(b,dir.resolve("bc"),BranchWorkspaceInspector.hash("B"),"B");
  var ca=ac.capture();var cb=bc.capture();var engine=new RepositoryIntegrationEngine();
  var run=engine.integrate(dir.resolve("runs"),List.of(ca,cb),c->c.id().equals(ca.id())?ac.artifact(c):bc.artifact(c),"https://github.com/test/demo.git",1);
  assertNotEquals("CLEAN",run.status(),run.markdown(false));
  try(var git=Git.open(a.toFile())){
   Files.createDirectories(a.resolve("file.txt"));Files.writeString(a.resolve("file.txt/child.txt"),"directory version\n");BranchInspectionTest.commit(git,"directory");
  }
  var directory=ac.capture();
  run=engine.integrate(dir.resolve("runs"),List.of(directory,cb),c->c.id().equals(directory.id())?ac.artifact(c):bc.artifact(c),"https://github.com/test/demo.git",2);
  assertNotEquals("CLEAN",run.status(),run.markdown(false));
 }
 @Test void interruptionPersistsFrozenInputAndRestartRecoveryMarksOrphanedRun()throws Exception{
  Path p=initialize("source");var cap=new CheckpointCaptureService(p,dir.resolve("cache"),BranchWorkspaceInspector.hash("owner"),"Test");var c=cap.capture();
  IntegrationRun run;
  try{
   run=new RepositoryIntegrationEngine().integrate(dir.resolve("runs"),List.of(c),cp->{Thread.currentThread().interrupt();throw new java.io.InterruptedIOException("fault interruption");},"https://github.com/test/demo.git",1);
   assertTrue(Thread.currentThread().isInterrupted());assertEquals("INTERRUPTED",run.status());
  }finally{Thread.interrupted();}
  assertEquals(List.of(c),IntegrationRun.from(vn.peercode.session.MetadataWire.decode(Files.readAllBytes(run.repository().getParent().resolve("manifest.bin")))).inputs());
  var orphan=run.state("RUNNING",run.target(),run.commit(),run.completed(),run.conflicts(),run.pairwise(),"orphan");orphan.save();
  BranchCacheMaintenance.recoverInterrupted(dir.resolve("runs"));
  var recovered=IntegrationRun.from(vn.peercode.session.MetadataWire.decode(Files.readAllBytes(run.repository().getParent().resolve("manifest.bin"))));
  assertEquals("INTERRUPTED",recovered.status());assertEquals(run.inputs(),recovered.inputs());
 }

 @Test void budgetRejectsOverflowAndManifestInputIsImmutable()throws Exception{
  Path cache=dir.resolve("budget");Files.createDirectories(cache);Files.write(cache.resolve("a"),new byte[100]);
  assertThrows(java.io.IOException.class,()->BranchCacheMaintenance.check(cache,99));BranchCacheMaintenance.check(cache,100);
  Path p=initialize("source");var cap=new CheckpointCaptureService(p,dir.resolve("cache"),BranchWorkspaceInspector.hash("owner"),"Test");var c=cap.capture();
  var run=new RepositoryIntegrationEngine().integrate(dir.resolve("runs"),List.of(c),cap::artifact,"https://github.com/test/demo.git",1);
  var restored=IntegrationRun.from(vn.peercode.session.MetadataWire.decode(Files.readAllBytes(run.repository().getParent().resolve("manifest.bin"))));
  assertEquals(run.inputs(),restored.inputs());assertEquals(run.inputKey(),restored.inputKey());assertEquals(run.commit(),restored.commit());
  assertThrows(java.io.IOException.class,()->new RepositoryIntegrationEngine().resolve(run,"file.txt","wrong".getBytes()));
 }

 @Test void integrationHistoryRemainsReadableAfterRunRepositoryIsRemoved()throws Exception{
  Path project=initialize("history");var capture=new CheckpointCaptureService(project,dir.resolve("history-cache"),BranchWorkspaceInspector.hash("history-owner"),"History peer");
  var checkpoint=capture.capture();var run=new RepositoryIntegrationEngine().integrate(dir.resolve("history-runs"),List.of(checkpoint),capture::artifact,"https://github.com/test/history.git",1);
  assertEquals("CLEAN",run.status());Path database=dir.resolve("history.db");
  try(var store=new BranchIntegrationStore(database)){store.saveRun(run);}
  Files.move(run.repository().getParent(),dir.resolve("pruned-run"));
  try(var store=new BranchIntegrationStore(database)){
   var restored=store.run(run.id()).orElseThrow();assertEquals(run.id(),restored.id());assertEquals(run.inputs(),restored.inputs());
   assertEquals("CLEAN",restored.status());assertEquals(run.commit(),restored.commit());assertEquals(run.id(),store.runs(20).getFirst().id());
  }
 }

 @Test void blocksFileDirectoryConflictToPreventSilentSubtreeLossAndSupportsDeletionResolution()throws Exception{
  Path base=initialize("fd-base"),a=dir.resolve("fd-a"),b=dir.resolve("fd-b");
  try(var git=Git.cloneRepository().setURI(base.toString()).setDirectory(a.toFile()).call()){
   Files.writeString(a.resolve("item"),"file version\n");BranchInspectionTest.commit(git,"add file item");
  }
  try(var git=Git.cloneRepository().setURI(base.toString()).setDirectory(b.toFile()).call()){
   Files.createDirectories(b.resolve("item"));Files.writeString(b.resolve("item/nested.txt"),"nested version\n");BranchInspectionTest.commit(git,"add dir item");
  }
  var engine=new RepositoryIntegrationEngine();
  var ac=new CheckpointCaptureService(a,dir.resolve("fd-ac"),BranchWorkspaceInspector.hash("A"),"A");
  var bc=new CheckpointCaptureService(b,dir.resolve("fd-bc"),BranchWorkspaceInspector.hash("B"),"B");
  var ca=ac.capture();var cb=bc.capture();
  var run1=engine.integrate(dir.resolve("fd-runs-1"),List.of(ca,cb),c->c.id().equals(ca.id())?ac.artifact(c):bc.artifact(c),"https://github.com/test/demo.git",1);
  assertEquals("BLOCKED",run1.status(),run1.message());

  var ac2=new CheckpointCaptureService(a,dir.resolve("fd-ac2"),BranchWorkspaceInspector.hash("Z"),"Z");
  var bc2=new CheckpointCaptureService(b,dir.resolve("fd-bc2"),BranchWorkspaceInspector.hash("0"),"0");
  var ca2=ac2.capture();var cb2=bc2.capture();
  var run2=engine.integrate(dir.resolve("fd-runs-2"),List.of(ca2,cb2),c->c.id().equals(ca2.id())?ac2.artifact(c):bc2.artifact(c),"https://github.com/test/demo.git",2);
  assertEquals("BLOCKED",run2.status(),run2.message());

  Path delBase=initialize("del-base"),delA=dir.resolve("del-a"),delB=dir.resolve("del-b");
  try(var git=Git.open(delBase.toFile())){
   Files.writeString(delBase.resolve("delete-me.txt"),"base delete\n");
   Files.writeString(delBase.resolve("keep-me.txt"),"base keep\n");
   BranchInspectionTest.commit(git,"base two files");
  }
  try(var git=Git.cloneRepository().setURI(delBase.toString()).setDirectory(delA.toFile()).call()){
   Files.writeString(delA.resolve("delete-me.txt"),"a delete\n");
   Files.writeString(delA.resolve("keep-me.txt"),"a keep\n");
   BranchInspectionTest.commit(git,"a edits");
  }
  try(var git=Git.cloneRepository().setURI(delBase.toString()).setDirectory(delB.toFile()).call()){
   Files.writeString(delB.resolve("delete-me.txt"),"b delete\n");
   Files.writeString(delB.resolve("keep-me.txt"),"b keep\n");
   BranchInspectionTest.commit(git,"b edits");
  }
  var dac=new CheckpointCaptureService(delA,dir.resolve("del-ac"),BranchWorkspaceInspector.hash("A"),"A");
  var dbc=new CheckpointCaptureService(delB,dir.resolve("del-bc"),BranchWorkspaceInspector.hash("B"),"B");
  var dca=dac.capture();var dcb=dbc.capture();
  var delRun=engine.integrate(dir.resolve("del-runs"),List.of(dca,dcb),c->c.id().equals(dca.id())?dac.artifact(c):dbc.artifact(c),"https://github.com/test/demo.git",3);
  assertEquals("CONFLICT",delRun.status(),delRun.message());
  assertEquals(List.of("delete-me.txt","keep-me.txt"),delRun.conflicts());
  delRun=engine.resolve(delRun,"delete-me.txt",null);
  assertEquals("CONFLICT",delRun.status());
  assertEquals(List.of("keep-me.txt"),delRun.conflicts());
  delRun=engine.resolve(delRun,"keep-me.txt","kept\n".getBytes());
  assertEquals("CLEAN",delRun.status(),delRun.message());
  assertFalse(Files.exists(delRun.repository().resolve("delete-me.txt")));
  assertEquals("kept\n",Files.readString(delRun.repository().resolve("keep-me.txt")));
 }
}
