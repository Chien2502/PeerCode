package vn.peercode.network;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.session.CoordinatorStore;
import vn.peercode.workspace.*;
import vn.peercode.storage.LocalBlobStore;
class EndpointGenerationTest{
 @TempDir Path root;
 @Test void staleEndpointCannotReplaceNewAddress()throws Exception{
  var scope=ProjectFilePolicy.load(root);var baseline=new BaselineManifestBuilder(new LocalBlobStore(root.resolve(".peercode"))).build(root,scope);
  try(var store=new CoordinatorStore(root.resolve(".peercode"),scope)){
   store.initialize("s","base",baseline,"admin","192.168.1.1",1234);
   var fresh=store.handle("admin","192.168.1.2",Map.of("action","HEARTBEAT","port","2345","generation","20"));assertEquals("OK",fresh.get("status"));
   var stale=store.handle("admin","192.168.1.3",Map.of("action","HEARTBEAT","port","3456","generation","19"));assertEquals("STALE_ENDPOINT",stale.get("status"));
   var members=store.handle("admin","127.0.0.1",Map.of("action","MEMBERS"));assertEquals("192.168.1.2",members.get("m0.host"));assertEquals("2345",members.get("m0.port"));
  }
 }
 @Test void diagnosticsDoNotClaimRemoteConnectivity()throws Exception{
  assertTrue(NetworkDiagnosticsService.report("", "").contains("không chứng minh máy khác"));
 }
}

