package vn.peercode.runtime;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.eclipse.jgit.api.Git;
import vn.peercode.session.SessionAdvertisement;
class InitialCatchupTest{
 @TempDir Path temp;
 @Test void freshJoinAppliesAcceptedCreateModifyDeleteAndLeavesDraftAtHead()throws Exception{
  Path a=temp.resolve("A");String url="https://github.com/tests/catchup.git";
  try(var git=Git.init().setDirectory(a.toFile()).call()){
   Files.writeString(a.resolve(".gitattributes"),"* -text\n");Files.writeString(a.resolve("old.txt"),"old\n");Files.writeString(a.resolve("edited.txt"),"base\n");
   git.add().addFilepattern(".").call();git.commit().setMessage("base").setAuthor("t","t@example.invalid").setCommitter("t","t@example.invalid").call();
   var config=git.getRepository().getConfig();config.setString("remote","origin","url",url);config.save();
  }
  try(var head=PeerRuntime.createAutomatic(a,url,"Head",s->{})){
   Files.delete(a.resolve("old.txt"));Files.writeString(a.resolve("edited.txt"),"accepted\n");Files.writeString(a.resolve("new.txt"),"new\n");
   head.workspace().rescan();head.publishDrafts();head.setPolicy("","",false);Files.writeString(a.resolve("edited.txt"),"unpublished\n");head.workspace().rescan();
   var actual=head.advertisement();var offer=new SessionAdvertisement(actual.session(),actual.name(),actual.head(),actual.repositoryKey(),actual.pin(),
    List.of("127.0.0.1"),actual.controlPort(),actual.dataPort(),actual.bootstrapPort(),actual.joinMode(),actual.generation(),0);
   try(var guest=PeerRuntime.joinAutomatic(temp.resolve("B"),offer,"Guest",s->{})){
    assertFalse(Files.exists(temp.resolve("B/old.txt")));assertEquals("accepted\n",Files.readString(temp.resolve("B/edited.txt")));assertEquals("new\n",Files.readString(temp.resolve("B/new.txt")));
    assertTrue(guest.workspace().states().stream().allMatch(s->s.status()==vn.peercode.domain.model.WorkspaceSyncStatus.SYNCHRONIZED));
    assertTrue(guest.workspace().outbox().isEmpty());
   }
  }
 }
}
