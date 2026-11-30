package vn.peercode.session;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.storage.*;
import vn.peercode.workspace.*;
class AuthorityFaultTest {
 @TempDir Path project;
 private Map<String,String> proposal(String path,String expected,String baseHash,boolean baseExists,boolean exists){
  Map<String,String> p=new LinkedHashMap<>();
  p.put("action","PROPOSE");p.put("id",UUID.randomUUID().toString());p.put("path",path);p.put("expected",expected);
  p.put("baseHash",baseHash);p.put("baseExists",Boolean.toString(baseExists));p.put("exists",Boolean.toString(exists));
  p.put("hash",exists?"a".repeat(64):"");p.put("size",exists?"1":"0");p.put("policyVersion","0");return p;
 }
 @Test void concurrentCasTombstoneAndOldRetryPreserveMonotonicHistory()throws Exception{
  Files.writeString(project.resolve("App.txt"),"base");var scope=ProjectFilePolicy.load(project);
  var baseline=new BaselineManifestBuilder(new LocalBlobStore(project.resolve(".peercode"))).build(project,scope);
  String hash=baseline.entries().getFirst().contentHash().value();
  try(var store=new CoordinatorStore(project.resolve(".peercode"),scope);var pool=Executors.newFixedThreadPool(8)){
   store.initialize("test","commit",baseline,"admin","localhost",1);
   List<Callable<Map<String,String>>> tasks=new ArrayList<>();
   for(int i=0;i<16;i++){var p=proposal("App.txt","0",hash,true,true);tasks.add(()->store.handle("admin","localhost",p));}
   int accepted=0;for(var result:pool.invokeAll(tasks))if(result.get().get("status").equals("ACCEPTED"))accepted++;
   assertEquals(1,accepted);
   var deletion=proposal("App.txt","1","a".repeat(64),true,false);var deleted=store.handle("admin","localhost",deletion);assertEquals("2",deleted.get("revision"));
   var restored=store.handle("admin","localhost",proposal("App.txt","2","",false,true));assertEquals("3",restored.get("revision"));
   assertEquals(deleted,store.handle("admin","localhost",deletion));
   assertEquals("3",store.handle("admin","localhost",Map.of("action","HEAD","path","App.txt")).get("revision"));
  }
 }
 @Test void longestPrefixObserverAndAdminCodeRulesAreEnforced()throws Exception{
  var scope=ProjectFilePolicy.load(project);
  var baseline=new BaselineManifestBuilder(new LocalBlobStore(project.resolve(".peercode"))).build(project,scope);
  try(var store=new CoordinatorStore(project.resolve(".peercode"),scope)){
   store.initialize("test","commit",baseline,"admin","localhost",1);
   store.handle("dev","localhost",Map.of("action","JOIN","name","dev","base","commit","baseline",baseline.digest().value(),"scope",scope.fingerprint(),"port","2"));
   store.handle("admin","localhost",Map.of("action","APPROVE","peer","dev"));
   store.handle("admin","localhost",Map.of("action","SET_POLICY","version","0","prefix","frontend","owners","dev","shared","false"));
   assertEquals("OWNERSHIP_DENIED",store.handle("admin","localhost",Map.of("action","CAN_WRITE","path","frontend/A.txt")).get("status"));
   assertEquals("OK",store.handle("dev","localhost",Map.of("action","CAN_WRITE","path","frontend/A.txt")).get("status"));
   assertEquals("OK",store.handle("admin","localhost",Map.of("action","CAN_WRITE","path","frontend-other/A.txt")).get("status"));
   store.handle("admin","localhost",Map.of("action","APPROVE","peer","dev","role","OBSERVER"));
   assertEquals("OWNERSHIP_DENIED",store.handle("dev","localhost",Map.of("action","CAN_WRITE","path","frontend/A.txt")).get("status"));
   store.handle("admin","localhost",Map.of("action","REVOKE","peer","dev"));
   assertEquals("UNAUTHORIZED",store.handle("dev","localhost",Map.of("action","HEADS")).get("status"));
  }
 }
}

