package vn.peercode.runtime;
import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import vn.peercode.branch.*;
import vn.peercode.bootstrap.*;
import vn.peercode.session.*;
import vn.peercode.transfer.*;
import vn.peercode.network.*;
import vn.peercode.integration.*;
import vn.peercode.storage.SessionEventLog;

/** Multi-branch session. Never applies incoming files to the developer checkout. */
public final class BranchIntegrationRuntime implements AutoCloseable {
 public static final String MODE="BRANCH_INTEGRATION";
 private final Path root,cache;
 private final vn.peercode.ui.ConflictDraftStore conflictDrafts;
 private final PeerIdentity identity;
 private final CheckpointCaptureService capture;
 private final FileChannel lockChannel;
 private final FileLock lock;
 private final Map<String,String> binding=new ConcurrentHashMap<>();
 private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
 private final Map<String,BranchCheckpoint> published=new ConcurrentHashMap<>();
 private final Deque<String> log=new ConcurrentLinkedDeque<>();
 private ArtifactTransferService artifacts;
 private BranchControlServer control;
 private volatile BranchIntegrationStore store;
 private SessionEventLog eventLog;
 private AppDiscoveryService discovery;
 private volatile CoordinatorClient client;
 private volatile List<BranchIntegrationStore.Source> remoteSources=List.of();
 private volatile String network="CONNECTING";
 private volatile boolean closed;
 private final java.util.concurrent.atomic.AtomicBoolean closeStarted=new java.util.concurrent.atomic.AtomicBoolean();
 private volatile BranchCheckpoint local;
 private final ExecutorService integrationWorker=Executors.newSingleThreadExecutor();
 private final java.util.concurrent.atomic.AtomicBoolean busy=new java.util.concurrent.atomic.AtomicBoolean();
 private final java.util.concurrent.locks.ReentrantLock userOperation=new java.util.concurrent.locks.ReentrantLock();
 private final RepositoryIntegrationEngine engine=new RepositoryIntegrationEngine();
 private volatile IntegrationRun latest;
 private volatile String desired="",lastAttempt="";
 private volatile String integrationIssue="";
 private volatile Map<String,String> preview=Map.of();
 private volatile long retryAfter;
 private volatile ConflictReview activeConflictReview;
 private HeadElectionCoordinator election;
 private volatile long minRunGeneration=0;
 private volatile long lastKnownRunGen=0;
 private record PendingLeader(long term,String pin,String host,int controlPort,boolean steppedDown){}
 private volatile PendingLeader pendingLeader;
 private final Object electionFileLock=new Object();

 public static final class ConflictReview implements AutoCloseable {
  private final BranchIntegrationRuntime owner;
  private final String id,runId,path;
  private final java.util.concurrent.atomic.AtomicBoolean released=new java.util.concurrent.atomic.AtomicBoolean();
  private ConflictReview(BranchIntegrationRuntime owner,String runId,String path){this.owner=owner;this.runId=runId;this.path=path;id=UUID.randomUUID().toString();}
  public String runId(){return runId;}
  public String path(){return path;}
  @Override public void close(){if(released.compareAndSet(false,true))owner.releaseConflictReview(this);}
 }

