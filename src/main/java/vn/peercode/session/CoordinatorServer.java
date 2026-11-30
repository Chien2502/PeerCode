package vn.peercode.session;
import java.io.*;
import java.net.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import vn.peercode.transfer.*;

/** One authenticated, bounded RPC per TLS connection. Pending identities can only INFO/JOIN. */
public final class CoordinatorServer implements AutoCloseable {
    private final SSLServerSocket listener;
    private final CoordinatorStore store;
    private final ExecutorService workers=Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore slots=new Semaphore(16);
    private final Set<SSLSocket> open=ConcurrentHashMap.newKeySet();
    private volatile boolean running=true;
    @FunctionalInterface public interface Extension { Map<String,String> handle(String id,String host,Map<String,String> request)throws IOException; }
    private volatile Extension extension;
    public void setExtension(Extension extension){this.extension=extension;}
    public CoordinatorServer(PeerIdentity identity,InetAddress bind,int port,CoordinatorStore store)throws IOException {
        this.store=store;
        listener=(SSLServerSocket)TlsContexts.mutualServer(identity,id->true).getServerSocketFactory().createServerSocket(port,32,bind);
        listener.setNeedClientAuth(true);listener.setEnabledProtocols(new String[]{"TLSv1.3"});
        Thread.ofVirtual().name("coordinator-accept").start(()->{
            while(running)try {
                SSLSocket socket=(SSLSocket)listener.accept();
                if(!slots.tryAcquire()){socket.close();continue;}
                open.add(socket);workers.submit(()->serve(socket));
            }catch(IOException e){if(running)running=false;}
        });
    }
    public int port(){return listener.getLocalPort();}
    private void serve(SSLSocket socket) {
        try(socket) {
            socket.setSoTimeout(15000);socket.startHandshake();
            String peer=TlsPeerIdentity.from((X509Certificate)socket.getSession().getPeerCertificates()[0]).certificateFingerprint();
            Map<String,String> request=MetadataWire.receive(socket.getInputStream());
            if (!List.of("INFO","JOIN").contains(request.getOrDefault("action","")) && !store.matchesSession(request.get("session"))) {
                MetadataWire.send(socket.getOutputStream(),Map.of("status","SESSION_MISMATCH"));
                return;
            }
            Map<String,String> response=extension==null?null:extension.handle(peer,socket.getInetAddress().getHostAddress(),request);
            if(response==null)response=store.handle(peer,socket.getInetAddress().getHostAddress(),request);
            MetadataWire.send(socket.getOutputStream(),response);
        }catch(IOException|RuntimeException ignored){}finally{open.remove(socket);slots.release();}
    }
    @Override public void close()throws IOException {
        running=false;listener.close();for(SSLSocket socket:open)try{socket.close();}catch(IOException ignored){}
        workers.close();
    }
}
