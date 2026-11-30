package vn.peercode.bootstrap;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import vn.peercode.session.*;
import vn.peercode.transfer.*;
import vn.peercode.sync.WorkspaceEngine;
import vn.peercode.domain.model.ContentHash;
public final class BootstrapService implements AutoCloseable,CoordinatorServer.Extension{
 private final CoordinatorStore authority;private final WorkspaceEngine workspace;private final String hostId;
 private final Path state,bundle;
 private final Map<String,Map<String,String>> grants=new LinkedHashMap<>();
 private final Set<String> baselineHashes=new HashSet<>();
 private final Map<String,String> descriptor;
 private final ArtifactTransferService transfer;
 public BootstrapService(PeerIdentity identity,CoordinatorStore authority,WorkspaceEngine workspace)throws IOException{
  this.authority=authority;this.workspace=workspace;hostId=identity.pin().certificateFingerprint();state=workspace.root().resolve(".peercode/bootstrap");Files.createDirectories(state);
  descriptor=new LinkedHashMap<>(authority.handle(hostId,"127.0.0.1",Map.of("action","INFO")));
  Path ignore=workspace.root().resolve(".peercodeignore");
  if(Files.exists(ignore)&&Files.size(ignore)>64*1024)throw new IOException("Ignore config vượt 64 KiB");
  descriptor.put("ignore",Files.exists(ignore)?Files.readString(ignore):"");
  bundle=state.resolve("base.bundle");Path index=state.resolve("bundle.bin");
  if(!Files.exists(bundle)||!Files.exists(index))GitBundleService.exportBundle(workspace.root(),descriptor.get("base"),bundle);
  String hash=GitBundleService.hash(bundle);
  if(Files.exists(index)){
   var old=MetadataWire.decode(Files.readAllBytes(index));
   if(!hash.equals(old.get("hash"))||!descriptor.get("base").equals(old.get("base")))throw new IOException("Cached Git bundle corrupted/base changed");
  }
  descriptor.put("hash",hash);descriptor.put("size",Long.toString(Files.size(bundle)));
  Files.write(index,MetadataWire.encode(Map.of("hash",hash,"base",descriptor.get("base"))));
  for(int offset=0;;offset+=128){
   var page=authority.baselinePage(offset);int count=Integer.parseInt(page.get("count"));for(int i=0;i<count;i++)baselineHashes.add(page.get("b"+i+".hash"));
   if(count<128)break;
  }
  Path saved=state.resolve("grants.bin");
  if(Files.exists(saved)){
   var fields=MetadataWire.decode(Files.readAllBytes(saved));int count=Integer.parseInt(fields.getOrDefault("count","0"));
   if(count>32)throw new IOException("Invalid grants");
   for(int i=0;i<count;i++){String p="g"+i+".";Map<String,String> g=new LinkedHashMap<>();for(String k:List.of("peer","token","attempt","expires"))g.put(k,fields.get(p+k));grants.put(g.get("peer"),g);}
  }
  transfer=new ArtifactTransferService(identity,this::allowed,this::artifact);descriptor.put("artifactPort",Integer.toString(transfer.port()));
 }
 public int port(){return transfer.port();}
 public String repositoryUrl(){return descriptor.get("repositoryUrl");}
 public synchronized boolean allowed(String peer){var g=grants.get(peer);return g!=null&&Long.parseLong(g.get("expires"))>System.currentTimeMillis()&&authority.mayEnroll(peer);}
 private synchronized void saveGrants()throws IOException{
  Map<String,String> fields=new LinkedHashMap<>();int i=0;for(var g:grants.values()){String p="g"+i+++".";g.forEach((k,v)->fields.put(p+k,v));}
  fields.put("count",Integer.toString(i));Path file=state.resolve("grants.bin"),temp=file.resolveSibling("grants.tmp");
  Files.write(temp,MetadataWire.encode(fields));Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);
 }
 private synchronized boolean valid(String id,Map<String,String> r){return allowed(id)&&Objects.equals(grants.get(id).get("token"),r.get("grant"));}
 @Override public synchronized Map<String,String> handle(String id,String host,Map<String,String> r)throws IOException{
  String action=r.get("action");
  if("SESSION_DESCRIPTION".equals(action))return new LinkedHashMap<>(descriptor);
  if("BEGIN_JOIN".equals(action)){
   if(!"OPEN".equals(descriptor.get("joinMode"))||!authority.mayEnroll(id))return Map.of("status","DENIED");
   String attempt=MetadataWire.required(r,"attempt");UUID.fromString(attempt);
   grants.entrySet().removeIf(e->Long.parseLong(e.getValue().get("expires"))<System.currentTimeMillis());
   if(grants.size()>=32&&!grants.containsKey(id))return Map.of("status","SESSION_FULL");
   var g=grants.get(id);
   if(g==null||!attempt.equals(g.get("attempt")))g=new LinkedHashMap<>(Map.of("peer",id,"attempt",attempt,"token",UUID.randomUUID().toString(),"expires","0"));
   g.put("expires",Long.toString(System.currentTimeMillis()+600000));grants.put(id,g);saveGrants();
   var out=new LinkedHashMap<>(descriptor);out.put("grant",g.get("token"));out.put("status","OK");return out;
  }
  if("BASE_MANIFEST".equals(action))return valid(id,r)?authority.baselinePage(Integer.parseInt(r.getOrDefault("offset","0"))):Map.of("status","DENIED");
  if("COMPLETE_JOIN".equals(action)){
   if(!valid(id,r))return Map.of("status","GRANT_EXPIRED");
   var join=new LinkedHashMap<>(r);join.put("action","JOIN");return authority.handle(id,host,join);
  }
  return null;
 }
 private synchronized ArtifactTransferService.Artifact artifact(String id,Map<String,String> r)throws IOException{
  if(!valid(id,r)||!authority.matchesSession(r.get("session")))return null;
  if("BUNDLE".equals(r.get("type")))return new ArtifactTransferService.Artifact(descriptor.get("hash"),Long.parseLong(descriptor.get("size")),()->Files.newInputStream(bundle));
  String hash=r.get("hash");if(!"BASE".equals(r.get("type"))||!baselineHashes.contains(hash))return null;
  var blob=workspace.blobs().find(new ContentHash(hash)).orElseThrow();
  return new ArtifactTransferService.Artifact(hash,blob.size(),()->workspace.blobs().open(blob.hash()));
 }
 @Override public void close()throws IOException{transfer.close();}
}

