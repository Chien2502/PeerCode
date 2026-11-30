package vn.peercode.branch;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.List;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.runtime.BranchIntegrationRuntime;
import vn.peercode.session.SessionAdvertisement;
class BranchRuntimeWorkflowTest{
 @TempDir Path dir;
 @Test void offlineSelectedPeerIsNotSilentlyDroppedFromTheIntegration()throws Exception{
  Path a=dir.resolve("offline-A"),b=dir.resolve("offline-B");String url="https://github.com/test/offline-"+dir.getFileName()+".git";
  try(var git=Git.init().setDirectory(a.toFile()).call()){Files.writeString(a.resolve("base.txt"),"base\n");BranchInspectionTest.commit(git,"base");var c=git.getRepository().getConfig();c.setString("remote","origin","url",url);c.save();}
  try(var git=Git.cloneRepository().setURI(a.toString()).setDirectory(b.toFile()).call()){var c=git.getRepository().getConfig();c.setString("remote","origin","url",url);c.save();Files.writeString(b.resolve("guest.txt"),"guest checkpoint\n");BranchInspectionTest.commit(git,"guest");}
  try(var head=BranchIntegrationRuntime.create(a,url,"Head")){
   long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15);while(System.nanoTime()<deadline&&(head.latest()==null||head.busy())){head.tick();Thread.sleep(100);}
   assertNotNull(head.latest());assertEquals("CLEAN",head.latest().status());
   var ad=head.advertisement();var loop=new SessionAdvertisement(ad.session(),ad.name(),ad.head(),ad.repositoryKey(),ad.pin(),List.of("127.0.0.1"),ad.controlPort(),ad.dataPort(),ad.bootstrapPort(),ad.joinMode(),ad.generation(),ad.seen());
   var guest=BranchIntegrationRuntime.join(b,loop,"Guest");
   try{
    head.tick();var guestSource=head.sources().stream().filter(s->s.checkpoint().name().equals("Guest")).findFirst().orElseThrow();
    head.select(guestSource.key(),false);guest.close();head.select(guestSource.key(),true);
    deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15);while(System.nanoTime()<deadline){head.tick();if(head.latest()!=null&&head.latest().inputs().size()==2&&"WAITING_ARTIFACT".equals(head.latest().status())&&!head.busy())break;Thread.sleep(100);}
    assertNotNull(head.latest());assertEquals("WAITING_ARTIFACT",head.latest().status(),head.latest().message());
    assertEquals(2,head.latest().inputs().size(),"Offline selected peers must remain in the input manifest");
    assertTrue(head.sources().stream().anyMatch(s->s.checkpoint().name().equals("Guest")&&s.selected()&&!s.active()));
   }finally{guest.close();}
  }
 }
 @Test void headPullsSavedBranchBundlesAndGuestDownloadsCleanIntegration()throws Exception{
  Path a=dir.resolve("A"),b=dir.resolve("B");String url="https://github.com/test/workflow-"+dir.getFileName()+".git";
  try(var git=Git.init().setDirectory(a.toFile()).call()){
   Files.writeString(a.resolve(".gitattributes"),"* -text\n");Files.writeString(a.resolve("shared.txt"),"base\n");BranchInspectionTest.commit(git,"base");
   var c=git.getRepository().getConfig();c.setString("remote","origin","url",url);c.save();git.checkout().setCreateBranch(true).setName("feature/head").call();
   Files.writeString(a.resolve("shared.txt"),"staged version\n");git.add().addFilepattern("shared.txt").call();Files.writeString(a.resolve("shared.txt"),"unstaged worktree version\n");
  }
  try(var git=Git.cloneRepository().setURI(a.toString()).setDirectory(b.toFile()).call()){
   var c=git.getRepository().getConfig();c.setString("remote","origin","url",url);c.save();git.checkout().setCreateBranch(true).setName("feature/guest").call();
   Files.writeString(b.resolve("guest.txt"),"uncommitted guest\n");
  }
  byte[] ai=Files.readAllBytes(a.resolve(".git/index")),bi=Files.readAllBytes(b.resolve(".git/index"));
  try(var head=BranchIntegrationRuntime.create(a,url,"Head")){
   var ad=head.advertisement();var loop=new SessionAdvertisement(ad.session(),ad.name(),ad.head(),ad.repositoryKey(),ad.pin(),List.of("127.0.0.1"),ad.controlPort(),ad.dataPort(),ad.bootstrapPort(),ad.joinMode(),ad.generation(),ad.seen());
   try(var guest=BranchIntegrationRuntime.join(b,loop,"Guest")){
    long deadline=System.nanoTime()+20_000_000_000L;
    while(System.nanoTime()<deadline){
     head.tick();guest.tick();
     if(head.latest()!=null&&head.latest().inputs().size()==2&&head.latest().status().equals("CLEAN")&&!head.busy()){
      try{Path preview=guest.previewFolder();assertEquals("uncommitted guest\n",Files.readString(preview.resolve("guest.txt")));break;}
      catch(java.io.IOException e){Thread.sleep(100);}
     }else Thread.sleep(100);
    }
    assertNotNull(head.latest());assertEquals(2,head.latest().inputs().size(),head.report());assertEquals("CLEAN",head.latest().status(),head.report());
    assertEquals("uncommitted guest\n",Files.readString(guest.previewFolder().resolve("guest.txt")));
    assertFalse(guest.history().isEmpty());assertTrue(guest.report(head.latest().id()).contains("Không chạy build"));
    assertTrue(head.htmlReport(head.latest().id()).contains("<table>"));
    assertTrue(guest.htmlReport(head.latest().id()).contains("<table>"));
    assertArrayEquals(ai,Files.readAllBytes(a.resolve(".git/index")));assertArrayEquals(bi,Files.readAllBytes(b.resolve(".git/index")));
    var clean=head.latest();String originalHead;try(var git=Git.open(a.toFile())){originalHead=git.getRepository().getFullBranch();}
    String exported=head.exportCleanRun(clean.id(),"peercode/test-export");
    try(var git=Git.open(a.toFile())){
     assertEquals(originalHead,git.getRepository().getFullBranch());assertEquals(clean.commit(),git.getRepository().resolve("refs/heads/peercode/test-export").name());
     assertArrayEquals(ai,Files.readAllBytes(a.resolve(".git/index")));assertEquals("unstaged worktree version\n",Files.readString(a.resolve("shared.txt")));
     assertThrows(java.io.IOException.class,()->head.exportCleanRun(clean.id(),"peercode/test-export"));
     assertThrows(java.io.IOException.class,()->head.exportCleanRun(clean.id(),"bad name"));
     assertEquals(clean.commit(),exported);
    }
   }
  }
 }
}

