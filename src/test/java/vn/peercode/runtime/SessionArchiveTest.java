package vn.peercode.runtime;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.sync.WorkspaceEngine;
class SessionArchiveTest {
 @TempDir Path project;
 @Test void archivedSessionKeepsSourceIdentityAndProtectedSnapshots()throws Exception{
  Files.writeString(project.resolve("App.txt"),"source");
  try(var workspace=new WorkspaceEngine(project)){
   Files.writeString(project.resolve(".peercode/identity.p12"),"private-key-placeholder");
   Files.writeString(project.resolve(".peercode/binding.bin"),"session-placeholder");
   assertThrows(java.io.IOException.class,()->SessionArchive.archive(project));
  }
  Path archive=SessionArchive.archive(project);
  assertEquals("session-placeholder",Files.readString(archive.resolve("binding.bin")));
  assertEquals("private-key-placeholder",Files.readString(project.resolve(".peercode/identity.p12")));
  assertEquals("source",Files.readString(project.resolve("App.txt")));
  try(var workspace=new WorkspaceEngine(project)){assertFalse(workspace.hasState());}
 }
 @Test void profileLockRejectsASecondEngineWithoutReleasingFirstLock()throws Exception{
  try(var first=new WorkspaceEngine(project)){
   assertThrows(java.io.IOException.class,()->new WorkspaceEngine(project));
   assertThrows(java.io.IOException.class,()->new WorkspaceEngine(project));
   first.rescan();
  }
  try(var reopened=new WorkspaceEngine(project)){assertNotNull(reopened.blobs());}
 }
}

