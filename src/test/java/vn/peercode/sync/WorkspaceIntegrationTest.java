package vn.peercode.sync;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.domain.model.*;
import vn.peercode.session.*;
import vn.peercode.workspace.*;
class WorkspaceIntegrationTest {
 @TempDir Path project;
 @Test void failedSnapshotTransactionCannotPublishOnlySomeChangedFiles()throws Exception{
  Files.writeString(project.resolve("A.txt"),"base A");Files.writeString(project.resolve("B.txt"),"base B");
  try(var engine=new WorkspaceEngine(project)){
   engine.initialize(new BaselineManifestBuilder(engine.blobs()).build(project,ProjectFilePolicy.load(project)),"admin");
   var before=engine.states();
   try(var db=DriverManager.getConnection("jdbc:sqlite:"+project.resolve(".peercode/workspace.db"));var sql=db.createStatement()){
    sql.execute("CREATE TRIGGER injected_fault BEFORE INSERT ON states WHEN NEW.path='B.txt' BEGIN SELECT RAISE(ABORT,'fixture failure'); END");
    Files.writeString(project.resolve("A.txt"),"changed A");Files.writeString(project.resolve("B.txt"),"changed B");
    assertThrows(java.io.IOException.class,engine::rescan);assertEquals(before,engine.states());
    sql.execute("DROP TRIGGER injected_fault");engine.rescan();
    assertTrue(engine.states().stream().allMatch(s->s.status()==WorkspaceSyncStatus.LOCAL_DRAFT));
   }
  }
 }
 @Test void nestedRepositoryScanCannotTurnTrackedFilesIntoDeletionDrafts()throws Exception{
  Files.createDirectories(project.resolve("src"));Files.writeString(project.resolve("src/A.txt"),"base");
  var path=new RelativeProjectPath("src/A.txt");
  try(var engine=new WorkspaceEngine(project)){
   engine.initialize(new BaselineManifestBuilder(engine.blobs()).build(project,ProjectFilePolicy.load(project)),"admin");
   Files.createDirectory(project.resolve("src/.git"));
   assertThrows(java.io.IOException.class,engine::rescan);
   assertEquals(WorkspaceSyncStatus.SYNCHRONIZED,engine.state(path).status());
   assertTrue(engine.outbox().isEmpty());
  }
 }
 @Test void inboxDoesNotOverwriteDraftAndOutboxSurvivesRestart()throws Exception{
  Files.writeString(project.resolve("App.txt"),"base");
  var path=new RelativeProjectPath("App.txt");
  try(var engine=new WorkspaceEngine(project)){
   engine.initialize(new BaselineManifestBuilder(engine.blobs()).build(project,ProjectFilePolicy.load(project)),"admin");
   Files.writeString(project.resolve("App.txt"),"local");engine.rescan();
   var proposal=engine.proposal(path,"0");assertEquals("local",Files.readString(project.resolve("App.txt")));
   byte[] remote="remote".getBytes();engine.blobs().store(new java.io.ByteArrayInputStream(remote),remote.length,WorkspaceEngine.hash(remote));
   engine.receive(new SessionHead(path,new FileHead(new FileRevision(1),true,WorkspaceEngine.hash(remote)),remote.length,"other"));
   assertThrows(java.io.IOException.class,()->engine.apply(path));assertEquals("local",Files.readString(project.resolve("App.txt")));
   assertEquals(WorkspaceSyncStatus.DIVERGED,engine.state(path).status());assertNotNull(proposal.get("id"));
  }
  try(var engine=new WorkspaceEngine(project)){assertEquals(1,engine.outbox().size());assertEquals(WorkspaceSyncStatus.DIVERGED,engine.state(path).status());}
 }
 @Test void createDeleteApplySuppressOwnWriteAndRecoverInterruptedMove()throws Exception{
  var path=new RelativeProjectPath("src/New.txt");byte[] bytes="incoming".getBytes();
  try(var engine=new WorkspaceEngine(project)){
   engine.blobs().store(new java.io.ByteArrayInputStream(bytes),bytes.length,WorkspaceEngine.hash(bytes));
   engine.receive(new SessionHead(path,new FileHead(new FileRevision(1),true,WorkspaceEngine.hash(bytes)),bytes.length,"author"));
   assertFalse(Files.exists(project.resolve("src/New.txt")));engine.apply(path);engine.rescan();
   assertEquals(WorkspaceSyncStatus.SYNCHRONIZED,engine.state(path).status());assertTrue(engine.outbox().isEmpty());
   engine.receive(new SessionHead(path,new FileHead(new FileRevision(2),false,null),0,"author"));engine.apply(path);
   assertFalse(Files.exists(project.resolve("src/New.txt")));
  }
  Files.writeString(project.resolve("App.txt"),"new");
  Path backup=project.resolve(".peercode/backups/recovery");Files.writeString(backup,"protected");
  try(Connection db=DriverManager.getConnection("jdbc:sqlite:"+project.resolve(".peercode/workspace.db"));
      PreparedStatement s=db.prepareStatement("INSERT INTO journals VALUES('crash','App.txt',?,?,?,?, 'PREPARED')")){
    s.setString(1,WorkspaceEngine.hash("protected".getBytes()).value());s.setString(2,WorkspaceEngine.hash("new".getBytes()).value());
    s.setString(3,backup.toString());s.setString(4,project.resolve(".peercode/staging/crash").toString());s.executeUpdate();
  }
  try(var engine=new WorkspaceEngine(project)){assertEquals("protected",Files.readString(project.resolve("App.txt")));}
 }
 @Test void recursiveWatcherObservesNewDirectoryAndSavedBytes()throws Exception{
  try(var engine=new WorkspaceEngine(project);var watch=new RecursiveWatcher(engine,msg->{})){
   Files.createDirectories(project.resolve("new/deep"));Files.writeString(project.resolve("new/deep/A.txt"),"hello");
   long deadline=System.nanoTime()+5_000_000_000L;
   while(engine.state(new RelativeProjectPath("new/deep/A.txt")).working()==null&&System.nanoTime()<deadline)Thread.sleep(100);
   assertNotNull(engine.state(new RelativeProjectPath("new/deep/A.txt")).working());
  }
 }
 @Test void oldAcceptedReplyNeverRollsBackNewerKnownOrAppliedRevision()throws Exception{
  Files.writeString(project.resolve("App.txt"),"base");
  var path=new RelativeProjectPath("App.txt");
  try(var engine=new WorkspaceEngine(project)){
   engine.initialize(new BaselineManifestBuilder(engine.blobs()).build(project,ProjectFilePolicy.load(project)),"admin");
   Files.writeString(project.resolve("App.txt"),"own");engine.rescan();var proposal=engine.proposal(path,"0");
   byte[] later="later".getBytes();engine.blobs().store(new java.io.ByteArrayInputStream(later),later.length,WorkspaceEngine.hash(later));
   engine.receive(new SessionHead(path,new FileHead(new FileRevision(2),true,WorkspaceEngine.hash(later)),later.length,"other"));
   var accepted=new java.util.LinkedHashMap<>(new SessionHead(path,new FileHead(new FileRevision(1),true,new ContentHash(proposal.get("hash"))),3,"admin").fields());
   accepted.put("status","ACCEPTED");engine.outcome(proposal,accepted);
   assertEquals(2,engine.state(path).known().head().revision().value());
   assertEquals(1,engine.state(path).applied().revision().value());
   engine.apply(path);engine.outcome(proposal,accepted);
   assertEquals(2,engine.state(path).applied().revision().value());
   assertEquals("later",Files.readString(project.resolve("App.txt")));
  }
 }
}
