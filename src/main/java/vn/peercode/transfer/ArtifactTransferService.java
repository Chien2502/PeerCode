package vn.peercode.transfer;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import vn.peercode.session.MetadataWire;
import vn.peercode.bootstrap.GitBundleService;
/** Separate bounded streaming transport for onboarding. Code snapshot limits are unchanged. */
public final class ArtifactTransferService implements AutoCloseable{
 @FunctionalInterface public interface Source{InputStream open()throws IOException;}
 public record Artifact(String hash,long size,Source source){}
 @FunctionalInterface public interface Resolver{Artifact resolve(String peer,Map<String,String> request)throws IOException;}
 private final SSLServerSocket server;private final Resolver resolver;
 private final ExecutorService workers=Executors.newVirtualThreadPerTaskExecutor();
 private final Semaphore slots=new Semaphore(2);
 private final Set<SSLSocket> sockets=ConcurrentHashMap.newKeySet();private volatile boolean closed;
 public ArtifactTransferService(PeerIdentity identity,java.util.function.Predicate<String> allowed,Resolver resolver)throws IOException{
  this.resolver=resolver;server=(SSLServerSocket)TlsContexts.mutualServer(identity,allowed).getServerSocketFactory().createServerSocket(0,16,InetAddress.getByName("0.0.0.0"));
  server.setNeedClientAuth(true);server.setEnabledProtocols(new String[]{"TLSv1.3"});
  Thread.ofVirtual().name("bootstrap-artifacts").start(()->{while(!closed)try{
   var socket=(SSLSocket)server.accept();
   if(!slots.tryAcquire()){socket.close();continue;}sockets.add(socket);workers.submit(()->serve(socket));
  }catch(IOException e){if(!closed)closed=true;}});
 }
 public int port(){return server.getLocalPort();}
 private void serve(SSLSocket socket){
  try(socket){
   socket.setSoTimeout(30000);socket.startHandshake();
   String peer=TlsPeerIdentity.from((java.security.cert.X509Certificate)socket.getSession().getPeerCertificates()[0]).certificateFingerprint();
   var request=MetadataWire.receive(socket.getInputStream());var artifact=resolver.resolve(peer,request);
   if(artifact==null){MetadataWire.send(socket.getOutputStream(),Map.of("status","DENIED"));return;}
   MetadataWire.send(socket.getOutputStream(),Map.of("status","OK","hash",artifact.hash(),"size",Long.toString(artifact.size())));
   try(var input=artifact.source().open()){
    byte[] b=new byte[65536];long sent=0;
    for(int n;(n=input.read(b))!=-1;){if(closed)throw new IOException("Server closing");sent+=n;if(sent>artifact.size())throw new IOException("Artifact size changed");socket.getOutputStream().write(b,0,n);}
    if(sent!=artifact.size())throw new IOException("Artifact truncated");socket.getOutputStream().flush();
   }
   if(!"OK".equals(MetadataWire.receive(socket.getInputStream()).get("status")))throw new IOException("No verified ACK");
  }catch(IOException|RuntimeException ignored){}finally{sockets.remove(socket);slots.release();}
 }
 public static void fetch(PeerIdentity identity,String pin,InetSocketAddress endpoint,Map<String,String> request,
        Path destination,String expectedHash,long expectedSize,long limit,java.util.function.Consumer<String> progress)throws IOException{
  new vn.peercode.domain.model.ContentHash(expectedHash);
  GitBundleService.checkCancelled();
  if(expectedSize<0||expectedSize>limit)throw new IOException("Artifact exceeds limit");
  if(Files.isRegularFile(destination)&&Files.size(destination)==expectedSize&&GitBundleService.hash(destination).equals(expectedHash))return;
  Files.createDirectories(destination.getParent());Path temp=destination.resolveSibling(destination.getFileName()+".part");
  try(var socket=(SSLSocket)TlsContexts.mutualClient(identity,new TlsPeerIdentity(pin)).getSocketFactory().createSocket()){
   socket.connect(endpoint,5000);socket.setSoTimeout(30000);socket.setEnabledProtocols(new String[]{"TLSv1.3"});socket.startHandshake();
   MetadataWire.send(socket.getOutputStream(),request);var response=MetadataWire.receive(socket.getInputStream());
   if(!"OK".equals(response.get("status"))||!expectedHash.equals(response.get("hash"))||expectedSize!=Long.parseLong(response.getOrDefault("size","-1")))
    throw new IOException("Artifact descriptor mismatch/denied");
   var digest=MessageDigest.getInstance("SHA-256");
   try(var file=Files.newOutputStream(temp)){
    byte[] b=new byte[65536];long remaining=expectedSize,last=0;
    while(remaining>0){GitBundleService.checkCancelled();int n=socket.getInputStream().read(b,0,(int)Math.min(remaining,b.length));if(n<0)throw new EOFException("Truncated artifact");
     remaining-=n;file.write(b,0,n);digest.update(b,0,n);
     long done=expectedSize-remaining;if(done-last>=1024*1024){progress.accept("Đã nhận "+done/1024+" KiB / "+expectedSize/1024+" KiB");last=done;}
    }
   }
   if(!HexFormat.of().formatHex(digest.digest()).equals(expectedHash))throw new IOException("Artifact hash mismatch");
   try(var channel=java.nio.channels.FileChannel.open(temp,StandardOpenOption.WRITE)){channel.force(true);}
   Files.move(temp,destination,StandardCopyOption.REPLACE_EXISTING);MetadataWire.send(socket.getOutputStream(),Map.of("status","OK"));
  }catch(NoSuchAlgorithmException e){throw new AssertionError(e);}finally{Files.deleteIfExists(temp);}
 }
 @Override public void close()throws IOException{closed=true;server.close();for(var socket:sockets)try{socket.close();}catch(IOException ignored){}workers.close();}
}
