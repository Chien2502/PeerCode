package vn.peercode.session;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class AppDiscoveryTest{
 @Test void multicastsToMultipleInstancesAndRepliesImmediately()throws Exception{
  try(var head=new AppDiscoveryService(0);var b=new AppDiscoveryService(head.port());var c=new AppDiscoveryService(head.port())){
   var offer=new SessionAdvertisement(UUID.randomUUID().toString(),"Demo","Head","repo","a".repeat(64),
    List.of("127.0.0.1"),12345,12346,0,"OPEN",1,System.currentTimeMillis());
   head.publish(offer);b.query();c.query();
   long deadline=System.nanoTime()+7_000_000_000L;
   while((b.sessions().isEmpty()||c.sessions().isEmpty())&&System.nanoTime()<deadline)Thread.sleep(100);
   assertEquals(offer.session(),b.sessions().getFirst().session());assertEquals(1,b.sessions().size());assertEquals(1,c.sessions().size());
  }
 }
 @Test void rejectsMalformedAndUsesPacketSource()throws Exception{
  var offer=new SessionAdvertisement(UUID.randomUUID().toString(),"Demo","Head","","b".repeat(64),List.of("192.168.0.2"),1234,1235,0,"OPEN",1,0);
  var parsed=SessionAdvertisement.from(offer.fields("OFFER"),"192.168.0.3",100);
  assertEquals("192.168.0.3",parsed.hosts().getFirst());
  var bad=new HashMap<>(offer.fields("OFFER"));bad.put("control","0");
  assertThrows(java.io.IOException.class,()->SessionAdvertisement.from(bad,"192.168.0.3",100));
 }
}

