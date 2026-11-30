package vn.peercode.session;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.net.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.workspace.*;
import vn.peercode.storage.*;
import vn.peercode.transfer.*;
class SessionIntegrationTest {
 @TempDir Path temp;
 @Test void durableCasIdempotencyPermissionsAndReplay()throws Exception{
  Path project=temp.resolve("project");Files.createDirectories(project);Files.writeString(project.resolve("App.txt"),"base");
  var blobs=new LocalBlobStore(project.resolve(".peercode"));var scope=ProjectFilePolicy.load(project);
  var manifest=new BaselineManifestBuilder(blobs).build(project,scope);String base=manifest.entries().getFirst().contentHash().value();
  Map<String,String> p=new LinkedHashMap<>(Map.of("id",UUID.randomUUID().toString(),"path","App.txt","exists","true","hash","a".repeat(64),
   "size","1","expected","0","baseExists","true","baseHash",base,"policyVersion","0"));
  Map<String,String> accepted;
  try(var store=new CoordinatorStore(temp.resolve("authority"),scope)){
   store.initialize("test","commit",manifest,"admin","127.0.0.1",1);
   assertEquals("PENDING",store.handle("dev","127.0.0.1",Map.of("action","JOIN","base","commit","baseline",manifest.digest().value(),"scope",scope.fingerprint(),"port","2")).get("status"));
   assertEquals("UNAUTHORIZED",store.handle("dev","127.0.0.1",Map.of("action","HEADS")).get("status"));
   store.handle("admin","localhost",Map.of("action","APPROVE","peer","dev","role","DEVELOPER"));
   p.put("action","PROPOSE");accepted=store.handle("admin","localhost",p);
   assertEquals("ACCEPTED",accepted.get("status"));assertEquals(accepted,store.handle("admin","localhost",p));
   var stale=new LinkedHashMap<>(p);stale.put("id",UUID.randomUUID().toString());assertEquals("STALE_HEAD",store.handle("admin","localhost",stale).get("status"));
   var denied=new LinkedHashMap<>(stale);denied.put("id",UUID.randomUUID().toString());assertEquals("OWNERSHIP_DENIED",store.handle("dev","localhost",denied).get("status"));
   var reused=new LinkedHashMap<>(p);reused.put("size","2");assertEquals("PROPOSAL_ID_REUSED",store.handle("admin","localhost",reused).get("status"));
  }
  try(var store=new CoordinatorStore(temp.resolve("authority"),scope)){
   assertEquals(accepted,store.handle("admin","localhost",p));
   assertEquals("1",store.handle("admin","localhost",Map.of("action","HEADS")).get("h0.revision"));
   assertTrue(Integer.parseInt(store.handle("admin","localhost",Map.of("action","EVENTS","after","0")).get("count"))>=2);
  }
 }
 @Test void mutualTlsEnrollmentRequiresApprovalAndDiscoveryWorks()throws Exception{
  Path project=temp.resolve("p");Files.createDirectories(project);
  var scope=ProjectFilePolicy.load(project);var baseline=new BaselineManifestBuilder(new LocalBlobStore(project.resolve(".peercode"))).build(project,scope);
  var admin=PeerIdentity.loadOrCreate(temp.resolve("admin"));var guest=PeerIdentity.loadOrCreate(temp.resolve("guest"));
  try(var store=new CoordinatorStore(temp.resolve("c"),scope)){
   store.initialize("test","commit",baseline,admin.pin().certificateFingerprint(),"127.0.0.1",1);
   try(var server=new CoordinatorServer(admin,InetAddress.getLoopbackAddress(),0,store);
       var discovery=new LanDiscovery(0)){
    var client=new CoordinatorClient(guest,new InetSocketAddress("127.0.0.1",server.port()),admin.pin());
    assertEquals("PENDING",client.call("JOIN",Map.of("base","commit","baseline",baseline.digest().value(),"scope",scope.fingerprint(),"port","23456")).get("status"));
    assertEquals("UNAUTHORIZED",client.call("HEADS",Map.of()).get("status"));
    store.handle(admin.pin().certificateFingerprint(),"localhost",Map.of("action","APPROVE","peer",guest.pin().certificateFingerprint()));
    assertEquals("OK",client.call("HEADS",Map.of()).get("status"));
    String session=client.call("HEARTBEAT",Map.of()).get("session");
    discovery.announce(InetAddress.getLoopbackAddress(),discovery.port(),"test",session,server.port());
    long deadline=System.nanoTime()+2_000_000_000L;
    while(discovery.sessions().isEmpty()&&System.nanoTime()<deadline)Thread.sleep(20);
    assertEquals(1,discovery.sessions().size());
   }
  }
 }
}
