package vn.peercode.bootstrap;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.eclipse.jgit.api.Git;
import vn.peercode.runtime.PeerRuntime;
import vn.peercode.session.*;
import vn.peercode.transfer.*;
class BootstrapIntegrationTest{
 @TempDir Path temp;
 Path fixture()throws Exception{
  Path a=temp.resolve("A");try(var git=Git.init().setDirectory(a.toFile()).call()){
   Files.writeString(a.resolve(".gitattributes"),"* -text\n");Files.writeString(a.resolve("main.txt"),"base\r\n");
   git.add().addFilepattern(".").call();git.commit().setMessage("base").setAuthor("test","a@example.invalid").setCommitter("test","a@example.invalid").call();
   var config=git.getRepository().getConfig();config.setString("remote","origin","url","https://github.com/demo/project.git");config.save();
  }
  Files.writeString(a.resolve(".peercodeignore"),"scratch/**\n");return a;
 }
 @Test void receivesHistoryRawBaselineAndCompletesEnrollmentWithoutGithub()throws Exception{
  Path a=fixture(),b=temp.resolve("B");
  try(var head=PeerRuntime.create(a,"Demo","127.0.0.1",0,0,0)){
   head.enableOnboarding("https://github.com/demo/project.git");
   var advertised=head.advertisement();var offer=new SessionAdvertisement(advertised.session(),advertised.name(),advertised.head(),advertised.repositoryKey(),advertised.pin(),
    List.of("127.0.0.1"),advertised.controlPort(),advertised.dataPort(),advertised.bootstrapPort(),advertised.joinMode(),advertised.generation(),0);
   assertEquals(b,BootstrapClient.prepare(b,offer,"B",s->{}));assertEquals("base\r\n",Files.readString(b.resolve("main.txt")));
   try(var source=Git.open(a.toFile());var guestGit=Git.open(b.toFile())){
    assertEquals(source.getRepository().resolve("HEAD"),guestGit.getRepository().resolve("HEAD"));
    assertEquals("https://github.com/demo/project.git",guestGit.getRepository().getConfig().getString("remote","origin","url"));
   }
   try(var guest=PeerRuntime.joinAutomatic(b,offer,"B",s->{})){
    guest.tick();assertEquals("ACTIVE",guest.network());
    Files.writeString(b.resolve("main.txt"),"from B\n");guest.workspace().rescan();guest.publishDrafts();head.tick();
    assertTrue(head.workspace().state(new vn.peercode.domain.model.RelativeProjectPath("main.txt")).known().head().revision().value()>0);
   }
  }
 }
 @Test void provisionedIdentityCannotPublishAndWrongGrantCannotDownload()throws Exception{
  Path a=fixture();
  try(var head=PeerRuntime.create(a,"Demo","127.0.0.1",0,0,0)){
   head.enableOnboarding("https://github.com/demo/project.git");var offer=head.advertisement();
   var identity=PeerIdentity.loadOrCreate(temp.resolve("identity"));
   var client=new CoordinatorClient(identity,new java.net.InetSocketAddress("127.0.0.1",offer.controlPort()),new TlsPeerIdentity(head.id()));
   var grant=client.call("BEGIN_JOIN",Map.of("attempt",UUID.randomUUID().toString()));
   assertEquals("OK",grant.get("status"));assertEquals("UNAUTHORIZED",client.call("PROPOSE",Map.of()).get("status"));
   assertEquals("DENIED",client.call("BASE_MANIFEST",Map.of("grant","wrong")).get("status"));
   assertThrows(java.io.IOException.class,()->ArtifactTransferService.fetch(identity,head.id(),
    new java.net.InetSocketAddress("127.0.0.1",offer.bootstrapPort()),Map.of("session",offer.session(),"grant","wrong","type","BUNDLE"),
    temp.resolve("bad.bundle"),grant.get("hash"),Long.parseLong(grant.get("size")),GitBundleService.MAX_BUNDLE,s->{}));
   assertFalse(Files.exists(temp.resolve("bad.bundle")));
  }
 }
 @Test void neverOverwritesExistingTargetAndCanonicalizesGithub()throws Exception{
  Path b=temp.resolve("existing");Files.createDirectory(b);Files.writeString(b.resolve("mine"),"protected");
  assertThrows(java.io.IOException.class,()->BootstrapJournal.open(b,"s","p"));assertEquals("protected",Files.readString(b.resolve("mine")));
  assertEquals(RepositorySetupService.repositoryKey("git@github.com:Owner/Repo.git"),RepositorySetupService.repositoryKey("https://github.com/owner/repo"));
  assertThrows(java.io.IOException.class,()->RepositorySetupService.canonicalUrl("https://github.com/x/y?token=secret"));
 }
 @Test void cancelledOnboardingRetainsIdentityAndCanRetrySameTarget()throws Exception{
  Path a=fixture(),b=temp.resolve("retry");
  try(var head=PeerRuntime.create(a,"Demo","127.0.0.1",0,0,0)){
   head.enableOnboarding("https://github.com/demo/project.git");var s=head.advertisement();
   var offer=new SessionAdvertisement(s.session(),s.name(),s.head(),s.repositoryKey(),s.pin(),List.of("127.0.0.1"),s.controlPort(),s.dataPort(),s.bootstrapPort(),s.joinMode(),s.generation(),0);
   assertThrows(java.io.IOException.class,()->BootstrapClient.prepare(b,offer,"B",message->{if(message.contains("Đang nhận Git"))Thread.currentThread().interrupt();}));
   Thread.interrupted();assertFalse(Files.exists(b));
   Path keys=temp.resolve(".retry.peercode-onboarding/worktree/.peercode");String before=PeerIdentity.loadOrCreate(keys).pin().certificateFingerprint();
   assertEquals(b,BootstrapClient.prepare(b,offer,"B",message->{}));
   assertEquals(before,PeerIdentity.loadOrCreate(b.resolve(".peercode")).pin().certificateFingerprint());
   try(var guest=PeerRuntime.joinAutomatic(b,offer,"B",message->{})){
    assertEquals("ACTIVE",guest.network());assertFalse(Files.exists(temp.resolve(".retry.peercode-onboarding")));
   }
  }finally{Thread.interrupted();}
 }
}
