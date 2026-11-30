package vn.peercode.demo;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import vn.peercode.transfer.*;
import vn.peercode.storage.*;
import vn.peercode.sync.WorkspaceEngine;

/** Real loopback TLS + verified storage benchmark; excludes discovery, coordinator and human review. */
public final class TransferBenchmark {
 public static void main(String[] args)throws Exception{
  if(args.length<1)throw new IllegalArgumentException("New result directory [iterations=30]");
  Path root=Path.of(args[0]);Files.createDirectory(root);
  int iterations=args.length>1?Integer.parseInt(args[1]):30;
  if(iterations<2||iterations>1000)throw new IllegalArgumentException("Iterations must be 2..1000");
  var sender=PeerIdentity.loadOrCreate(root.resolve("sender"));
  var receiver=PeerIdentity.loadOrCreate(root.resolve("receiver"));
  var source=new LocalBlobStore(root.resolve("sender"));var target=new LocalBlobStore(root.resolve("receiver"));
  List<StoredBlob> samples=new ArrayList<>();
  for(int size:new int[]{1024,100*1024,1024*1024,10*1024*1024}){
   byte[] bytes=new byte[size];new Random(size).nextBytes(bytes);
   samples.add(source.store(new ByteArrayInputStream(bytes),size,WorkspaceEngine.hash(bytes)));
  }
  StringBuilder csv=new StringBuilder("bytes,iterations,median_ms,p95_ms,verified_received_bytes\n");
  Set<String> hashes=new HashSet<>();for(var sample:samples)hashes.add(sample.hash().value());
  try(var server=new BlobTransferServer(TlsContexts.mutualServer(sender,id->id.equals(receiver.pin().certificateFingerprint())),
       InetAddress.getLoopbackAddress(),0,source,(id,hash)->hashes.contains(hash.value()))){
   var client=new BlobTransferClient(TlsContexts.mutualClient(receiver,sender.pin()),target,1);
   var endpoint=new InetSocketAddress(InetAddress.getLoopbackAddress(),server.port());
   for(var sample:samples){
    double[] times=new double[iterations];
    for(int i=0;i<iterations;i++)times[i]=client.fetch(endpoint,new TransferRequest(sample.hash(),sample.size())).elapsed().toNanos()/1_000_000.0;
    Arrays.sort(times);double median=times[iterations/2],p95=times[(int)Math.ceil(iterations*.95)-1];
    csv.append(String.format(Locale.ROOT,"%d,%d,%.3f,%.3f,%d%n",sample.size(),iterations,median,p95,sample.size()*iterations));
   }
   Files.writeString(root.resolve("results.csv"),csv);
   Files.writeString(root.resolve("environment.txt"),"network=loopback, one Windows host\njava="+System.getProperty("java.runtime.version")+"\nos="+System.getProperty("os.name")+" "+System.getProperty("os.arch")+
       "\nprocessors="+Runtime.getRuntime().availableProcessors()+"\nreceivedBytes="+client.metricsFor(endpoint).receivedBytes()+"\n");
  }
  System.out.print(csv);
 }
}
