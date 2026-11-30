package vn.peercode.bootstrap;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import vn.peercode.session.*;
import vn.peercode.transfer.*;
import vn.peercode.storage.LocalBlobStore;
import vn.peercode.workspace.*;
import vn.peercode.domain.model.*;
public final class BootstrapClient{
 private BootstrapClient(){}
 public static Path prepare(Path target,SessionAdvertisement offer,String name,Consumer<String> progress)throws IOException{
  GitBundleService.checkCancelled();
  var journal=BootstrapJournal.open(target,offer.session(),offer.pin());
  try(var channel=java.nio.channels.FileChannel.open(journal.container.resolve("attempt.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE)){
   java.nio.channels.FileLock lock;
   try{lock=channel.tryLock();}catch(java.nio.channels.OverlappingFileLockException e){throw new IOException("Thư mục đang được chuẩn bị",e);}
   if(lock==null)throw new IOException("Thư mục đang được chuẩn bị");
   try(lock){
    Files.createDirectories(journal.worktree);var identity=PeerIdentity.loadOrCreate(journal.worktree.resolve(".peercode"));
    IOException failure=null;
    for(String host:offer.hosts())try{
     return receive(journal,offer,identity,host,name,progress);
    }catch(IOException e){failure=e;GitBundleService.checkCancelled();}
    throw failure==null?new IOException("Head không có endpoint"):failure;
   }
  }
 }
 private static Path receive(BootstrapJournal journal,SessionAdvertisement offer,PeerIdentity identity,String host,String name,Consumer<String> progress)throws IOException{
  var client=new CoordinatorClient(identity,new InetSocketAddress(host,offer.controlPort()),new TlsPeerIdentity(offer.pin()));
  var info=client.call("INFO",Map.of());if(!offer.session().equals(info.get("session")))throw new IOException("Session changed");
  progress.accept("Đang xin tham gia "+offer.name());var grant=client.call("BEGIN_JOIN",Map.of("attempt",journal.state.get("attempt"),"name",name));
  requireOk(grant);journal.state.put("grant",grant.get("grant"));journal.state.put("host",host);journal.save("GRANTED");
  long size=Long.parseLong(grant.get("size"));if(size>GitBundleService.MAX_BUNDLE)throw new IOException("Bundle vượt giới hạn");
  if(Files.getFileStore(journal.container).getUsableSpace()<Math.max(size*3,64*1024*1024))throw new IOException("Không đủ dung lượng bootstrap");
  var endpoint=new InetSocketAddress(host,Integer.parseInt(grant.get("artifactPort")));
  var request=new LinkedHashMap<>(Map.of("session",offer.session(),"grant",grant.get("grant"),"type","BUNDLE"));
  Path bundle=journal.container.resolve("base.bundle");progress.accept("Đang nhận Git từ head");
  ArtifactTransferService.fetch(identity,offer.pin(),endpoint,request,bundle,grant.get("hash"),size,GitBundleService.MAX_BUNDLE,progress);journal.save("BUNDLE_VERIFIED");
  GitBundleService.importBundle(bundle,journal.worktree,grant.get("base"),grant.get("repositoryUrl"),progress);
  Path ignore=journal.worktree.resolve(".peercodeignore");String ignoreText=grant.getOrDefault("ignore","");
  if(ignoreText.isEmpty())Files.deleteIfExists(ignore);else Files.writeString(ignore,ignoreText);
  var policy=ProjectFilePolicy.load(journal.worktree);if(!policy.fingerprint().equals(grant.get("scope")))throw new IOException("Scope mismatch");
  var blobs=new LocalBlobStore(journal.worktree.resolve(".peercode"));List<ManifestEntry> entries=new ArrayList<>();int offset=0,total;
  Set<String> casePaths=new HashSet<>();
  do{
   var page=client.call("BASE_MANIFEST",Map.of("grant",grant.get("grant"),"offset",Integer.toString(offset)));requireOk(page);
   int count=Integer.parseInt(page.get("count"));total=Integer.parseInt(page.get("total"));
   if(total>10000||count<0||count>128||(count==0&&offset<total))throw new IOException("Invalid baseline page");
   for(int i=0;i<count;i++){
    GitBundleService.checkCancelled();String p="b"+i+".";var path=new RelativeProjectPath(page.get(p+"path"));var hash=new ContentHash(page.get(p+"hash"));long length=Long.parseLong(page.get(p+"size"));
    if(!policy.includes(path)||!casePaths.add(path.value().toLowerCase(Locale.ROOT)))throw new IOException("Invalid baseline path");
    var blobRequest=Map.of("session",offer.session(),"grant",grant.get("grant"),"type","BASE","hash",hash.value());
    Path artifact=journal.container.resolve("snapshot");
    ArtifactTransferService.fetch(identity,offer.pin(),endpoint,blobRequest,artifact,hash.value(),length,LocalBlobStore.MAX_BLOB_SIZE,progress);
    blobs.store(artifact);Path file=journal.worktree.resolve(path.value()).normalize();
    if(!file.startsWith(journal.worktree)||Files.isSymbolicLink(file))throw new IOException("Unsafe baseline path");
    Files.createDirectories(file.getParent());Files.copy(artifact,file,StandardCopyOption.REPLACE_EXISTING);
    entries.add(new ManifestEntry(path,length,hash));
   }offset+=count;
  }while(offset<total);
  var expected=BaselineManifest.fromUnsorted(entries);
  if(!expected.digest().value().equals(grant.get("baseline")))throw new IOException("Baseline descriptor mismatch");
  var actual=new BaselineManifestBuilder(blobs).build(journal.worktree,policy);
  if(!actual.digest().equals(expected.digest()))throw new IOException("Checkout/raw baseline mismatch");
  GitBundleService.checkBudget(journal.worktree);journal.save("BASE_VERIFIED");
  Files.write(journal.worktree.resolve(".peercode/bootstrap-ready.bin"),MetadataWire.encode(Map.of("grant",grant.get("grant"),"session",offer.session(),"host",host)));
  progress.accept("Baseline đã xác minh; đang mở workspace");return journal.promote();
 }
 private static void requireOk(Map<String,String> map)throws IOException{if(!"OK".equals(map.get("status")))throw new IOException(map.get("status"));}
}
