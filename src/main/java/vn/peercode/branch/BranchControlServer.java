package vn.peercode.branch;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import vn.peercode.session.MetadataWire;
import vn.peercode.transfer.*;

/** Dedicated BRANCH_INTEGRATION endpoint; no weakening of legacy coordinator invariants. */
public final class BranchControlServer implements AutoCloseable {
 @FunctionalInterface public interface Handler{Map<String,String> call(String id,String host,Map<String,String> request)throws IOException;}
 private final SSLServerSocket listener;
 private final ExecutorService workers=Executors.newVirtualThreadPerTaskExecutor();
 private final Semaphore slots=new Semaphore(16);
 private final Set<SSLSocket> sockets=ConcurrentHashMap.newKeySet();
 private volatile boolean closed;
 public BranchControlServer(PeerIdentity identity,Handler handler)throws IOException {
  listener=(SSLServerSocket)TlsContexts.mutualServer(identity,id->true).getServerSocketFactory().createServerSocket(0,32,InetAddress.getByName("0.0.0.0"));
  listener.setNeedClientAuth(true);listener.setEnabledProtocols(new String[]{"TLSv1.3"});
  Thread.ofVirtual().name("branch-control").start(()->{while(!closed)try{
   var socket=(SSLSocket)listener.accept();if(!slots.tryAcquire()){socket.close();continue;}
   sockets.add(socket);workers.submit(()->{
    try(socket){socket.setSoTimeout(15000);socket.startHandshake();
     String id=TlsPeerIdentity.from((java.security.cert.X509Certificate)socket.getSession().getPeerCertificates()[0]).certificateFingerprint();
     var req=MetadataWire.receive(socket.getInputStream());Map<String,String> response;
     try{response=handler.call(id,socket.getInetAddress().getHostAddress(),req);}
     catch(IOException|RuntimeException e){response=Map.of("status","ERROR","message",Objects.toString(e.getMessage(),"Request rejected"));}
     MetadataWire.send(socket.getOutputStream(),response);
    }catch(IOException ignored){}finally{sockets.remove(socket);slots.release();}
   });
  }catch(IOException e){if(!closed)closed=true;}});
 }
 public int port(){return listener.getLocalPort();}
 public void close()throws IOException {closed=true;listener.close();for(var s:sockets)try{s.close();}catch(IOException ignored){}workers.close();}
}

