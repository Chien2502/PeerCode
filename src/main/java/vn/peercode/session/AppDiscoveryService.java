package vn.peercode.session;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import vn.peercode.network.NetworkEnvironmentService;
/** Always-on multicast + directed broadcast with per-instance unicast query replies. */
public final class AppDiscoveryService implements AutoCloseable{
 public static final int PORT=45454;
 private final InetAddress group;
 private final MulticastSocket listener,outgoing;
 private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
 private final ConcurrentHashMap<String,SessionAdvertisement> found=new ConcurrentHashMap<>();
 private final Set<String> joined=ConcurrentHashMap.newKeySet();
 private final NetworkEnvironmentService networks=new NetworkEnvironmentService();
 private volatile SessionAdvertisement publishing;
 private volatile boolean closed;
 private volatile String error="";
 private String networkSignature="";
 public AppDiscoveryService()throws IOException{this(PORT);}
 public AppDiscoveryService(int port)throws IOException{
  group=InetAddress.getByName("239.255.42.99");
  listener=new MulticastSocket(null);listener.setReuseAddress(true);listener.bind(new InetSocketAddress(port));listener.setSoTimeout(1000);
  outgoing=new MulticastSocket(0);outgoing.setTimeToLive(1);outgoing.setBroadcast(true);outgoing.setSoTimeout(1000);
  refreshInterfaces();
  Thread.ofVirtual().name("lan-listener").start(()->receive(listener));
  Thread.ofVirtual().name("lan-replies").start(()->receive(outgoing));
  timer.scheduleWithFixedDelay(()->{try{boolean changed=refreshInterfaces();if(publishing!=null)sendAll(publishing.fields("ANNOUNCE"));else if(changed)query();}catch(IOException e){error=e.getMessage();}},0,2,TimeUnit.SECONDS);
  query();
 }
 public void publish(SessionAdvertisement value){publishing=value;}
 public void withdraw(){publishing=null;}
 public int port(){return listener.getLocalPort();}
 public String diagnostic(){return error;}
 public List<SessionAdvertisement> sessions(){
  long now=System.currentTimeMillis();found.entrySet().removeIf(e->now-e.getValue().seen()>10000);
  return found.values().stream().sorted(Comparator.comparing(SessionAdvertisement::name).thenComparing(SessionAdvertisement::session)).toList();
 }
 public void query(){try{sendAll(Map.of("action","DISCOVER","version","2"));}catch(IOException e){error=e.getMessage();}}
 private synchronized boolean refreshInterfaces()throws IOException{
  var adapters=networks.adapters();String signature=adapters.toString();boolean changed=!signature.equals(networkSignature);networkSignature=signature;
  if(changed){
   for(String name:List.copyOf(joined)){var n=NetworkInterface.getByName(name);if(n!=null)try{listener.leaveGroup(new InetSocketAddress(group,port()),n);}catch(IOException ignored){}}
   joined.clear();
  }
  Set<String> current=new HashSet<>();
  for(var a:adapters){
   NetworkInterface n=NetworkInterface.getByName(a.name());if(n==null||!n.supportsMulticast())continue;current.add(a.name());
   if(joined.add(a.name()))try{listener.joinGroup(new InetSocketAddress(group,port()),n);}catch(IOException e){joined.remove(a.name());error=e.getMessage();}
  }
  for(String name:List.copyOf(joined))if(!current.contains(name)){
   NetworkInterface n=NetworkInterface.getByName(name);if(n!=null)try{listener.leaveGroup(new InetSocketAddress(group,port()),n);}catch(IOException ignored){}
   joined.remove(name);
  }
  return changed;
 }
 private synchronized void sendAll(Map<String,String> fields)throws IOException{
  byte[] bytes=MetadataWire.encode(fields);if(bytes.length>1200)throw new IOException("Discovery packet limit");
  IOException failed=null;boolean sent=false;
  for(var a:networks.adapters())try{
   var n=NetworkInterface.getByName(a.name());
   if(n!=null&&n.supportsMulticast()){outgoing.setNetworkInterface(n);outgoing.send(new DatagramPacket(bytes,bytes.length,group,port()));sent=true;}
   if(!a.broadcast().isEmpty()){outgoing.send(new DatagramPacket(bytes,bytes.length,InetAddress.getByName(a.broadcast()),port()));sent=true;}
  }catch(IOException e){failed=e;}
  if(sent)error="";else if(failed!=null)throw failed;
 }
 private void receive(DatagramSocket socket){
  while(!closed)try{
   byte[] bytes=new byte[1201];DatagramPacket packet=new DatagramPacket(bytes,bytes.length);socket.receive(packet);
   if(packet.getLength()>1200)continue;var m=MetadataWire.decode(Arrays.copyOf(bytes,packet.getLength()));
   if(!"2".equals(m.get("version")))continue;
   if("DISCOVER".equals(m.get("action"))&&publishing!=null){
    byte[] offer=MetadataWire.encode(publishing.fields("OFFER"));
    synchronized(this){outgoing.send(new DatagramPacket(offer,offer.length,packet.getAddress(),packet.getPort()));}
   }else if("HEAD_CLOSED".equals(m.get("action"))){
    var value=SessionAdvertisement.from(m,packet.getAddress().getHostAddress(),System.currentTimeMillis());
    found.computeIfPresent(value.session(),(k,old)->old.pin().equals(value.pin())&&(old.term()<value.term()||(old.term()==value.term()&&old.generation()<=value.generation()))?null:old);
   }else if(List.of("OFFER","ANNOUNCE").contains(m.getOrDefault("action",""))){
    var s=SessionAdvertisement.from(m,packet.getAddress().getHostAddress(),System.currentTimeMillis());
    String key=s.session();
    if(found.size()<64||found.containsKey(key))found.compute(key,(k,old)->shouldReplace(old,s)?s:old);
   }
  }catch(SocketTimeoutException ignored){}catch(IOException|RuntimeException e){if(!closed)error=e.getMessage();}
 }
 private static boolean shouldReplace(SessionAdvertisement old,SessionAdvertisement candidate){
  if(old==null)return true;
  if(candidate.term()!=old.term())return candidate.term()>old.term();
  if(candidate.pin().equals(old.pin()))return candidate.generation()>=old.generation();
  return candidate.generation()>old.generation();
 }
 @Override public void close(){closed=true;timer.shutdownNow();if(publishing!=null)try{sendAll(publishing.fields("HEAD_CLOSED"));}catch(IOException ignored){}listener.close();outgoing.close();}
}
