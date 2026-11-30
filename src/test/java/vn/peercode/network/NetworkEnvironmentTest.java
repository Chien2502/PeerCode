package vn.peercode.network;
import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class NetworkEnvironmentTest {
 @Test void prefersLanWithoutAdvertisingWildcardOrLoopback()throws Exception{
  var n=new NetworkEnvironmentService(()->List.of(new NetworkEnvironmentService.Adapter("vpn","10.0.0.2","",100),
   new NetworkEnvironmentService.Adapter("wifi","192.168.1.3","192.168.1.255",0),
   new NetworkEnvironmentService.Adapter("lo","127.0.0.1","",0),new NetworkEnvironmentService.Adapter("all","0.0.0.0","",0)));
  assertEquals("192.168.1.3",n.preferredAddress());assertEquals(2,n.adapters().size());
 }
 @Test void noLanHasExplicitLocalFallback()throws Exception{
  var n=new NetworkEnvironmentService(List::of);assertTrue(n.adapters().isEmpty());assertEquals("127.0.0.1",n.preferredAddress());
 }
 @Test void osAllocatesListenerWhileOtherPortIsOccupiedAndRouteIsLocal()throws Exception{
  try(ServerSocket first=new ServerSocket(0);ServerSocket second=new ServerSocket(0)){
   assertNotEquals(first.getLocalPort(),second.getLocalPort());assertTrue(second.getLocalPort()>0);
   assertEquals("127.0.0.1",NetworkEnvironmentService.routeTo("127.0.0.1",first.getLocalPort()));
  }
 }
}

