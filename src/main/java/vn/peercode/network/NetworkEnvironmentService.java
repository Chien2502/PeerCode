package vn.peercode.network;
import java.io.*;
import java.net.*;
import java.util.*;
/** Local interface inventory; no Internet requests and no subnet scanning. */
public final class NetworkEnvironmentService {
 public record Adapter(String name,String address,String broadcast,int priority){}
 @FunctionalInterface public interface Provider { List<Adapter> read()throws IOException; }
 private final Provider provider;
 public NetworkEnvironmentService(){this(NetworkEnvironmentService::readSystem);}
 public NetworkEnvironmentService(Provider provider){this.provider=provider;}
 public List<Adapter> adapters()throws IOException{
  return provider.read().stream().filter(a->!a.address().startsWith("127.")&&!a.address().equals("0.0.0.0"))
   .sorted(Comparator.comparingInt(Adapter::priority).thenComparing(Adapter::name).thenComparing(Adapter::address)).distinct().toList();
 }
 public String preferredAddress()throws IOException{return adapters().stream().map(Adapter::address).findFirst().orElse("127.0.0.1");}
 public static String routeTo(String host,int port)throws IOException{
  try(DatagramSocket socket=new DatagramSocket()){socket.connect(InetAddress.getByName(host),port);return socket.getLocalAddress().getHostAddress();}
 }
 private static List<Adapter> readSystem()throws IOException{
  List<Adapter> result=new ArrayList<>();
  for(NetworkInterface network:Collections.list(NetworkInterface.getNetworkInterfaces())){
   if(!network.isUp()||network.isLoopback())continue;
   String n=(network.getName()+" "+network.getDisplayName()).toLowerCase(Locale.ROOT);
   int score=network.isPointToPoint()?100:0;
   if(network.isVirtual()||n.matches(".*(vpn|virtual|hyper-v|vmware|vbox|docker|wsl|tailscale|wireguard|tunnel).*"))score+=50;
   for(InterfaceAddress address:network.getInterfaceAddresses())if(address.getAddress() instanceof Inet4Address)
    result.add(new Adapter(network.getName(),address.getAddress().getHostAddress(),address.getBroadcast()==null?"":address.getBroadcast().getHostAddress(),score));
  }return result;
 }
}

