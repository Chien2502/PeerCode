package vn.peercode.conflict;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.domain.model.*;
import vn.peercode.session.*;
import vn.peercode.sync.*;
import vn.peercode.workspace.*;
class ConflictIntegrationTest {
 @TempDir Path project;
 private static byte[] b(String value){return value.getBytes(java.nio.charset.StandardCharsets.UTF_8);}
 @Test void mergesIndependentLinesAndClassifiesConflicts()throws Exception{
  var merge=new ThreeWayMerge();
  var clean=merge.merge(b("one\ntwo\nthree\n"),b("ONE\ntwo\nthree\n"),b("one\ntwo\nTHREE\n"));
  assertTrue(clean.clean());assertEquals("ONE\ntwo\nTHREE\n",new String(clean.candidate()));
  assertEquals(ThreeWayMerge.Kind.TEXT_CONFLICT,merge.merge(b("base\n"),b("local\n"),b("remote\n")).kind());
  assertEquals(ThreeWayMerge.Kind.ADD_ADD,merge.merge(null,b("a\n"),b("b\n")).kind());
  assertEquals(ThreeWayMerge.Kind.DELETE_MODIFY,merge.merge(b("base"),null,b("remote")).kind());
  assertEquals(ThreeWayMerge.Kind.BINARY,merge.merge(new byte[]{0,1},new byte[]{0,2},new byte[]{0,3}).kind());
  assertArrayEquals(new byte[0],merge.merge(null,null,new byte[0]).candidate());
  assertEquals("ONE\r\ntwo\r\nTHREE\r\n",new String(merge.merge(b("one\r\ntwo\r\nthree\r\n"),b("ONE\r\ntwo\r\nthree\r\n"),b("one\r\ntwo\r\nTHREE\r\n")).candidate()));
  assertEquals("ONE\ntwo\nTHREE",new String(merge.merge(b("one\ntwo\nthree"),b("ONE\ntwo\nthree"),b("one\ntwo\nTHREE")).candidate()));
  assertEquals(ThreeWayMerge.Kind.BINARY,merge.merge(new byte[]{1},new byte[]{(byte)255},new byte[]{(byte)254}).kind());
 }
 @Test void staleResolutionCannotOverwriteNewLocalOrNewRemote()throws Exception{
  Files.writeString(project.resolve("App.txt"),"base");
  var path=new RelativeProjectPath("App.txt");
  try(var engine=new WorkspaceEngine(project)){
   engine.initialize(new BaselineManifestBuilder(engine.blobs()).build(project,ProjectFilePolicy.load(project)),"admin");
   byte[] remote=b("remote");engine.blobs().store(new java.io.ByteArrayInputStream(remote),remote.length,WorkspaceEngine.hash(remote));
   engine.receive(new SessionHead(path,new FileHead(new FileRevision(1),true,WorkspaceEngine.hash(remote)),remote.length,"other"));
   Files.writeString(project.resolve("App.txt"),"local");engine.rescan();
   var service=new ConflictService(engine);var preview=service.preview(path);
   assertEquals("TEXT_CONFLICT",engine.conflict(path).get("kind"));
   Files.writeString(project.resolve("App.txt"),"new save");
   assertThrows(java.io.IOException.class,()->service.resolve(preview,b("merged")));
   assertEquals("new save",Files.readString(project.resolve("App.txt")));
   var next=service.preview(path);
   engine.receive(new SessionHead(path,new FileHead(new FileRevision(2),true,WorkspaceEngine.hash(remote)),remote.length,"other"));
   assertThrows(java.io.IOException.class,()->service.resolve(next,b("merged")));
   var refreshed=service.preview(path);service.resolve(refreshed,b("resolved"));
   assertEquals("resolved",Files.readString(project.resolve("App.txt")));
   assertEquals(WorkspaceSyncStatus.LOCAL_DRAFT,engine.state(path).status());
   assertEquals("2",engine.proposal(path,"0").get("expected"));
  }
 }
}
