package vn.peercode.session;
import java.io.*;
import java.net.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Small UDP announcements are hints only; joining still requires a separately confirmed pin. */
public final class LanDiscovery implements AutoCloseable {
    public record Found(String name,String host,int port,String session,Instant seen){}
    private final DatagramSocket socket;
    private final ConcurrentHashMap<String,Found> found=new ConcurrentHashMap<>();
    private volatile boolean running=true;
    public LanDiscovery(int port)throws SocketException {
        socket=new DatagramSocket(null);socket.setReuseAddress(true);socket.bind(new InetSocketAddress(port));
        socket.setBroadcast(true);socket.setSoTimeout(1000);
        Thread.ofVirtual().name("discovery").start(()->{
            while(running)try{
                byte[] bytes=new byte[1201];DatagramPacket packet=new DatagramPacket(bytes,bytes.length);socket.receive(packet);
                if(packet.getLength()>1200)continue;
                Map<String,String> data=MetadataWire.decode(Arrays.copyOf(bytes,packet.getLength()));
                if(!"ANNOUNCE".equals(data.get("action")))continue;
                int control=Integer.parseInt(data.get("port"));
                if(control<1||control>65535||data.get("name").length()>80)continue;
                String id=UUID.fromString(data.get("session")).toString();
                if(found.size()<64||found.containsKey(id))found.put(id,new Found(data.get("name"),packet.getAddress().getHostAddress(),control,id,Instant.now()));
            }catch(SocketTimeoutException ignored){}catch(IOException|RuntimeException ignored){}
        });
    }
    public void announce(InetAddress address,int port,String name,String session,int controlPort)throws IOException {
        byte[] bytes=MetadataWire.encode(Map.of("action","ANNOUNCE","name",name,"session",session,"port",Integer.toString(controlPort)));
        if(bytes.length>1200)throw new IOException("Discovery packet too large");
        socket.send(new DatagramPacket(bytes,bytes.length,address,port));
    }
    public List<Found> sessions() {
        found.entrySet().removeIf(e->e.getValue().seen().plusSeconds(10).isBefore(Instant.now()));
        return List.copyOf(found.values());
    }
    public int port(){return socket.getLocalPort();}
    @Override public void close(){running=false;socket.close();}
}

