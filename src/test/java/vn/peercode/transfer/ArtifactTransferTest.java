package vn.peercode.transfer;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.bootstrap.GitBundleService;
class ArtifactTransferTest{
 @TempDir Path temp;
 @Test void largeArtifactStreamsWithoutChangingSnapshotCap()throws Exception{
  var a=PeerIdentity.loadOrCreate(temp.resolve("A"));var b=PeerIdentity.loadOrCreate(temp.resolve("B"));
  Path file=temp.resolve("large");byte[] chunk=new byte[1024*1024];new Random(3).nextBytes(chunk);
  try(var out=Files.newOutputStream(file)){for(int i=0;i<11;i++)out.write(chunk);}String hash=GitBundleService.hash(file);
  try(var server=new ArtifactTransferService(a,id->id.equals(b.pin().certificateFingerprint()),
   (id,r)->new ArtifactTransferService.Artifact(hash,Files.size(file),()->Files.newInputStream(file)))){
   Path target=temp.resolve("received");
   ArtifactTransferService.fetch(b,a.pin().certificateFingerprint(),new InetSocketAddress("127.0.0.1",server.port()),Map.of(),target,hash,Files.size(file),GitBundleService.MAX_BUNDLE,s->{});
   assertEquals(hash,GitBundleService.hash(target));assertEquals(10L*1024*1024,vn.peercode.storage.LocalBlobStore.MAX_BLOB_SIZE);
  }
 }
 @Test void corruptStreamDoesNotReplaceExistingDestination()throws Exception{
  var a=PeerIdentity.loadOrCreate(temp.resolve("A"));var b=PeerIdentity.loadOrCreate(temp.resolve("B"));
  String hash=vn.peercode.sync.WorkspaceEngine.hash("right".getBytes()).value();Path file=temp.resolve("target");Files.writeString(file,"protected");
  try(var server=new ArtifactTransferService(a,id->true,(id,r)->new ArtifactTransferService.Artifact(hash,5,()->new ByteArrayInputStream("wrong".getBytes())))){
   assertThrows(IOException.class,()->ArtifactTransferService.fetch(b,a.pin().certificateFingerprint(),new InetSocketAddress("127.0.0.1",server.port()),Map.of(),file,hash,5,100,s->{}));
   assertEquals("protected",Files.readString(file));assertFalse(Files.exists(temp.resolve("target.part")));
  }
 }
}