 private BranchIntegrationRuntime(Path selected,String url,String name)throws IOException {
  var state=new BranchWorkspaceInspector().validate(selected,url);root=state.root();
  Path metadata=root.resolve(".peercode");Files.createDirectories(metadata);
  if(Files.isSymbolicLink(metadata)||!metadata.toRealPath().equals(metadata.toAbsolutePath().normalize()))throw new IOException("Workspace metadata link blocked");
  lockChannel=FileChannel.open(metadata.resolve("profile.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
  try{lock=lockChannel.tryLock();}catch(OverlappingFileLockException e){lockChannel.close();throw new IOException("Workspace đang mở ở phiên khác",e);}
  if(lock==null){lockChannel.close();throw new IOException("Workspace đang mở ở process khác");}
  try{
   identity=PeerIdentity.loadOrCreate(metadata);
   Path app=Path.of(System.getenv().getOrDefault("LOCALAPPDATA",System.getProperty("user.home")),"PeerCode","branches");
   cache=app.resolve(state.workspaceId());Files.createDirectories(cache);
   conflictDrafts=new vn.peercode.ui.ConflictDraftStore(cache.resolve("conflict-drafts"));
   Path file=cache.resolve("binding.bin");if(Files.isRegularFile(file))binding.putAll(MetadataWire.decode(Files.readAllBytes(file)));
   capture=new CheckpointCaptureService(root,cache,id(),name);
  }catch(IOException|RuntimeException e){lock.release();lockChannel.close();throw e;}
 }
 public static BranchIntegrationRuntime create(Path folder,String url,String name)throws IOException {
  url=RepositorySetupService.canonicalUrl(url);var p=new BranchIntegrationRuntime(folder,url,name);
  try{
   boolean resume="HOST".equals(p.binding.get("role"))&&RepositorySetupService.repositoryKey(url).equals(p.binding.get("repo"));
   String session=resume?p.binding.get("session"):UUID.randomUUID().toString();
   String title=url.substring(url.lastIndexOf('/')+1).replaceFirst("\\.git$","");
   title=title.substring(0,Math.min(80,title.length()));
   p.binding.clear();p.binding.putAll(Map.of("role","HOST","session",session,"url",url,"repo",RepositorySetupService.repositoryKey(url),"name",title,"peerName",name,"pin",p.id()));
   Path sessionDir=p.cache.resolve("sessions").resolve(session);
   p.election=new HeadElectionCoordinator(p.id(),HeadElectionCoordinator.Role.LEADER,1L,p.id(),System.nanoTime());
   p.loadElection(sessionDir);
   p.eventLog=new SessionEventLog(sessionDir.resolve("events.db"));
   p.artifacts=p.startArtifacts();
   p.control=new BranchControlServer(p.identity,p::handle);
   p.discovery=new AppDiscoveryService();
   boolean steppedDown=false;
   if(resume&&p.election.term()>=1L){
    for(int attempt=0;attempt<10&&!steppedDown;attempt++){
     if(attempt==0||attempt==5)p.discovery.query();
     for(var offer:p.discovery.sessions()){
      if(!MODE.equals(offer.joinMode())||!session.equals(offer.session()))continue;
      if(!offer.pin().equals(p.id())&&offer.term()>p.election.term()&&p.election.isKnownMember(offer.pin())){
       for(String host:offer.hosts()){
        try{
         var candidate=new CoordinatorClient(p.identity,new InetSocketAddress(host,offer.controlPort()),new TlsPeerIdentity(offer.pin()),1000,2000);
         var info=candidate.call("INFO",Map.of());
         if("OK".equals(info.get("status"))&&session.equals(info.get("session"))&&MODE.equals(info.get("mode"))){
          long activeTerm=Math.max(offer.term(),Long.parseLong(info.getOrDefault("term",Long.toString(offer.term()))));
          p.binding.put("role","GUEST");p.binding.put("pin",offer.pin());p.binding.put("host",host);p.binding.put("control",Integer.toString(offer.controlPort()));
          p.client=candidate;p.election.onLeaderElected(offer.pin(),activeTerm,System.nanoTime());
          p.saveElection();p.saveBinding();
          p.log("Phát hiện máy điều phối mới (kỳ #"+activeTerm+"); chuyển sang vai trò thành viên");
          steppedDown=true;break;
         }
        }catch(IOException ignored){}
       }
       if(steppedDown)break;
      }
     }
     if(!steppedDown)try{Thread.sleep(100);}catch(InterruptedException e){Thread.currentThread().interrupt();break;}
    }
   }
   if(!steppedDown){
    p.store=new BranchIntegrationStore(sessionDir.resolve("registry.db"));
    long storedTerm=Long.parseLong(p.store.meta("term","1"));
    long activeTerm=Math.max(storedTerm,p.election.term());
    p.store.putMeta("term",Long.toString(activeTerm));
    p.election.onLeaderElected(p.id(),activeTerm,System.nanoTime());
    p.election.updateRoster(p.store.sources(),p.id());
    p.minRunGeneration=Math.max(p.minRunGeneration,Long.parseLong(p.store.meta("last_run_gen","0")));
    BranchCacheMaintenance.recoverInterrupted(sessionDir.resolve("runs"));
    p.binding.put("host",new NetworkEnvironmentService().preferredAddress());p.binding.put("control",Integer.toString(p.control.port()));
    p.binding.put("generation",Long.toString(System.currentTimeMillis()));
    p.saveElection();p.saveBinding();
    p.discovery.publish(p.advertisement());
    p.log("Đã mở phiên tích hợp nhánh "+title+(activeTerm>1?" (kỳ #"+activeTerm+")":""));
   }
   p.tick();p.start();return p;
  }catch(IOException|RuntimeException e){p.close();throw e;}
 }
 public static BranchIntegrationRuntime join(Path folder,SessionAdvertisement offer,String name)throws IOException {
  if(!MODE.equals(offer.joinMode()))throw new IOException("Phiên không dùng tích hợp nhánh");
  IOException error=null;
  for(String host:offer.hosts()){
   BranchIntegrationRuntime p=null;
   try{
    var probe=new BranchWorkspaceInspector().inspect(folder);
    // URL comes from pinned head INFO; inspecting the folder does not alter its repository.
    p=new BranchIntegrationRuntime(folder,probe.origin().isEmpty()?"https://github.com/peercode/unspecified.git":probe.origin(),name);
    p.client=new CoordinatorClient(p.identity,new InetSocketAddress(host,offer.controlPort()),new TlsPeerIdentity(offer.pin()));
    var info=p.client.call("INFO",Map.of());
    if(!"OK".equals(info.get("status"))||!MODE.equals(info.get("mode"))||!offer.session().equals(info.get("session"))||
       !offer.repositoryKey().equals(info.get("repo")))throw new IOException("Phiên/identity không khớp");
    new BranchWorkspaceInspector().validate(folder,info.get("url"));
    long initialTerm=Math.max(offer.term(),Long.parseLong(info.getOrDefault("term","1")));
    p.binding.clear();p.binding.putAll(Map.of("role","GUEST","session",offer.session(),"url",info.get("url"),"repo",offer.repositoryKey(),"name",name,"pin",offer.pin(),"host",host,"control",Integer.toString(offer.controlPort())));
    Path sessionDir=p.cache.resolve("sessions").resolve(offer.session());
    p.election=new HeadElectionCoordinator(p.id(),HeadElectionCoordinator.Role.FOLLOWER,initialTerm,offer.pin(),System.nanoTime());
    p.loadElection(sessionDir);
    p.election.onLeaderElected(offer.pin(),Math.max(initialTerm,p.election.term()),System.nanoTime());
    p.eventLog=new SessionEventLog(sessionDir.resolve("events.db"));
    p.artifacts=p.startArtifacts();
    p.control=new BranchControlServer(p.identity,p::handle);
    p.saveElection();p.saveBinding();p.discovery=new AppDiscoveryService();
    p.log("Đã tham gia phiên qua LAN "+offer.name());p.tick();p.start();return p;
   }catch(IOException e){error=e;if(p!=null)p.close();}
  }
  throw error==null?new IOException("Không kết nối được head"):error;
 }
 private ArtifactTransferService startArtifacts()throws IOException {
  return new ArtifactTransferService(identity,peer->{
   if(peer.equals(binding.get("pin")))return true;
   if(election!=null&&election.isKnownMember(peer))return true;
   try{return isHead()&&store!=null&&store.sources().stream().anyMatch(s->s.checkpoint().owner().equals(peer));}
   catch(IOException e){return false;}
  },(peer,req)->{
   if(!binding.get("session").equals(req.get("session")))return null;
   if(isHead()&&req.containsKey("preview")&&req.get("preview").equals(preview.get("run"))){
    Path file=cache.resolve("previews").resolve(preview.get("run")+".bundle");
    return new ArtifactTransferService.Artifact(preview.get("hash"),Long.parseLong(preview.get("size")),()->Files.newInputStream(file));
   }
   boolean allowedLeader=peer.equals(binding.get("pin"))||(election!=null&&peer.equals(election.leaderPin()));
   if(!allowedLeader)return null;
   var c=published.get(req.get("checkpoint"));if(c==null)return null;
   Path file=capture.artifact(c);
   return new ArtifactTransferService.Artifact(c.hash(),c.size(),()->Files.newInputStream(file));
  });
 }
 private Map<String,String> handle(String peer,String host,Map<String,String> req)throws IOException {
  if("INFO".equals(req.get("action"))){
   if(!isHead()){
    return Map.of("status","NOT_HEAD","mode",MODE,"session",binding.get("session"),"term",Long.toString(election.term()),
     "headPin",Objects.toString(binding.get("pin"),""),"headHost",Objects.toString(binding.get("host"),""),"headControl",Objects.toString(binding.get("control"),"0"));
   }
   return Map.of("status","OK","mode",MODE,"session",binding.get("session"),"url",binding.get("url"),"repo",binding.get("repo"),
    "term",Long.toString(election.term()),"headPin",id(),"lastRunGen",Long.toString(currentRunGeneration()),"capabilities","branch-checkpoint-v1,integration-report-v1,head-election-v1,prevote-v1");
  }
  if(!binding.get("session").equals(req.get("session")))return Map.of("status","SESSION_MISMATCH");
  if("PRE_VOTE_REQUEST".equals(req.get("action")))return handlePreVoteRequest(peer,req);
  if("VOTE_REQUEST".equals(req.get("action")))return handleVoteRequest(peer,req);
  if("LEADER_ELECTED".equals(req.get("action")))return handleLeaderElected(peer,host,req);
  if("HANDOFF".equals(req.get("action")))return handleHandoff(peer,host,req);
  if(!isHead()||store==null)return notHeadReply();
  String reqTerm=req.get("leaderTerm");
  if(reqTerm==null||reqTerm.isBlank())reqTerm=req.get("term");
  if(reqTerm!=null&&!reqTerm.isBlank()){
   long peerTerm=Long.parseLong(reqTerm);
   if(peerTerm>election.term()){
    log("Nhận thông điệp có nhiệm kỳ cao hơn (#"+peerTerm+")");
    return Map.of("status","STALE_TERM","term",Long.toString(election.term()),
     "headPin",Objects.toString(binding.get("pin"),id()),
     "headHost",Objects.toString(binding.get("host"),""),
     "headControl",Objects.toString(binding.get("control"),"0"));
   }
  }
  if("REGISTER".equals(req.get("action"))){
   if(!binding.get("repo").equals(req.get("repo")))throw new IOException("Repository mismatch");
   var c=BranchCheckpoint.from(req);
   int ctrlPort=Integer.parseInt(req.getOrDefault("controlPort","0"));
   store.register(peer,c,host,Integer.parseInt(req.get("port")),ctrlPort);
   election.updateRoster(store.sources(),id());saveElection();
   return Map.of("status","OK","term",Long.toString(election.term()));
  }
  var member=store.sources().stream().filter(s->s.checkpoint().owner().equals(peer)).findFirst();
  if(member.isEmpty())return Map.of("status","DENIED");
  if("LIST".equals(req.get("action"))){
   var out=new LinkedHashMap<>(sourceFields(store.sources()));
   out.put("term",Long.toString(election.term()));out.put("headPin",id());out.put("lastRunGen",Long.toString(currentRunGeneration()));
   return out;
  }
  if("SUSPEND".equals(req.get("action"))){store.suspend(BranchWorkspaceInspector.hash(peer+req.get("workspace")));return Map.of("status","OK");}
  return extension(peer,req);
 }
 private Map<String,String> notHeadReply(){
  return Map.of("status","NOT_HEAD","term",Long.toString(election.term()),"headPin",Objects.toString(binding.get("pin"),""),
   "headHost",Objects.toString(binding.get("host"),""),"headControl",Objects.toString(binding.get("control"),"0"));
 }
 private Map<String,String> handlePreVoteRequest(String peer,Map<String,String> req)throws IOException{
  if(!election.isKnownMember(peer))return Map.of("status","DENIED");
  long proposedTerm=Long.parseLong(MetadataWire.required(req,"term"));
  var decision=election.onPreVoteRequest(peer,proposedTerm,System.nanoTime());
  if(!decision.granted()){
   var out=new LinkedHashMap<String,String>();
   out.put("status","PRE_VOTE_REJECTED");out.put("reason",decision.reason());out.put("term",Long.toString(decision.term()));
   out.put("headPin",Objects.toString(binding.get("pin"),decision.leaderPin()));
   out.put("headHost",Objects.toString(binding.get("host"),""));
   out.put("headControl",Objects.toString(binding.get("control"),"0"));
   return out;
  }
  return Map.of("status","PRE_VOTE_GRANTED","term",Long.toString(decision.term()));
 }
 private Map<String,String> handleVoteRequest(String peer,Map<String,String> req)throws IOException{
  if(!election.isKnownMember(peer))return Map.of("status","DENIED");
  long proposedTerm=Long.parseLong(MetadataWire.required(req,"term"));
  var decision=election.onVoteRequest(peer,proposedTerm,System.nanoTime());
  try{saveElection();}catch(IOException ignored){}
  if(!decision.granted()){
   var out=new LinkedHashMap<String,String>();
   out.put("status","VOTE_REJECTED");out.put("reason",decision.reason());out.put("term",Long.toString(decision.term()));
   out.put("headPin",Objects.toString(binding.get("pin"),decision.leaderPin()));
   out.put("headHost",Objects.toString(binding.get("host"),""));
   out.put("headControl",Objects.toString(binding.get("control"),"0"));
   return out;
  }
  List<BranchIntegrationStore.Source> snapshot=remoteSources;
  var st=store;
  if(snapshot.isEmpty()&&st!=null)try{snapshot=st.sources();}catch(IOException ignored){}
  var out=new LinkedHashMap<>(sourceFields(snapshot));
  out.put("status","VOTE_GRANTED");out.put("term",Long.toString(decision.term()));
  out.put("lastRunGen",Long.toString(Math.max(lastKnownRunGen,currentRunGeneration())));
  return out;
 }
 private Map<String,String> handleLeaderElected(String peer,String host,Map<String,String> req)throws IOException{
  if(!election.isKnownMember(peer)||!peer.equals(req.get("headPin")))return Map.of("status","DENIED");
  long newTerm=Long.parseLong(MetadataWire.required(req,"term"));
  int newControl=Integer.parseInt(MetadataWire.required(req,"controlPort"));
  if(newControl<1||newControl>65535)return Map.of("status","INVALID_PORT");
  String resolvedHost=usableHost(host,req.get("host"));
  var update=election.onLeaderElected(peer,newTerm,System.nanoTime());
  if(!update.accepted())return Map.of("status","REJECTED","reason",update.reason(),"term",Long.toString(update.term()));
  try{saveElection();}catch(IOException ignored){}
  pendingLeader=new PendingLeader(newTerm,peer,resolvedHost,newControl,update.steppedDown());
  if(!closed)try{timer.execute(()->{try{applyPendingLeader();}catch(Exception ignored){}});}catch(RejectedExecutionException ignored){}
  return Map.of("status","OK","term",Long.toString(newTerm));
 }
 private synchronized Map<String,String> handleHandoff(String peer,String host,Map<String,String> req)throws IOException{
  if(!peer.equals(binding.get("pin")))return Map.of("status","DENIED");
  long newTerm=Long.parseLong(MetadataWire.required(req,"term"));
  String targetPin=MetadataWire.required(req,"targetPin");
  var update=election.onHandoff(peer,targetPin,newTerm,System.nanoTime());
  if(!update.accepted())return Map.of("status","REJECTED","reason",update.reason(),"term",Long.toString(update.term()));
  List<BranchIntegrationStore.Source> seeded=req.containsKey("count")?decodeSources(req):remoteSources;
  long prevRun=Long.parseLong(req.getOrDefault("lastRunGen",Long.toString(lastKnownRunGen)));
  promoteToHead(newTerm,seeded,prevRun);
  log("Đã tiếp nhận quyền điều phối được bàn giao (kỳ #"+newTerm+")");
  return Map.of("status","OK","term",Long.toString(newTerm),"controlPort",Integer.toString(control.port()));
 }
 private Map<String,String> extension(String peer,Map<String,String> req)throws IOException {
  if("REPORT".equals(req.get("action"))){
   var out=new LinkedHashMap<String,String>();out.put("status","OK");
   if(latest==null)out.put("state","PENDING");
   else{out.putAll(latest.fields());out.put("repository","");out.put("stale",Boolean.toString(stale()));}
   out.put("issue",integrationIssue);
   return out;
  }
  if("ANALYZE".equals(req.get("action"))){requestIntegration();return Map.of("status","OK");}
  if("PREVIEW".equals(req.get("action")))return preview.isEmpty()?Map.of("status","WAITING"):preview;
  if("RUN".equals(req.get("action"))){
   var run=readRun(req.get("run"));var out=new LinkedHashMap<>(run.fields());out.put("repository","");out.put("status","OK");return out;
  }
  if("HISTORY".equals(req.get("action"))){
   var runs=history().stream().limit(25).toList();var out=new LinkedHashMap<String,String>();out.put("status","OK");out.put("count",Integer.toString(runs.size()));
   for(int i=0;i<runs.size();i++){var r=runs.get(i);String p="r"+i+".";out.put(p+"id",r.id());out.put(p+"state",r.status());out.put(p+"created",Long.toString(r.created()));out.put(p+"generation",Long.toString(r.generation()));out.put(p+"sources",r.sources());out.put(p+"completed",Integer.toString(r.completed()));out.put(p+"conflicts",Integer.toString(r.conflicts()));out.put(p+"paths",r.paths().substring(0,Math.min(2048,r.paths().length())));out.put(p+"message",r.message());out.put(p+"snapshot",Boolean.toString(r.snapshotAvailable()));}
   return out;
  }
  return Map.of("status","UNSUPPORTED");
 }
 private static Map<String,String> sourceFields(List<BranchIntegrationStore.Source> sources){
  var out=new LinkedHashMap<String,String>();out.put("status","OK");out.put("count",Integer.toString(sources.size()));out.put("now",Long.toString(System.currentTimeMillis()));
  for(int i=0;i<sources.size();i++){var s=sources.get(i);String prefix="s"+i+".";
   s.checkpoint().fields().forEach((k,v)->out.put(prefix+k,v));
   out.put(prefix+"host",s.host());out.put(prefix+"port",Integer.toString(s.port()));out.put(prefix+"controlPort",Integer.toString(s.controlPort()));
   out.put(prefix+"seen",Long.toString(s.seen()));out.put(prefix+"selected",Boolean.toString(s.selected()));
  }return out;
 }
 private static List<BranchIntegrationStore.Source> decodeSources(Map<String,String> m)throws IOException{
  if(!"OK".equals(m.get("status"))&&!"VOTE_GRANTED".equals(m.get("status"))&&!"HANDOFF".equals(m.get("action")))throw new IOException(m.getOrDefault("message","Registry unavailable"));
  int count=Integer.parseInt(m.get("count"));if(count<0||count>8)throw new IOException("Source limit");
  var out=new ArrayList<BranchIntegrationStore.Source>();
  for(int i=0;i<count;i++){String prefix="s"+i+".";var fields=new LinkedHashMap<String,String>();
   for(var e:m.entrySet())if(e.getKey().startsWith(prefix))fields.put(e.getKey().substring(prefix.length()),e.getValue());
   long seen=Long.parseLong(fields.get("seen")),remoteNow=Long.parseLong(m.getOrDefault("now",Long.toString(System.currentTimeMillis())));
   long observed=seen==0?0:System.currentTimeMillis()-Math.max(0,remoteNow-seen);
   out.add(new BranchIntegrationStore.Source(BranchCheckpoint.from(fields),fields.get("host"),Integer.parseInt(fields.get("port")),
    Integer.parseInt(fields.getOrDefault("controlPort","0")),observed,Boolean.parseBoolean(fields.get("selected"))));
  }return List.copyOf(out);
 }
 public synchronized void tick()throws IOException {
  if(closed)return;
  applyPendingLeader();
  try{
   local=capture.capture();published.put(local.id(),local);
   if(isHead()&&checkHigherTermOnLan()){
    return;
   }
   if(isHead()){
    String hostAddr=binding.getOrDefault("host","127.0.0.1");
    store.register(id(),local,hostAddr,artifacts.port(),control.port());
    election.updateRoster(store.sources(),id());saveElection();
    if(discovery!=null)discovery.publish(advertisement());
   }
   else{
    var fields=new LinkedHashMap<>(local.fields());fields.put("repo",binding.get("repo"));fields.put("port",Integer.toString(artifacts.port()));
    fields.put("controlPort",Integer.toString(control.port()));fields.put("term",Long.toString(election.term()));fields.put("leaderTerm",Long.toString(election.leaderTerm()));
    var response=client.call("REGISTER",fields);
    if("NOT_HEAD".equals(response.get("status"))||"STALE_TERM".equals(response.get("status"))){
     if(followHintedLeader(response))response=client.call("REGISTER",fields);
    }
    if(!"OK".equals(response.get("status")))throw new IOException(response.getOrDefault("message","Register rejected"));
    var listReply=client.call("LIST",Map.of("term",Long.toString(election.term()),"leaderTerm",Long.toString(election.leaderTerm())));
    if("NOT_HEAD".equals(listReply.get("status"))||"STALE_TERM".equals(listReply.get("status"))){
     if(followHintedLeader(listReply))listReply=client.call("LIST",Map.of("term",Long.toString(election.term())));
    }
    remoteSources=decodeSources(listReply);
    if(listReply.containsKey("lastRunGen"))lastKnownRunGen=Math.max(lastKnownRunGen,Long.parseLong(listReply.get("lastRunGen")));
    long headTerm=Long.parseLong(listReply.getOrDefault("term",Long.toString(election.term())));
    if(headTerm>election.term())election.onLeaderElected(binding.get("pin"),headTerm,System.nanoTime());
    election.recordLeaderContact(System.nanoTime());
    election.updateRoster(remoteSources,binding.get("pin"));saveElection();
    var report=client.call("REPORT",Map.of());
    integrationIssue=report.getOrDefault("issue","");
    if("OK".equals(report.get("status"))&&report.containsKey("id")){
     latest=IntegrationRun.from(report);desired=Boolean.parseBoolean(report.get("stale"))?"changed":latest.inputKey();
     lastKnownRunGen=Math.max(lastKnownRunGen,latest.generation());
    }
   }
   network="ACTIVE";afterTick();
  }catch(IOException e){
   network="WAITING: "+e.getMessage();
   if(applyPendingLeader()){return;}
   if(!isHead()){
    boolean recovered=rediscover();
    if(applyPendingLeader()){return;}
    if(!recovered&&election.shouldStartElection(System.nanoTime())){
     network="ELECTING_HEAD";
     if(attemptElection()){
      network="ACTIVE";afterTick();return;
     }
    }
   }
   if(local!=null)try{if(isHead()&&store!=null)store.suspend(local.sourceKey());else if(!isHead()&&client!=null)client.call("SUSPEND",Map.of("workspace",local.workspace()));}catch(IOException ignored){}
   throw e;
  }
 }
 private synchronized void afterTick()throws IOException {
  if(closed)return;
  if(!isHead())return;
  Path current=cache.resolve("sessions").resolve(binding.get("session")).resolve("current.bin");
  if(latest==null&&Files.isRegularFile(current)){
   var restored=IntegrationRun.from(MetadataWire.decode(Files.readAllBytes(current)));
   Path expected=cache.resolve("sessions").resolve(binding.get("session")).resolve("runs").resolve(restored.id()).resolve("repository");
   if(!expected.equals(restored.repository()))throw new IOException("Invalid persisted run path");
   latest=restored;
   if(java.util.Set.of("CLEAN","CONFLICT","BLOCKED").contains(restored.status()))lastAttempt=restored.inputKey();
   if(restored.status().equals("CLEAN"))preparePreview(restored);
  }
  // A selected peer stays part of the frozen inputs while offline. Missing bytes
  // must produce WAITING_ARTIFACT, never a misleading CLEAN run with fewer peers.
  var selected=store.sources().stream().filter(BranchIntegrationStore.Source::selected).toList();
  desired=RepositoryIntegrationEngine.inputKey(selected.stream().map(BranchIntegrationStore.Source::checkpoint).toList());
  ConflictReview review=activeConflictReview;
  if(review!=null&&latest!=null&&latest.id().equals(review.runId()))return;
  boolean retry=retryAfter>0&&System.currentTimeMillis()>=retryAfter;
  if(selected.isEmpty()||(desired.equals(lastAttempt)&&!retry)||!busy.compareAndSet(false,true))return;
  String attempt=desired;lastAttempt=attempt;
  final long runTerm=election.term();
  final long baseGen=Math.max(latest==null?0:latest.generation(),minRunGeneration);
  integrationWorker.submit(()->{
   try{
    if(!isHead()||election.term()!=runTerm)return;
    long generation=baseGen+1;
    Path runs=cache.resolve("sessions").resolve(binding.get("session")).resolve("runs");
    BranchCacheMaintenance.pruneRuns(runs,latest==null?"":latest.id(),9);
    BranchCacheMaintenance.check(cache,BranchCacheMaintenance.DEFAULT_LIMIT);
    var inputs=selected.stream().map(BranchIntegrationStore.Source::checkpoint).toList();
    var completed=engine.integrate(runs,inputs,c->fetchCheckpoint(c,selected),binding.get("url"),generation);
    if(!closed&&isHead()&&election.term()==runTerm){
     latest=completed;minRunGeneration=Math.max(minRunGeneration,completed.generation());
     retryAfter=completed.status().equals("WAITING_ARTIFACT")?System.currentTimeMillis()+15000:0;persistRun(completed);preparePreview(completed);
     BranchCacheMaintenance.check(cache,BranchCacheMaintenance.DEFAULT_LIMIT);
     integrationIssue="";
     log("Run "+completed.id()+": "+completed.status()+" "+completed.completed()+"/"+completed.inputs().size());}
   }catch(Exception e){if(isHead()&&election.term()==runTerm){retryAfter=System.currentTimeMillis()+15000;String message=Objects.toString(e.getMessage(),e.getClass().getSimpleName());integrationIssue=message.substring(0,Math.min(message.length(),1024));log("Tích hợp sẽ thử lại: "+integrationIssue);}}
   finally{busy.set(false);}
  });
 }
 private Path fetchCheckpoint(BranchCheckpoint c,List<BranchIntegrationStore.Source> sources)throws IOException {
  if(c.owner().equals(id()))return capture.artifact(c);
  var source=sources.stream().filter(s->s.checkpoint().id().equals(c.id())).findFirst().orElseThrow(()->new IOException("Source missing"));
  Path file=cache.resolve("downloads").resolve(c.id()+".bundle");
  try{ArtifactTransferService.fetch(identity,c.owner(),new InetSocketAddress(source.host(),source.port()),
   Map.of("session",binding.get("session"),"checkpoint",c.id()),file,c.hash(),c.size(),GitBundleService.MAX_BUNDLE,s->{});}
  catch(IOException e){throw new IOException("WAITING_ARTIFACT: "+e.getMessage(),e);}
  return file;
 }
 private void persistRun(IntegrationRun run)throws IOException {
  run.save();
  if(store!=null){store.saveRun(run);store.putMeta("last_run_gen",Long.toString(Math.max(minRunGeneration,run.generation())));}
  Path file=cache.resolve("sessions").resolve(binding.get("session")).resolve("current.bin");
  Path temp=file.resolveSibling("current.tmp");Files.write(temp,MetadataWire.encode(run.fields()));Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);
 }
 private void preparePreview(IntegrationRun run)throws IOException {
  preview=Map.of();if(!run.status().equals("CLEAN"))return;
  Path file=cache.resolve("previews").resolve(run.id()+".bundle");GitBundleService.exportBundle(run.repository(),run.commit(),file);
  preview=Map.of("status","OK","run",run.id(),"commit",run.commit(),"hash",GitBundleService.hash(file),
   "size",Long.toString(Files.size(file)),"port",Integer.toString(artifacts.port()));
 }
 public void requestIntegration()throws IOException {
  if(closed)throw new IOException("Phiên đã đóng");
  if(isHead()){lastAttempt="";retryAfter=0;afterTick();}
  else{var r=client.call("ANALYZE",Map.of());if(!"OK".equals(r.get("status")))throw new IOException("Không yêu cầu được tích hợp");}
 }
 public void select(String key,boolean value)throws IOException{
  if(!isHead())throw new IOException("Chỉ máy điều phối chọn nguồn");store.select(key,value);afterTick();
 }
 public boolean busy(){return busy.get();}
 public boolean conflictReviewOpen(){return activeConflictReview!=null;}
 public IntegrationRun latest(){return latest;}
 public boolean stale(){return latest!=null&&!latest.inputKey().equals(desired);}
 public String integrationIssue(){return integrationIssue;}
 public String report(){String text=latest==null?"Đang chờ lượt tích hợp đầu tiên":latest.markdown(stale());return integrationIssue.isBlank()?text:text+"\n\nLỗi nền; sẽ thử lại: "+integrationIssue+"\n";}
 public record RunSummary(String id,String status,long created,long generation,String sources,int completed,int conflicts,String paths,String message,boolean snapshotAvailable){
  public RunSummary{sources=Objects.toString(sources,"");paths=Objects.toString(paths,"");message=Objects.toString(message,"");}
  public String toString(){
   String label=switch(status){case "CLEAN"->"Sạch";case "CONFLICT"->"Có xung đột";case "BLOCKED"->"Chưa hoàn tất";case "WAITING_ARTIFACT"->"Đang chờ peer";case "INTERRUPTED"->"Bị gián đoạn";default->"Đang chạy";};
   String time=java.time.Instant.ofEpochMilli(created).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm"));
   return "#"+generation+" · "+status+" ("+label+") · "+sources+" · "+conflicts+" conflict · "+time+" · "+id.substring(0,8)+(snapshotAvailable?"":" · Chỉ còn tóm tắt");
  }
 }
 public List<RunSummary> history()throws IOException{
  if(!isHead()){
   var m=client.call("HISTORY",Map.of());if(!"OK".equals(m.get("status")))throw new IOException("History unavailable");
   int count=Integer.parseInt(m.get("count"));if(count<0||count>25)throw new IOException("History limit");
   var result=new ArrayList<RunSummary>();
   for(int i=0;i<count;i++){String p="r"+i+".";result.add(new RunSummary(m.get(p+"id"),m.get(p+"state"),Long.parseLong(m.get(p+"created")),Long.parseLong(m.get(p+"generation")),m.getOrDefault(p+"sources",""),Integer.parseInt(m.getOrDefault(p+"completed","0")),Integer.parseInt(m.getOrDefault(p+"conflicts","0")),m.getOrDefault(p+"paths",""),m.getOrDefault(p+"message",""),Boolean.parseBoolean(m.getOrDefault(p+"snapshot","false"))));}
   return List.copyOf(result);
  }
  Path runs=cache.resolve("sessions").resolve(binding.get("session")).resolve("runs");
  if(Files.isDirectory(runs))try(var dirs=Files.list(runs)){
   for(Path dir:dirs.toList())if(Files.isRegularFile(dir.resolve("manifest.bin")))try{IntegrationRun r=readManifest(dir.getFileName().toString());store.saveRun(r);}catch(IOException ignored){}
  }
  return store.runs(50).stream().map(BranchIntegrationRuntime::summary).toList();
 }
 private static RunSummary summary(IntegrationRun r){
  String sources=r.inputs().stream().map(c->c.name()+"/"+c.branch()).collect(java.util.stream.Collectors.joining(", "));
  return new RunSummary(r.id(),r.status(),r.created(),r.generation(),sources,r.completed(),r.conflicts().size(),String.join("\n",r.conflicts()),r.message(),Files.isDirectory(r.repository().resolve(".git")));
 }
 private IntegrationRun readManifest(String id)throws IOException {
  try{UUID.fromString(id);}catch(RuntimeException e){throw new IOException("Invalid run ID");}
  Path repo=cache.resolve("sessions").resolve(binding.get("session")).resolve("runs").resolve(id).resolve("repository");
  var run=IntegrationRun.from(MetadataWire.decode(Files.readAllBytes(repo.getParent().resolve("manifest.bin"))));
  if(!repo.equals(run.repository()))throw new IOException("Invalid run path");return run;
 }
 private IntegrationRun readRun(String id)throws IOException{
  try{UUID.fromString(id);}catch(RuntimeException e){throw new IOException("Invalid run ID");}
  if(store!=null){var cached=store.run(id);if(cached.isPresent()){
   IntegrationRun run=cached.get();Path expected=cache.resolve("sessions").resolve(binding.get("session")).resolve("runs").resolve(id).resolve("repository");
   if(!expected.equals(run.repository()))throw new IOException("Invalid archived run path");return run;
  }}
  return readManifest(id);
 }
 public String report(String id)throws IOException{
  if(isHead()){IntegrationRun run=readRun(id);String report=run.markdown(latest==null||!latest.id().equals(id)||stale());return Files.isDirectory(run.repository().resolve(".git"))?report:report+"\n\nSnapshot đã được dọn; metadata lịch sử vẫn còn. Không thể mở diff của lượt này.\n";}
  var m=client.call("RUN",Map.of("run",id));if(!"OK".equals(m.get("status")))throw new IOException(m.getOrDefault("message","Run unavailable"));
  return IntegrationRun.from(m).markdown(latest==null||!latest.id().equals(id)||stale());
 }
 public String htmlReport(String id)throws IOException{
  if(isHead()){IntegrationRun run=readRun(id);return run.html(latest==null||!latest.id().equals(id)||stale(),Files.isDirectory(run.repository().resolve(".git")));}
  var m=client.call("RUN",Map.of("run",id));if(!"OK".equals(m.get("status")))throw new IOException(m.getOrDefault("message","Run unavailable"));
  return IntegrationRun.from(m).html(latest==null||!latest.id().equals(id)||stale(),false);
 }
 public vn.peercode.integration.IntegrationRunComparison.Result compareRuns(String olderId,String newerId)throws IOException{
  if(!isHead())throw new IOException("Chỉ head có thể so sánh snapshot cache");
  if(!userOperation.tryLock())throw new IOException("Đang xử lý một thao tác khác");
  try{
   if(closed||busy())throw new IOException("Đợi lượt tích hợp hiện tại hoàn tất");
   var older=readRun(olderId);var newer=readRun(newerId);
   return vn.peercode.integration.IntegrationRunComparison.compare(older,newer,cache.resolve("comparisons"));
  }finally{userOperation.unlock();}
 }
 public record ConflictPreview(String runId,String path,byte[] base,byte[] ours,byte[] theirs,byte[] working,
                              List<String> alreadyMerged,String incomingSource,String incomingBranch){
  public ConflictPreview{alreadyMerged=List.copyOf(alreadyMerged);}
 }
 public synchronized ConflictReview beginConflictReview(String runId,String path)throws IOException{
  var run=latest;
  if(closed||!isHead()||busy.get()||run==null||!run.id().equals(runId)||!run.conflicts().contains(path))
   throw new IOException("Lượt conflict đã đổi hoặc không còn sẵn sàng; làm mới danh sách");
  if(activeConflictReview!=null)throw new IOException("Đang mở một conflict khác");
  var review=new ConflictReview(this,runId,path);activeConflictReview=review;return review;
 }
 public ConflictPreview conflictPreview(ConflictReview review)throws IOException{
  userOperation.lock();try{
  if(!busy.compareAndSet(false,true))throw new IOException("Đợi lượt tích hợp đang chạy");
  try{
  var run=latest;
  requireReview(review,run);
  try(var git=org.eclipse.jgit.api.Git.open(run.repository().toFile())){
   var index=git.getRepository().readDirCache();byte[][] stages=new byte[4][];
   for(int i=0;i<index.getEntryCount();i++){
    var e=index.getEntry(i);if(e.getPathString().equals(review.path())&&e.getStage()>0)stages[e.getStage()]=git.getRepository().open(e.getObjectId()).getCachedBytes(10*1024*1024);
   }
   Path file=run.repository().resolve(review.path());byte[] working=Files.isRegularFile(file)&&Files.size(file)<=10L*1024*1024?GitBundleService.readBounded(file,10*1024*1024):null;
   var prior=run.inputs().subList(0,Math.min(run.completed(),run.inputs().size())).stream().map(c->c.name()+"/"+c.branch()).toList();
   var incoming=run.completed()<run.inputs().size()?run.inputs().get(run.completed()):null;
   return new ConflictPreview(review.runId(),review.path(),stages[1],stages[2],stages[3],working,prior,
    incoming==null?"Nguồn chưa xác định":incoming.name(),incoming==null?"":incoming.branch());
  }
  }finally{busy.set(false);}
  }finally{userOperation.unlock();}
 }
 public java.util.Optional<String> conflictDraft(ConflictReview review,ConflictPreview preview)throws IOException{
  var run=latest;requireReview(review,run);requirePreview(review,preview);
  return conflictDrafts.load(review.runId(),review.path(),preview.base(),preview.ours(),preview.theirs());
 }
 public void saveConflictDraft(ConflictReview review,ConflictPreview preview,String text)throws IOException{
  var run=latest;requireReview(review,run);requirePreview(review,preview);
  conflictDrafts.save(review.runId(),review.path(),preview.base(),preview.ours(),preview.theirs(),text);
 }
 public void resolve(ConflictReview review,byte[] bytes)throws IOException {
  userOperation.lock();try{
  if(!busy.compareAndSet(false,true))throw new IOException("Đợi lượt tích hợp đang chạy");
  try{
   var run=latest;
   requireReview(review,run);
   latest=engine.resolve(run,review.path(),bytes);persistRun(latest);preparePreview(latest);
   conflictDrafts.delete(review.runId(),review.path());
  }
  finally{busy.set(false);}
  }finally{userOperation.unlock();}
 }
 /** CLI compatibility path. Interactive callers should hold a review ticket across the dialog. */
 public void resolve(String runId,String path,byte[] bytes)throws IOException{
  ConflictReview review=beginConflictReview(runId,path);
  try{resolve(review,bytes);}finally{review.close();}
 }
 private void requireReview(ConflictReview review,IntegrationRun run)throws IOException{
  if(closed||review==null||review.owner!=this||review.released.get()||activeConflictReview!=review||!isHead()||
      run==null||!run.id().equals(review.runId())||!run.conflicts().contains(review.path()))
   throw new IOException("Lượt conflict đã đổi; giữ bản nháp và mở conflict hiện tại");
 }
 private static void requirePreview(ConflictReview review,ConflictPreview preview)throws IOException{
  if(preview==null||!review.runId().equals(preview.runId())||!review.path().equals(preview.path()))throw new IOException("Conflict preview không khớp lượt đang mở");
 }
 private synchronized void releaseConflictReview(ConflictReview review){
  if(activeConflictReview!=review)return;activeConflictReview=null;
  if(!closed)try{afterTick();}catch(IOException e){log("Chưa bắt đầu lượt đang chờ: "+e.getMessage());}
 }
 public Path previewFolder()throws IOException {
  userOperation.lock();try{
  if(closed)throw new IOException("Phiên đã đóng");
  if(isHead()){var run=latest;if(run==null||!run.status().equals("CLEAN")||busy())throw new IOException("Đợi bản tích hợp sạch hoàn tất");return run.repository();}
  var p=client.call("PREVIEW",Map.of());if(!"OK".equals(p.get("status")))throw new IOException("Bản tích hợp sạch chưa sẵn sàng");
  UUID.fromString(p.get("run"));Path bundle=cache.resolve("previews").resolve(p.get("run")+".bundle");
  ArtifactTransferService.fetch(identity,pin(),new InetSocketAddress(binding.get("host"),Integer.parseInt(p.get("port"))),
   Map.of("session",binding.get("session"),"preview",p.get("run")),bundle,p.get("hash"),Long.parseLong(p.get("size")),GitBundleService.MAX_BUNDLE,s->{});
  Path folder=cache.resolve("previews").resolve(p.get("run")).resolve("checkout");
  if(!Files.isRegularFile(folder.resolve(".peercode-preview-ready"))){
   if(Files.exists(folder))throw new IOException("Preview cache chưa hoàn tất; đợi lượt tích hợp mới");
   BranchCacheMaintenance.check(cache,BranchCacheMaintenance.DEFAULT_LIMIT);
   Path stage=cache.resolve("previews").resolve("stage-"+UUID.randomUUID());
   try{
    Path checkout=stage.resolve("repository");
    GitBundleService.importBundle(bundle,checkout,p.get("commit"),binding.get("url"),s->{});
    Files.writeString(checkout.resolve(".peercode-preview-ready"),p.get("commit"));Files.createDirectories(folder.getParent());
    try{Files.move(checkout,folder,StandardCopyOption.ATOMIC_MOVE);}catch(AtomicMoveNotSupportedException e){Files.move(checkout,folder);}
   }finally{BranchCacheMaintenance.discardPreviewStage(stage,cache.resolve("previews"));}
  }return folder;
  }finally{userOperation.unlock();}
 }
 /** Imports a clean integration commit into a new local branch without checking it out. */
 public String exportCleanRun(String runId,String branchName)throws IOException {
  userOperation.lock();Path bundle=null;String importedRef=null;String destinationRef="";
  try{
   if(closed)throw new IOException("Phiên đã đóng");
   if(!isHead())throw new IOException("Chỉ head có thể xuất nhánh tích hợp");
   if(branchName==null||branchName.length()>200||!org.eclipse.jgit.lib.Repository.isValidRefName("refs/heads/"+branchName))throw new IOException("Tên nhánh Git không hợp lệ");
   IntegrationRun run=readRun(runId);
   if(!"CLEAN".equals(run.status()))throw new IOException("Chỉ có thể xuất lượt CLEAN");
   if(!Files.isDirectory(run.repository().resolve(".git")))throw new IOException("Snapshot của lượt đã được dọn");
   new BranchWorkspaceInspector().validate(root,binding.get("url"));
   destinationRef="refs/heads/"+branchName;
   try(var git=org.eclipse.jgit.api.Git.open(root.toFile())){
    if(git.getRepository().exactRef(destinationRef)!=null)throw new IOException("Nhánh đã tồn tại; chọn tên khác để tránh ghi đè");
    bundle=cache.resolve("exports").resolve(run.id()+"-"+UUID.randomUUID()+".bundle");
    GitBundleService.exportBundle(run.repository(),run.commit(),bundle);
    importedRef="refs/peercode/import/"+UUID.randomUUID();
    git.fetch().setRemote(bundle.toAbsolutePath().toString()).setRefSpecs(new org.eclipse.jgit.transport.RefSpec("+"+GitBundleService.REF+":"+importedRef)).call();
    var imported=git.getRepository().resolve(importedRef);
    if(imported==null||!run.commit().equals(imported.name()))throw new IOException("Commit trong bundle không trùng lượt tích hợp");
    var update=git.getRepository().updateRef(destinationRef);update.setNewObjectId(imported);update.setExpectedOldObjectId(org.eclipse.jgit.lib.ObjectId.zeroId());
    var result=update.update();if(result!=org.eclipse.jgit.lib.RefUpdate.Result.NEW)throw new IOException("Không tạo được nhánh an toàn: "+result);
   }
   log("Đã xuất lượt #"+run.generation()+" thành nhánh "+branchName+" (chưa checkout/push)");
   return run.commit();
  }catch(org.eclipse.jgit.api.errors.GitAPIException e){throw new IOException("Không xuất được nhánh tích hợp",e);}
  finally{
   if(importedRef!=null)try(var git=org.eclipse.jgit.api.Git.open(root.toFile())){var update=git.getRepository().updateRef(importedRef);update.setForceUpdate(true);update.delete();}catch(Exception ignored){}
   if(bundle!=null)try{Files.deleteIfExists(bundle);}catch(IOException ignored){}
   userOperation.unlock();
  }
 }
 private boolean rediscover(){
  if(discovery==null)return false;discovery.query();
  for(var s:discovery.sessions()){
   if(!MODE.equals(s.joinMode())||!s.session().equals(binding.get("session")))continue;
   boolean sameHead=s.pin().equals(binding.get("pin"))&&s.term()>=election.term();
   boolean electedHead=!s.pin().equals(id())&&s.term()>election.term()&&election.isKnownMember(s.pin());
   if(!sameHead&&!electedHead)continue;
   for(String host:s.hosts())try{
    if(sameHead&&host.equals(binding.get("host"))&&s.controlPort()==Integer.parseInt(binding.getOrDefault("control","0")))continue;
    var candidate=new CoordinatorClient(identity,new InetSocketAddress(host,s.controlPort()),new TlsPeerIdentity(s.pin()),1000,2000);
    var info=candidate.call("INFO",Map.of());
    if("OK".equals(info.get("status"))&&binding.get("session").equals(info.get("session"))&&MODE.equals(info.get("mode"))){
     long activeTerm=Math.max(s.term(),Long.parseLong(info.getOrDefault("term",Long.toString(s.term()))));
     if(electedHead){
      var update=election.onLeaderElected(s.pin(),activeTerm,System.nanoTime());
      if(!update.accepted())continue;
      applyGuestLeader(activeTerm,s.pin(),host,s.controlPort(),update.steppedDown());
     }else{
      client=candidate;binding.put("host",host);binding.put("control",Integer.toString(s.controlPort()));
      election.recordLeaderContact(System.nanoTime());saveElection();saveBinding();
     }
     log("Đã kết nối máy điều phối "+host+":"+s.controlPort()+(activeTerm>1?" (kỳ #"+activeTerm+")":""));
     return true;
    }
   }catch(IOException ignored){}
  }
  return false;
 }
 private boolean checkHigherTermOnLan(){
  if(discovery==null)return false;
  for(var s:discovery.sessions()){
   if(!MODE.equals(s.joinMode())||!s.session().equals(binding.get("session")))continue;
   if(s.pin().equals(id())||s.term()<=election.term()||!election.isKnownMember(s.pin()))continue;
   for(String host:s.hosts())try{
    var candidate=new CoordinatorClient(identity,new InetSocketAddress(host,s.controlPort()),new TlsPeerIdentity(s.pin()),1000,2000);
    var info=candidate.call("INFO",Map.of());
    if("OK".equals(info.get("status"))&&binding.get("session").equals(info.get("session"))&&MODE.equals(info.get("mode"))){
     long activeTerm=Math.max(s.term(),Long.parseLong(info.getOrDefault("term",Long.toString(s.term()))));
     var update=election.onLeaderElected(s.pin(),activeTerm,System.nanoTime());
     if(update.accepted()){
      applyGuestLeader(activeTerm,s.pin(),host,s.controlPort(),update.steppedDown());
      return true;
     }
    }
   }catch(IOException ignored){}
  }
  return false;
 }
 private boolean followHintedLeader(Map<String,String> reply)throws IOException{
  String headPin=reply.getOrDefault("headPin","");
  String headHost=reply.getOrDefault("headHost","");
  int headCtrl=Integer.parseInt(reply.getOrDefault("headControl","0"));
  long remoteTerm=Long.parseLong(reply.getOrDefault("term","0"));
  if(headPin.isBlank()||headPin.equals(id())||headHost.isBlank()||headCtrl<1||!election.isKnownMember(headPin))return false;
  var candidate=new CoordinatorClient(identity,new InetSocketAddress(headHost,headCtrl),new TlsPeerIdentity(headPin),1000,2000);
  var info=candidate.call("INFO",Map.of());
  if(!"OK".equals(info.get("status"))||!binding.get("session").equals(info.get("session")))return false;
  long activeTerm=Math.max(remoteTerm,Long.parseLong(info.getOrDefault("term",Long.toString(remoteTerm))));
  var update=election.onLeaderElected(headPin,activeTerm,System.nanoTime());
  if(!update.accepted())return false;
  applyGuestLeader(activeTerm,headPin,headHost,headCtrl,update.steppedDown());
  return true;
 }
 private boolean attemptElection(){
  if(closed||election.role()!=HeadElectionCoordinator.Role.FOLLOWER)return false;
  long proposedTerm=election.term()+1L;
  int quorum=election.quorumSize();
  record VoteOutcome(String name,Map<String,String> reply,String err){}
  var preReq=Map.of("session",binding.get("session"),"term",Long.toString(proposedTerm),"candidatePin",id());
  var preOutcomes=new ArrayList<VoteOutcome>();
  try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
   var futures=new ArrayList<Future<VoteOutcome>>();
   for(var peer:election.roster()){
    if(peer.pin().equals(id())||peer.controlPort()<=0||peer.host()==null||peer.host().isBlank())continue;
    final var target=peer;
    futures.add(pool.submit(()->{
     try{return new VoteOutcome(target.name(),peerRpc(target.pin(),new InetSocketAddress(target.host(),target.controlPort()),"PRE_VOTE_REQUEST",preReq),"");}
     catch(IOException err){return new VoteOutcome(target.name(),Map.of(),err.getMessage());}
    }));
   }
   long deadline=System.nanoTime()+2_000_000_000L;
   for(var f:futures){
    long rem=Math.max(50L,(deadline-System.nanoTime())/1_000_000L);
    try{
     var r=f.get(rem,TimeUnit.MILLISECONDS);
     if(r!=null)preOutcomes.add(r);
    }catch(Exception ignored){f.cancel(true);}
   }
  }
  int preVotes=1;
  for(var vo:preOutcomes){
   var reply=vo.reply();
   if(reply.isEmpty())continue;
   String st=reply.getOrDefault("status","");
   if("PRE_VOTE_GRANTED".equals(st)){
    preVotes++;
   }else if("PRE_VOTE_REJECTED".equals(st)){
    String reason=reply.getOrDefault("reason","");
    if("STALE_TERM".equals(reason)||"LEADER_ACTIVE".equals(reason)){
     try{if(followHintedLeader(reply)){election.recordPreVoteFailure(System.nanoTime());return false;}}catch(IOException ignored){}
    }
   }
  }
  if(preVotes<quorum||election.role()!=HeadElectionCoordinator.Role.FOLLOWER||election.term()!=proposedTerm-1L){
   election.recordPreVoteFailure(System.nanoTime());
   log("Thăm dò bầu cử kỳ #"+proposedTerm+" chưa đủ đa số ("+preVotes+"/"+quorum+")");
   return false;
  }
  long nextTerm=election.beginCandidacy(System.nanoTime());
  try{saveElection();}catch(IOException ignored){}
  log("Mất kết nối máy điều phối; bắt đầu bầu cử kỳ #"+nextTerm);
  var merged=new LinkedHashMap<String,BranchIntegrationStore.Source>();
  for(var s:remoteSources)merged.put(s.key(),s);
  long maxRunGen=Math.max(lastKnownRunGen,currentRunGeneration());
  int votes=1;
  var req=Map.of("session",binding.get("session"),"term",Long.toString(nextTerm),"candidatePin",id(),
   "controlPort",Integer.toString(control.port()),"lastRunGen",Long.toString(maxRunGen));
  var voteOutcomes=new ArrayList<VoteOutcome>();
  try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
   var futures=new ArrayList<Future<VoteOutcome>>();
   for(var peer:election.roster()){
    if(peer.pin().equals(id())||peer.controlPort()<=0||peer.host()==null||peer.host().isBlank())continue;
    final var target=peer;
    futures.add(pool.submit(()->{
     try{return new VoteOutcome(target.name(),peerRpc(target.pin(),new InetSocketAddress(target.host(),target.controlPort()),"VOTE_REQUEST",req),"");}
     catch(IOException err){return new VoteOutcome(target.name(),Map.of(),err.getMessage());}
    }));
   }
   long deadline=System.nanoTime()+2_500_000_000L;
   for(var f:futures){
    long rem=Math.max(50L,(deadline-System.nanoTime())/1_000_000L);
    try{
     var r=f.get(rem,TimeUnit.MILLISECONDS);
     if(r!=null)voteOutcomes.add(r);
    }catch(Exception ignored){f.cancel(true);}
   }
  }
  var detail=new ArrayList<String>();
  for(var vo:voteOutcomes){
   var reply=vo.reply();
   if(reply.isEmpty()){detail.add(vo.name()+":ERR("+vo.err()+")");continue;}
   String st=reply.getOrDefault("status","");
   if("VOTE_GRANTED".equals(st)){
    votes++;
    detail.add(vo.name()+":YES");
    maxRunGen=Math.max(maxRunGen,Long.parseLong(reply.getOrDefault("lastRunGen","0")));
    if(reply.containsKey("count")){
     try{
      for(var src:decodeSources(reply)){
       var existing=merged.get(src.key());
       if(existing==null||src.checkpoint().generation()>existing.checkpoint().generation())merged.put(src.key(),src);
      }
     }catch(IOException ignored){}
    }
   }else if("VOTE_REJECTED".equals(st)){
    String reason=reply.getOrDefault("reason","");
    detail.add(vo.name()+":NO("+reason+"#"+reply.getOrDefault("term","?")+")");
    if("STALE_TERM".equals(reason)||"LEADER_ACTIVE".equals(reason)){
     try{if(followHintedLeader(reply)){election.abortCandidacyToFollower(System.nanoTime());saveElection();return false;}}catch(IOException ignored){}
    }
   }else{
    detail.add(vo.name()+":"+st);
   }
  }
  if(votes>=quorum&&election.role()==HeadElectionCoordinator.Role.CANDIDATE&&election.term()==nextTerm){
   try{
    log("Đạt "+votes+"/"+quorum+" phiếu kỳ #"+nextTerm+" "+detail);
    promoteToHead(nextTerm,List.copyOf(merged.values()),maxRunGen);
    var notify=Map.of("session",binding.get("session"),"term",Long.toString(nextTerm),"headPin",id(),
     "controlPort",Integer.toString(control.port()),"host",binding.getOrDefault("host","127.0.0.1"));
    try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
     var futures=new ArrayList<Future<?>>();
     for(var peer:election.roster()){
      if(peer.pin().equals(id())||peer.controlPort()<=0||peer.host()==null||peer.host().isBlank())continue;
      final var target=peer;
      futures.add(pool.submit(()->{
       try{peerRpc(target.pin(),new InetSocketAddress(target.host(),target.controlPort()),"LEADER_ELECTED",notify);}catch(IOException ignored){}
      }));
     }
     for(var f:futures)try{f.get(2,TimeUnit.SECONDS);}catch(Exception ignored){f.cancel(true);}
    }
    return true;
   }catch(IOException e){
    log("Không hoàn tất chuyển thành máy điều phối: "+e.getMessage());
   }
  }else{
   log("Bầu cử kỳ #"+nextTerm+" chưa đủ đa số ("+votes+"/"+quorum+") "+detail);
  }
  election.abortCandidacyToFollower(System.nanoTime());
  try{saveElection();}catch(IOException ignored){}
  return false;
 }
 private synchronized void promoteToHead(long newTerm,List<BranchIntegrationStore.Source> seededSources,long prevRunGen)throws IOException{
  Path sessionDir=cache.resolve("sessions").resolve(binding.get("session"));
  String hostAddr=new NetworkEnvironmentService().preferredAddress();
  if(hostAddr==null||hostAddr.isBlank())hostAddr="127.0.0.1";
  if(store!=null){store.close();store=null;}
  store=new BranchIntegrationStore(sessionDir.resolve("registry.db"));
  minRunGeneration=Math.max(minRunGeneration,Math.max(prevRunGen,Long.parseLong(store.meta("last_run_gen","0"))));
  store.putMeta("term",Long.toString(newTerm));
  store.putMeta("last_run_gen",Long.toString(minRunGeneration));
  store.seedSources(seededSources);
  if(local!=null)store.register(id(),local,hostAddr,artifacts.port(),control.port());
  binding.put("role","HOST");binding.put("pin",id());binding.put("host",hostAddr);
  binding.put("control",Integer.toString(control.port()));
  binding.put("generation",Long.toString(Math.max(System.currentTimeMillis(),Long.parseLong(binding.getOrDefault("generation","0"))+1)));
  client=null;latest=null;lastAttempt="";retryAfter=0;integrationIssue="";preview=Map.of();activeConflictReview=null;pendingLeader=null;
  var update=election.onLeaderElected(id(),newTerm,System.nanoTime());
  if(!update.accepted())throw new IOException("Election transition rejected: "+update.reason());
  election.updateRoster(store.sources(),id());
  saveElection();saveBinding();
  BranchCacheMaintenance.recoverInterrupted(sessionDir.resolve("runs"));
  if(discovery!=null)discovery.publish(advertisement());
  log("Đã trở thành máy điều phối mới (kỳ #"+newTerm+")");
 }
 private synchronized void applyGuestLeader(long newTerm,String newHeadPin,String newHost,int newControlPort,boolean steppedDown)throws IOException{
  if(newHeadPin.equals(id()))return;
  if(steppedDown||isHead()){
   if(discovery!=null)discovery.withdraw();
   activeConflictReview=null;preview=Map.of();lastAttempt="";retryAfter=0;
   if(store!=null){store.close();store=null;}
  }
  binding.put("role","GUEST");binding.put("pin",newHeadPin);binding.put("host",newHost);binding.put("control",Integer.toString(newControlPort));
  client=new CoordinatorClient(identity,new InetSocketAddress(newHost,newControlPort),new TlsPeerIdentity(newHeadPin),1500,3000);
  latest=null;network="CONNECTING";
  saveElection();saveBinding();
  log((steppedDown?"Đã hạ vai trò về thành viên; ":"")+"Kết nối máy điều phối mới "+newHeadPin.substring(0,12)+" (kỳ #"+newTerm+")");
 }
 public synchronized void handoff(String targetPin)throws IOException{
  if(closed)throw new IOException("Phiên đã đóng");
  if(!isHead()||store==null)throw new IOException("Chỉ máy điều phối hiện tại mới có thể chuyển quyền");
  if(targetPin==null||targetPin.equals(id()))throw new IOException("Chọn thành viên khác để chuyển quyền");
  var target=store.sources().stream().filter(s->s.checkpoint().owner().equals(targetPin)&&s.active()&&s.controlPort()>0).findFirst()
   .orElseThrow(()->new IOException("Thành viên được chọn chưa sẵn sàng nhận quyền điều phối"));
  if(discovery!=null)discovery.withdraw();
  long nextTerm=election.term()+1;
  var req=new LinkedHashMap<>(sourceFields(store.sources()));
  req.put("session",binding.get("session"));req.put("term",Long.toString(nextTerm));req.put("targetPin",targetPin);
  req.put("lastRunGen",Long.toString(currentRunGeneration()));
  Map<String,String> reply;
  try{
   reply=peerRpc(targetPin,new InetSocketAddress(target.host(),target.controlPort()),"HANDOFF",req);
  }catch(IOException e){
   if(discovery!=null)discovery.publish(advertisement());
   throw new IOException("Không chuyển quyền được cho "+target.checkpoint().name()+": "+e.getMessage(),e);
  }
  if(!"OK".equals(reply.get("status"))){
   if(discovery!=null)discovery.publish(advertisement());
   throw new IOException("Từ chối chuyển quyền: "+reply.getOrDefault("reason",reply.getOrDefault("status","ERROR")));
  }
  int newCtrl=Integer.parseInt(reply.getOrDefault("controlPort",Integer.toString(target.controlPort())));
  election.onLeaderElected(targetPin,nextTerm,System.nanoTime());
  applyGuestLeader(nextTerm,targetPin,target.host(),newCtrl,true);
  var notify=Map.of("session",binding.get("session"),"term",Long.toString(nextTerm),"headPin",targetPin,
   "controlPort",Integer.toString(newCtrl),"host",target.host());
  for(var peer:election.roster()){
   if(peer.pin().equals(id())||peer.pin().equals(targetPin)||peer.controlPort()<=0||peer.host()==null||peer.host().isBlank())continue;
   try{peerRpc(peer.pin(),new InetSocketAddress(peer.host(),peer.controlPort()),"LEADER_ELECTED",notify);}catch(IOException ignored){}
  }
 }
 public synchronized List<BranchIntegrationStore.Source> handoffCandidates()throws IOException{
  if(!isHead()||store==null)return List.of();
  return store.sources().stream().filter(s->!s.checkpoint().owner().equals(id())&&s.active()&&s.controlPort()>0).toList();
 }
 public long term(){return election==null?1L:election.term();}
 private long currentRunGeneration(){return Math.max(minRunGeneration,latest==null?0L:latest.generation());}
 private Map<String,String> peerRpc(String targetPin,InetSocketAddress endpoint,String action,Map<String,String> fields)throws IOException{
  var tls=TlsContexts.mutualClient(identity,new TlsPeerIdentity(targetPin));
  var req=new LinkedHashMap<>(fields);req.put("action",action);req.putIfAbsent("session",binding.get("session"));
  try(var socket=(javax.net.ssl.SSLSocket)tls.getSocketFactory().createSocket()){
   socket.connect(endpoint,1000);socket.setSoTimeout(2000);socket.setEnabledProtocols(new String[]{"TLSv1.3"});
   socket.startHandshake();MetadataWire.send(socket.getOutputStream(),req);
   return MetadataWire.receive(socket.getInputStream());
  }
 }
 private static String usableHost(String socketHost,String declaredHost){
  if(socketHost!=null&&!socketHost.isBlank()&&!"0.0.0.0".equals(socketHost))return socketHost;
  if(declaredHost!=null&&!declaredHost.isBlank()&&!"0.0.0.0".equals(declaredHost))return declaredHost;
  return "127.0.0.1";
 }
 private void loadElection(Path sessionDir)throws IOException{
  Path file=sessionDir.resolve("election.bin");
  if(Files.isRegularFile(file))election.restore(MetadataWire.decode(Files.readAllBytes(file)));
 }
 private synchronized boolean applyPendingLeader()throws IOException{
  PendingLeader pending=pendingLeader;
  if(pending==null){
   if(isHead()&&election!=null&&election.role()!=HeadElectionCoordinator.Role.LEADER){
    String leader=election.leaderPin();
    if(!leader.isBlank()&&!leader.equals(id())){
     var node=election.roster().stream().filter(p->p.pin().equals(leader)&&p.controlPort()>0&&p.host()!=null&&!p.host().isBlank()).findFirst();
     if(node.isPresent()){
      applyGuestLeader(election.term(),leader,node.get().host(),node.get().controlPort(),true);
      return true;
     }
    }
   }
   return false;
  }
  pendingLeader=null;
  if(pending.pin().equals(id()))return false;
  applyGuestLeader(pending.term(),pending.pin(),pending.host(),pending.controlPort(),pending.steppedDown());
  return true;
 }
 private void saveElection()throws IOException{
  synchronized(electionFileLock){
   if(election==null)return;
   String session=binding.get("session");if(session==null||session.isBlank())return;
   Path dir=cache.resolve("sessions").resolve(session);Files.createDirectories(dir);
   Path file=dir.resolve("election.bin"),temp=dir.resolve("election.tmp");
   Files.write(temp,MetadataWire.encode(election.encode()));Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);
  }
 }
 private void start(){timer.scheduleWithFixedDelay(()->{try{tick();}catch(Exception e){log("Chờ: "+e.getMessage());}},2,2,TimeUnit.SECONDS);}
 public List<BranchIntegrationStore.Source> sources()throws IOException{return isHead()&&store!=null?store.sources():remoteSources;}
 public boolean isHead(){return "HOST".equals(binding.get("role"));}
 public String id(){return identity.pin().certificateFingerprint();}
 public Path root(){return root;}
 public String network(){return network;}
 public String endpoint(){return binding.get("host")+":"+binding.get("control");}
 public String pin(){return binding.get("pin");}
 public List<String> activity(){return activity("");}
 public List<String> activity(String query){
  if(eventLog!=null)try{return eventLog.search(query,500).stream().map(e->e.display(java.time.ZoneId.systemDefault())).toList();}catch(IOException ignored){}
  String needle=Objects.toString(query,"").toLowerCase(Locale.ROOT);
  return log.stream().filter(line->line.toLowerCase(Locale.ROOT).contains(needle)).toList();
 }
 public BranchCheckpoint local(){return local;}
 public SessionAdvertisement advertisement()throws IOException {
  var hosts=new NetworkEnvironmentService().adapters().stream().map(NetworkEnvironmentService.Adapter::address).limit(7).toList();
  if(hosts.isEmpty())hosts=List.of("127.0.0.1");
  return new SessionAdvertisement(binding.get("session"),binding.get("name"),binding.getOrDefault("peerName",System.getenv().getOrDefault("COMPUTERNAME","Head")),
   binding.get("repo"),id(),hosts,control.port(),artifacts.port(),artifacts.port(),MODE,Long.parseLong(binding.get("generation")),System.currentTimeMillis(),election==null?1L:election.term());
 }
 private void saveBinding()throws IOException {
  Path file=cache.resolve("binding.bin"),temp=cache.resolve("binding.tmp");Files.write(temp,MetadataWire.encode(binding));Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);
 }
 private void log(String message){
  log.addLast(message);while(log.size()>300)log.pollFirst();
  if(eventLog!=null)try{eventLog.append(message);}catch(IOException ignored){}
 }
 public void close()throws IOException {
  if(!closeStarted.compareAndSet(false,true))return;closed=true;
  boolean interrupted=Thread.interrupted();
  if(!isHead()&&local!=null&&client!=null)try{client.call("SUSPEND",Map.of("workspace",local.workspace()));}catch(IOException ignored){}
  timer.shutdownNow();integrationWorker.shutdownNow();if(discovery!=null)discovery.close();
  IOException failure=null;
  for(AutoCloseable resource:new AutoCloseable[]{control,artifacts,eventLog})if(resource!=null)try{resource.close();}catch(Exception e){if(failure==null)failure=new IOException("Không đóng được tài nguyên phiên",e);else failure.addSuppressed(e);}
  try{timer.awaitTermination(10,TimeUnit.SECONDS);integrationWorker.awaitTermination(35,TimeUnit.SECONDS);}catch(InterruptedException e){interrupted=true;}
  userOperation.lock();
  try{if(store!=null)store.close();}catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
  finally{try{if(lock.isValid())lock.release();}finally{try{lockChannel.close();}finally{userOperation.unlock();if(interrupted)Thread.currentThread().interrupt();}}}
  if(failure!=null)throw failure;
 }
}
