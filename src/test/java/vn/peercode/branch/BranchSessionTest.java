package vn.peercode.branch;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.runtime.BranchIntegrationRuntime;
import vn.peercode.session.SessionAdvertisement;

class BranchSessionTest {
 @TempDir Path dir;
 @Test void acceptsDifferentHeadsAndSameBranchLabelWithPersistentRegistry()throws Exception {
  String url="https://github.com/test/branch-"+dir.getFileName()+".git";
  Path a=dir.resolve("A"),b=dir.resolve("B");
  try(var git=Git.init().setDirectory(a.toFile()).call()){
   Files.writeString(a.resolve("base.txt"),"base\n");BranchInspectionTest.commit(git,"base");
   var c=git.getRepository().getConfig();c.setString("remote","origin","url",url);c.save();
  }
  try(var git=Git.cloneRepository().setURI(a.toString()).setDirectory(b.toFile()).call()){
   git.getRepository().getConfig().setString("remote","origin","url",url);git.getRepository().getConfig().save();
   Files.writeString(b.resolve("bob.txt"),"bob\n");BranchInspectionTest.commit(git,"bob");
  }
  String session,identity;
  try(var head=BranchIntegrationRuntime.create(a,url,"Head")){
   var ad=head.advertisement();session=ad.session();identity=head.id();
   var loopback=new SessionAdvertisement(ad.session(),ad.name(),ad.head(),ad.repositoryKey(),ad.pin(),java.util.List.of("127.0.0.1"),ad.controlPort(),ad.dataPort(),ad.bootstrapPort(),ad.joinMode(),ad.generation(),ad.seen());
   try(var guest=BranchIntegrationRuntime.join(b,loopback,"Bob")){
    head.tick();guest.tick();assertEquals(2,head.sources().size());assertEquals(2,guest.sources().size());
    assertEquals(head.local().branch(),guest.local().branch());assertNotEquals(head.local().head(),guest.local().head());
    assertThrows(java.io.IOException.class,()->BranchIntegrationRuntime.create(b,url,"Duplicate"));
   }
  }
  try(var resumed=BranchIntegrationRuntime.create(a,url,"Head")){
   assertEquals(session,resumed.advertisement().session());assertEquals(identity,resumed.id());assertEquals(2,resumed.sources().size());
   assertFalse(resumed.activity("mở phiên").isEmpty(),"Branch session event history should survive restart");
  }
 }
}

