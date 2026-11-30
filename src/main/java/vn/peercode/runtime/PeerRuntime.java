package vn.peercode.runtime;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import vn.peercode.session.*;
import vn.peercode.transfer.*;
import vn.peercode.workspace.*;
import vn.peercode.sync.*;
import vn.peercode.conflict.*;
import vn.peercode.domain.model.*;
import vn.peercode.git.*;
import vn.peercode.storage.SessionEventLog;

/** One desktop/headless peer: authority is metadata-only; every data fetch targets a holder endpoint. */
public final class PeerRuntime implements AutoCloseable {
    public record Member(String id,String name,String host,int port,String role,boolean active,String presence,boolean ready){}
    private final WorkspaceEngine workspace;
    private SessionEventLog eventStore;
    private final PeerIdentity identity;
    private final Map<String,String> binding=new LinkedHashMap<>();
    private final ScheduledExecutorService background=Executors.newSingleThreadScheduledExecutor();
    private final Deque<String> activity=new ConcurrentLinkedDeque<>();
    private final List<String> legacyActivity=new CopyOnWriteArrayList<>();
    private volatile Map<String,Member> members=Map.of();
    private volatile String network="STARTING",policyVersion="0";
    private volatile long lastContact=0;
    private volatile boolean paused=false,closed=false;
    private final java.util.concurrent.atomic.AtomicBoolean closeStarted=new java.util.concurrent.atomic.AtomicBoolean();
    private CoordinatorClient coordinator;
    private CoordinatorStore authority;
    private CoordinatorServer controlServer;
    private BlobTransferServer dataServer;
    private RecursiveWatcher watcher;
    private LanDiscovery discovery;
    private vn.peercode.bootstrap.BootstrapService bootstrap;
    private AppDiscoveryService automaticLan;
    private volatile boolean onboarding;
    private final long endpointGeneration=System.currentTimeMillis();
    private long cursor=0,lastSnapshot=0,nextConnect=0,backoff=1000;
    private final Map<String,BlobTransferClient> dataClients=new HashMap<>();
    private final Set<ContentHash> announced=new HashSet<>();
    private PeerRuntime(Path project)throws IOException{
        workspace=new WorkspaceEngine(project);
        try{
            eventStore=new SessionEventLog(project.resolve(".peercode/events.db"));
            identity=PeerIdentity.loadOrCreate(project.resolve(".peercode"));
            Path file=project.resolve(".peercode/binding.bin");
            if(Files.exists(file)){binding.putAll(MetadataWire.decode(Files.readAllBytes(file)));cursor=Long.parseLong(binding.getOrDefault("cursor","0"));}
            restoreActivity();
        }catch(IOException|RuntimeException e){if(eventStore!=null)try{eventStore.close();}catch(IOException ignored){}workspace.close();background.shutdownNow();throw e;}
    }
    public static PeerRuntime create(Path project,String name,String bind,int controlPort,int dataPort,int discoveryPort)throws IOException{
        PeerRuntime runtime=new PeerRuntime(project);
        try{runtime.startHost(name,bind,controlPort,dataPort,discoveryPort);return runtime;}
        catch(IOException|RuntimeException e){runtime.close();throw e;}
    }
    public static PeerRuntime join(Path project,String name,String host,int controlPort,String pin,String bind,int dataPort)throws IOException{
        PeerRuntime runtime=new PeerRuntime(project);
        try{runtime.startGuest(name,host,controlPort,pin,bind,dataPort);return runtime;}
        catch(IOException|RuntimeException e){runtime.close();throw e;}
    }
    public synchronized void enableOnboarding(String repositoryUrl)throws IOException{
        if(authority==null)throw new IOException("Only head can serve Git");
        authority.enableOpenOnboarding(repositoryUrl);bootstrap=new vn.peercode.bootstrap.BootstrapService(identity,authority,workspace);
        controlServer.setExtension(bootstrap);binding.put("automatic","true");binding.put("repositoryUrl",repositoryUrl);saveBinding();
        tick();
    }
    public static PeerRuntime createAutomatic(Path project,String url,String name,java.util.function.Consumer<String> progress)throws IOException{
        Path root=vn.peercode.bootstrap.RepositorySetupService.prepare(project,url,progress);
        boolean previous=Files.exists(root.resolve(".peercode/binding.bin"));
        boolean auto=!previous||Boolean.parseBoolean(MetadataWire.decode(Files.readAllBytes(root.resolve(".peercode/binding.bin"))).getOrDefault("automatic","false"));
        PeerRuntime runtime=create(root,name,"0.0.0.0",0,0,0);
        try{
            runtime.discovery.close();runtime.discovery=null;
            if(auto)runtime.enableOnboarding(vn.peercode.bootstrap.RepositorySetupService.canonicalUrl(url));
            runtime.binding.put("generation",Long.toString(Math.max(System.currentTimeMillis(),Long.parseLong(runtime.binding.getOrDefault("generation","0"))+1)));runtime.saveBinding();
            runtime.automaticLan=new AppDiscoveryService();runtime.automaticLan.publish(runtime.advertisement());
            vn.peercode.bootstrap.BootstrapJournal.cleanupPromoted(root);
            progress.accept("Phiên đã mở; đang phát tín hiệu LAN");return runtime;
        }catch(IOException|RuntimeException e){runtime.close();throw e;}
    }
    public static PeerRuntime joinAutomatic(Path project,SessionAdvertisement offer,String name,java.util.function.Consumer<String> progress)throws IOException{
        Path root=project.toAbsolutePath().normalize();
        if(!Files.isDirectory(root.resolve(".git"))){
            if(offer.bootstrapPort()==0)throw new IOException("Phiên cũ yêu cầu chọn Git clone đã chuẩn bị");
            root=vn.peercode.bootstrap.BootstrapClient.prepare(root,offer,name,progress);
        }
        IOException failure=null;
        for(String address:offer.hosts())try{
            PeerRuntime runtime=join(root,name,address,offer.controlPort(),offer.pin(),"0.0.0.0",0);
            try{
                runtime.binding.put("automatic","true");runtime.saveBinding();
                runtime.automaticLan=new AppDiscoveryService();
                if(runtime.onboarding)runtime.finishInitial(progress);
                vn.peercode.bootstrap.BootstrapJournal.cleanupPromoted(root);
                return runtime;
            }catch(IOException|RuntimeException e){runtime.close();throw e;}
        }catch(IOException e){failure=e;vn.peercode.bootstrap.GitBundleService.checkCancelled();}
        throw failure==null?new IOException("Không có địa chỉ head"):failure;
    }
    private void finishInitial(java.util.function.Consumer<String> progress)throws IOException{
        long deadline=System.nanoTime()+30_000_000_000L;
        progress.accept("Đang đồng bộ trạng thái đầu tiên…");
        while(System.nanoTime()<deadline){
            vn.peercode.bootstrap.GitBundleService.checkCancelled();
            synchronized(this){
                tick();boolean complete=network.equals("ACTIVE");
                for(var state:workspace.states()){
                    if(state.status()==WorkspaceSyncStatus.INCOMING_CHANGE){
                        if(state.known().head().exists()&&workspace.blobs().find(state.known().head().contentHash()).isEmpty()){complete=false;continue;}
                        workspace.apply(state.known().path());
                    }else if(state.status()!=WorkspaceSyncStatus.SYNCHRONIZED)throw new IOException("Workspace mới đã bị sửa; giữ dữ liệu và chuyển sang Review");
                }
                if(complete){onboarding=false;binding.put("initialPending","false");saveBinding();Files.deleteIfExists(workspace.root().resolve(".peercode/bootstrap-ready.bin"));reportWorkspace();return;}
            }
            try{Thread.sleep(250);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.io.InterruptedIOException("Đã hủy đồng bộ ban đầu");}
        }throw new IOException("Chưa tải đủ nội dung; mở lại cùng thư mục để tiếp tục");
    }
    public synchronized void continueInReview()throws IOException{onboarding=false;binding.put("initialPending","false");saveBinding();}
    private String validateGit(boolean fresh)throws IOException{
        var git=new GitRepositoryInspector().inspect(workspace.root());
        if(!git.repositoryFound()||git.headCommit().isEmpty()||!git.workTree().equals(workspace.root())||git.operationInProgress())
            throw new IOException("Select the root of a Git repository with a committed HEAD and no merge/rebase");
        try(var repository=org.eclipse.jgit.api.Git.open(workspace.root().toFile())){
            if(repository.getRepository().getConfig().getBoolean("core","sparseCheckout",false))throw new IOException("Sparse checkout is unsupported in this session");
            var index=repository.getRepository().readDirCache();
            for(int i=0;i<index.getEntryCount();i++)if(index.getEntry(i).getFileMode().equals(org.eclipse.jgit.lib.FileMode.GITLINK))throw new IOException("Submodules are outside MVP scope");
        }
        if(fresh){
            var policy=ProjectFilePolicy.load(workspace.root());
            for(String path:git.changedPaths()){
                try{if(policy.includes(new RelativeProjectPath(path)))throw new IOException("Shared working tree must be clean before first join/create");}
                catch(IllegalArgumentException e){throw new IOException("Nonportable Git path",e);}
            }
        }return git.headCommit().orElseThrow();
    }
    private void startHost(String name,String bind,int controlPort,int dataPort,int discoveryPort)throws IOException{
        boolean fresh=binding.isEmpty();
        if(!fresh&&!"HOST".equals(binding.get("mode")))throw new IOException("This workspace is bound to a joined session");
        String base=validateGit(fresh);
        if(!fresh&&!base.equals(binding.get("base")))throw new IOException("Git HEAD differs from persisted session base");
        var scope=ProjectFilePolicy.load(workspace.root());
        var baseline=new BaselineManifestBuilder(workspace.blobs()).build(workspace.root(),scope);
        workspace.initialize(baseline,id());
        authority=new CoordinatorStore(workspace.root().resolve(".peercode"),scope);
        startData(bind,dataPort);
        authority.initialize(name,base,baseline,id(),advertised(bind),dataServer.port());
        controlServer=new CoordinatorServer(identity,InetAddress.getByName(bind),controlPort,authority);
        coordinator=new CoordinatorClient(identity,new InetSocketAddress(bind.equals("0.0.0.0")?"127.0.0.1":bind,controlServer.port()),identity.pin());
        Map<String,String> info=coordinator.call("INFO",Map.of());
        if(fresh){binding.put("baseline",baseline.digest().value());binding.put("base",base);binding.put("scope",scope.fingerprint());}
        binding.put("mode","HOST");binding.put("session",info.get("session"));binding.put("host",advertised(bind));
        binding.put("control",Integer.toString(controlServer.port()));binding.put("pin",id());binding.put("name",name);
        saveBinding();
        discovery=new LanDiscovery(discoveryPort);
        authority.handle(id(),advertised(bind),Map.of("action","JOIN","name",name,"base",binding.get("base"),"baseline",binding.get("baseline"),
            "scope",binding.get("scope"),"port",Integer.toString(dataServer.port())));
        begin();log("Session "+binding.get("session")+" control="+binding.get("host")+":"+controlServer.port()+" pin="+id());
    }
    private void startGuest(String name,String host,int controlPort,String pin,String bind,int dataPort)throws IOException{
        boolean fresh=binding.isEmpty();
        if(!fresh&&(!pin.equals(binding.get("pin"))||!"GUEST".equals(binding.get("mode"))))throw new IOException("Workspace already belongs to another session");
        String base=validateGit(fresh);coordinator=new CoordinatorClient(identity,new InetSocketAddress(host,controlPort),new TlsPeerIdentity(pin));
        Map<String,String> info=coordinator.call("INFO",Map.of());
        if(!fresh&&!Objects.equals(binding.get("session"),info.get("session")))throw new IOException("Session identity changed");
        var policy=ProjectFilePolicy.load(workspace.root());
        if(!base.equals(info.get("base"))||!policy.fingerprint().equals(info.get("scope")))throw new IOException("BASE/SCOPE_MISMATCH");
        if(fresh){
            var baseline=new BaselineManifestBuilder(workspace.blobs()).build(workspace.root(),policy);
            if(!baseline.digest().value().equals(info.get("baseline")))throw new IOException("MANIFEST_MISMATCH");
            workspace.initialize(baseline,id());binding.put("baseline",baseline.digest().value());binding.put("scope",policy.fingerprint());binding.put("base",base);
        }
        startData(bind,dataPort);
        Map<String,String> joinRequest=new LinkedHashMap<>(Map.of("name",name,"base",binding.get("base"),"baseline",binding.get("baseline"),
            "scope",binding.get("scope"),"port",Integer.toString(dataServer.port())));
        Path ready=workspace.root().resolve(".peercode/bootstrap-ready.bin");
        onboarding=Files.exists(ready)||Boolean.parseBoolean(binding.getOrDefault("initialPending","false"));
        Map<String,String> response;
        if(Files.exists(ready)){
            var token=MetadataWire.decode(Files.readAllBytes(ready));
            if(!info.get("session").equals(token.get("session")))throw new IOException("Bootstrap session changed");
            joinRequest.put("grant",token.get("grant"));response=coordinator.call("COMPLETE_JOIN",joinRequest);
            if("GRANT_EXPIRED".equals(response.get("status")))response=coordinator.call("JOIN",joinRequest);
        }else response=coordinator.call("JOIN",joinRequest);
        if(!List.of("PENDING","APPROVED").contains(response.get("status")))throw new IOException("Join: "+response.get("status"));
        binding.put("mode","GUEST");binding.put("session",info.get("session"));binding.put("host",host);
        binding.put("control",Integer.toString(controlPort));binding.put("pin",pin);binding.put("name",name);saveBinding();
        if(onboarding){binding.put("initialPending","true");saveBinding();}
        network=response.get("status");begin();log("Join "+network+" identity="+id());
    }
    private void startData(String bind,int port)throws IOException{
        dataServer=new BlobTransferServer(TlsContexts.mutualServer(identity,this::approvedCached),InetAddress.getByName(bind),port,workspace.blobs(),
            (peer,hash)->{
                if(!approvedCached(peer)||paused)return false;
                try{return "OK".equals(coordinator.call("ACCESS",Map.of("peer",peer,"hash",hash.value())).get("status"));}
                catch(IOException e){return false;}
            });
    }
    private boolean approvedCached(String id){
        Member member=members.get(id);
        return member!=null&&member.active()&&System.nanoTime()-lastContact<6_000_000_000L;
    }
    private void begin()throws IOException{
        if(!binding.containsKey("gitGuard")){binding.put("gitGuard",gitGuard());saveBinding();}
        watcher=new RecursiveWatcher(workspace,this::log);
        workspace.rescan();
        background.scheduleWithFixedDelay(()->{try{tick();}catch(Exception e){log("Tick: "+e.getMessage());}},0,2,TimeUnit.SECONDS);
    }
    public synchronized void tick()throws IOException{
        if(closed)return;
        if(automaticLan!=null&&authority!=null)automaticLan.publish(advertisement());
        if(paused){
            try{
                var heartbeat=coordinator.call("HEARTBEAT",Map.of());
                if(!"OK".equals(heartbeat.get("status"))){network=heartbeat.get("status");return;}
                lastContact=System.nanoTime();refreshMembers();reportWorkspace();
            }catch(IOException e){log("Paused heartbeat unavailable");}
            return;
        }
        if(System.nanoTime()<nextConnect)return;
        try{
            if(!validateGit(false).equals(binding.get("base"))||!ProjectFilePolicy.load(workspace.root()).fingerprint().equals(binding.get("scope"))||!gitGuard().equals(binding.get("gitGuard"))){
                paused=true;network="PAUSED_GIT_OR_SCOPE_CHANGED";log(network);return;
            }
        }catch(IOException e){paused=true;network="PAUSED_GIT_ERROR";log(e.getMessage());return;}
        try{
            var info=coordinator.call("HEARTBEAT",authority==null?Map.of("port",Integer.toString(dataServer.port()),"generation",Long.toString(endpointGeneration)):Map.of());
            if(!"OK".equals(info.get("status"))){network=info.get("status");return;}
            if(!info.get("session").equals(binding.get("session")))throw new IOException("Coordinator session changed");
            lastContact=System.nanoTime();network="ACTIVE";backoff=1000;policyVersion=info.get("policyVersion");
            refreshMembers();
            if(lastSnapshot==0||System.nanoTime()-lastSnapshot>15_000_000_000L)snapshot();
            replay();
            downloadHeads();
            publishDrafts();
            reportWorkspace();
            if(discovery!=null){
                try{discovery.announce(InetAddress.getByName("255.255.255.255"),discovery.port(),binding.get("name"),binding.get("session"),controlServer.port());}
                catch(IOException e){log("Discovery unavailable; manual join remains available");}
            }
        }catch(IOException e){
            network="COORDINATOR_UNREACHABLE";nextConnect=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(backoff+ThreadLocalRandom.current().nextInt(200));
            backoff=Math.min(15000,backoff*2);log(network+": "+e.getMessage());
            rediscoverHead();
        }
    }
    private void rediscoverHead()throws IOException{
        if(automaticLan==null||authority!=null)return;
        automaticLan.query();
        for(var offer:automaticLan.sessions()){
            if(!offer.session().equals(binding.get("session")))continue;
            if(!offer.pin().equals(binding.get("pin"))){log("Head fingerprint changed; keeping saved identity");continue;}
            for(String address:offer.hosts().stream().limit(3).toList()){
                if(address.equals(binding.get("host"))&&offer.controlPort()==Integer.parseInt(binding.get("control")))continue;
                try{
                    var candidate=new CoordinatorClient(identity,new InetSocketAddress(address,offer.controlPort()),new TlsPeerIdentity(binding.get("pin")),1000,3000);
                    var info=candidate.call("INFO",Map.of());if(!binding.get("session").equals(info.get("session")))continue;
                    var response=candidate.call("JOIN",Map.of("name",binding.get("name"),"base",binding.get("base"),"baseline",binding.get("baseline"),"scope",binding.get("scope"),"port",Integer.toString(dataServer.port())));
                    if(!"APPROVED".equals(response.get("status")))continue;
                    coordinator=new CoordinatorClient(identity,new InetSocketAddress(address,offer.controlPort()),new TlsPeerIdentity(binding.get("pin")));
                    binding.put("host",address);binding.put("control",Integer.toString(offer.controlPort()));saveBinding();dataClients.clear();nextConnect=0;backoff=1000;
                    log("Rediscovered head "+address+":"+offer.controlPort());return;
                }catch(IOException ignored){}
            }
        }
    }
    private void refreshMembers()throws IOException{
        Map<String,String> reply=coordinator.call("MEMBERS",Map.of());Map<String,Member> result=new LinkedHashMap<>();
        int count=Integer.parseInt(reply.get("count"));
        for(int i=0;i<count;i++){String p="m"+i+".";String id=reply.get(p+"id");
            String reachableHost=authority==null&&id.equals(binding.get("pin"))?binding.get("host"):reply.get(p+"host");
            result.put(id,new Member(id,reply.get(p+"name"),reachableHost,Integer.parseInt(reply.get(p+"port")),reply.get(p+"role"),
                reply.get(p+"approved").equals("1")&&reply.get(p+"revoked").equals("0"),reply.get(p+"presence"),Boolean.parseBoolean(reply.get(p+"ready"))));
        }members=Map.copyOf(result);
    }
    private void snapshot()throws IOException{
        for(int attempt=0;attempt<3;attempt++){
            List<SessionHead> heads=new ArrayList<>();long sequence=-1;boolean consistent=true;int offset=0,total;
            do{
                Map<String,String> page=coordinator.call("HEADS",Map.of("offset",Integer.toString(offset)));
                long pageSeq=Long.parseLong(page.get("seq"));if(sequence<0)sequence=pageSeq;
                if(pageSeq!=sequence){consistent=false;break;}
                int count=Integer.parseInt(page.get("count"));total=Integer.parseInt(page.get("total"));
                for(int i=0;i<count;i++)heads.add(SessionHead.from(prefix(page,"h"+i+".")));
                offset+=count;if(count==0&&offset<total)throw new IOException("Invalid snapshot page");
            }while(offset<total);
            if(!consistent)continue;
            for(var head:heads)workspace.receive(head);cursor=sequence;saveBinding();lastSnapshot=System.nanoTime();return;
        }throw new IOException("Snapshot changed during paging; retry later");
    }
    private void replay()throws IOException{
        while(true){
            var reply=coordinator.call("EVENTS",Map.of("after",Long.toString(cursor)));int count=Integer.parseInt(reply.get("count"));
            for(int i=0;i<count;i++){
                var event=prefix(reply,"e"+i+".");long seq=Long.parseLong(event.get("seq"));
                if(seq!=cursor+1)throw new IOException("Event gap");
                if("HEAD".equals(event.get("kind")))workspace.receive(SessionHead.from(event));cursor=seq;
            }
            saveBinding();if(count<64)return;
        }
    }
    private void downloadHeads()throws IOException{
        List<ContentHash> verified=new ArrayList<>();
        for(var state:workspace.states()){
            var head=state.known();if(!head.head().exists())continue;
            var hash=head.head().contentHash();
            if(workspace.blobs().find(hash).isPresent()){if(!announced.contains(hash))verified.add(hash);continue;}
            List<Member> holders=new ArrayList<>(members.values());
            holders.sort(Comparator.comparing(m->!m.id().equals(head.author())));
            boolean found=false;
            for(Member peer:holders){
                if(!peer.active()||peer.id().equals(id()))continue;
                try{
                    BlobTransferClient client=dataClients.get(peer.id());
                    if(client==null){client=new BlobTransferClient(TlsContexts.mutualClient(identity,new TlsPeerIdentity(peer.id())),workspace.blobs(),1);dataClients.put(peer.id(),client);}
                    var receipt=client.fetch(new InetSocketAddress(peer.host(),peer.port()),new TransferRequest(hash,head.size()));
                    verified.add(hash);
                    log("P2P "+peer.name()+"["+peer.id().substring(0,12)+"] -> "+binding.get("name")+" bytes="+receipt.blob().size()+" hash="+hash.value());
                    found=true;break;
                }catch(IOException e){log("Holder "+peer.name()+" unavailable for "+head.path().value());}
            }
            if(!found)log("CONTENT_UNAVAILABLE "+head.path().value());
        }
        for(int offset=0;offset<verified.size();offset+=128){
            List<ContentHash> batch=verified.subList(offset,Math.min(offset+128,verified.size()));
            Map<String,String> request=new LinkedHashMap<>();request.put("count",Integer.toString(batch.size()));
            for(int i=0;i<batch.size();i++)request.put("h"+i,batch.get(i).value());
            requireOk(coordinator.call("HAVE_BATCH",request));announced.addAll(batch);
        }
    }
    public synchronized void publishDrafts()throws IOException{
        if(!network.equals("ACTIVE")||paused||onboarding)return;
        if(!validateGit(false).equals(binding.get("base"))||!ProjectFilePolicy.load(workspace.root()).fingerprint().equals(binding.get("scope"))||!gitGuard().equals(binding.get("gitGuard"))){
            paused=true;network="PAUSED_GIT_OR_SCOPE_CHANGED";return;
        }
        for(var state:workspace.states()){
            if(state.status()!=WorkspaceSyncStatus.LOCAL_DRAFT)continue;
            if(!workspace.conflict(state.known().path()).isEmpty())continue;
            try{workspace.proposal(state.known().path(),policyVersion);}catch(IOException e){/* previous rejection or no stable draft */}
        }
        for(var proposal:workspace.outbox()){
            var response=coordinator.call("PROPOSE",proposal);String status=response.get("status");
            if(status.equals("UNAUTHORIZED")){network=status;return;}
            workspace.outcome(proposal,response);
            if(response.containsKey("path"))workspace.receive(SessionHead.from(response));
            log("Publish "+proposal.get("path")+" "+status);
        }
    }
    public synchronized void apply(RelativeProjectPath path)throws IOException{
        requireOnline();
        var expected=workspace.state(path).known().head();var current=SessionHead.from(coordinator.call("HEAD",Map.of("path",path.value())));
        workspace.receive(current);
        if(!current.head().equals(expected))throw new IOException("STALE_HEAD: refresh before Apply");
        workspace.apply(path);reportWorkspace();log("Applied "+path.value());
    }
    public synchronized ConflictService.Preview preview(RelativeProjectPath path)throws IOException{return new ConflictService(workspace).preview(path);}
    public synchronized void resolve(ConflictService.Preview preview,byte[] bytes)throws IOException{
        if(bytes!=null){
            var retained=workspace.blobs().store(new ByteArrayInputStream(bytes),bytes.length,WorkspaceEngine.hash(bytes));
            var record=new LinkedHashMap<>(workspace.conflict(preview.path()));
            record.put("kind","CANDIDATE_READY");record.put("candidate",retained.hash().value());workspace.recordConflict(preview.path(),record);
        }
        requireOnline();
        if(!Arrays.equals(bytes,preview.remote()))requireOk(coordinator.call("CAN_WRITE",Map.of("path",preview.path().value())));
        var current=SessionHead.from(coordinator.call("HEAD",Map.of("path",preview.path().value())));
        workspace.receive(current);
        if(!current.head().equals(preview.remoteHead())){
            if(bytes!=null){
                var candidate=workspace.blobs().store(new ByteArrayInputStream(bytes),bytes.length,WorkspaceEngine.hash(bytes));
                workspace.recordConflict(preview.path(),Map.of("kind","STALE_RESOLUTION","candidate",candidate.hash().value()));
            }
            throw new IOException("STALE_HEAD: candidate retained in Conflict Center");
        }
        new ConflictService(workspace).resolve(preview,bytes);log("Resolved "+preview.path().value()+"; ready for CAS publish");
    }
    public synchronized void keepBoth(ConflictService.Preview preview)throws IOException{
        if(preview.local()!=null)workspace.keepCopy(preview.path(),preview.local());
        resolve(preview,preview.remote());log("Local copy retained under .peercode/backups");
    }
    public synchronized void approve(String peer,String role)throws IOException{
        requireOk(coordinator.call("APPROVE",Map.of("peer",peer,"role",role)));refreshMembers();log("Approved "+peer.substring(0,12)+" "+role);
    }
    public synchronized void revoke(String peer)throws IOException{requireOk(coordinator.call("REVOKE",Map.of("peer",peer)));refreshMembers();}
    public synchronized void setPolicy(String prefix,String owners,boolean shared)throws IOException{
        var current=coordinator.call("POLICY",Map.of());requireOk(coordinator.call("SET_POLICY",Map.of("version",current.get("version"),"prefix",prefix,"owners",owners,"shared",Boolean.toString(shared))));
        policyVersion=coordinator.call("HEARTBEAT",Map.of()).get("policyVersion");log("Ownership updated: "+(prefix.isEmpty()?"project root":prefix));
    }
    public synchronized Map<String,String> policies()throws IOException{return coordinator.call("POLICY",Map.of());}
    private void reportWorkspace()throws IOException{
        boolean ready=workspace.outbox().isEmpty() && (network.equals("ACTIVE")||network.equals("PAUSED_MANUAL"))
            && validateGit(false).equals(binding.get("base")) && gitGuard().equals(binding.get("gitGuard"));
        for(var state:workspace.states())if(state.status()!=WorkspaceSyncStatus.SYNCHRONIZED||!workspace.conflict(state.known().path()).isEmpty())ready=false;
        coordinator.call("WORKSPACE_STATUS",Map.of("seq",Long.toString(cursor),"ready",Boolean.toString(ready)));
    }
    private String gitGuard()throws IOException{
        StringBuilder guard=new StringBuilder();
        try(var git=org.eclipse.jgit.api.Git.open(workspace.root().toFile())){
            guard.append(git.getRepository().getFullBranch()).append('\n');
            var index=git.getRepository().readDirCache();
            for(int i=0;i<index.getEntryCount();i++){var e=index.getEntry(i);guard.append(e.getPathString()).append('|').append(e.getStage()).append('|').append(e.getFileMode()).append('|').append(e.getObjectId().name()).append('\n');}
        }return WorkspaceEngine.hash(guard.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).value();
    }
    public synchronized void pause(){paused=true;network="PAUSED_MANUAL";log("Paused by user");}
    public synchronized void resume()throws IOException{paused=false;nextConnect=0;tick();}
    private void requireOnline()throws IOException{if(!network.equals("ACTIVE")||paused||System.nanoTime()-lastContact>6_000_000_000L)throw new IOException("Session offline/paused; keep local work");}
    private static void requireOk(Map<String,String> reply)throws IOException{if(!"OK".equals(reply.get("status")))throw new IOException(reply.get("status"));}
    private static Map<String,String> prefix(Map<String,String> fields,String prefix){
        Map<String,String> out=new LinkedHashMap<>();fields.forEach((k,v)->{if(k.startsWith(prefix))out.put(k.substring(prefix.length()),v);});return out;
    }
    public String id(){return identity.pin().certificateFingerprint();}
    public synchronized SessionAdvertisement advertisement()throws IOException{
        if(authority==null)throw new IOException("Only head advertises");
        List<String> hosts=new vn.peercode.network.NetworkEnvironmentService().adapters().stream().map(a->a.address()).distinct().limit(7).toList();
        if(hosts.isEmpty())hosts=List.of("127.0.0.1");
        String url=binding.getOrDefault("repositoryUrl","");
        return new SessionAdvertisement(binding.get("session"),binding.get("name"),System.getenv().getOrDefault("COMPUTERNAME","Head"),
            url.isEmpty()?"":vn.peercode.bootstrap.RepositorySetupService.repositoryKey(url),id(),hosts,controlServer.port(),dataServer.port(),
            bootstrap==null?0:bootstrap.port(),bootstrap==null?"MANUAL":"OPEN",Long.parseLong(binding.getOrDefault("generation","1")),System.currentTimeMillis());
    }
    public String network(){return network;}
    public List<Member> members(){return List.copyOf(members.values());}
    public WorkspaceEngine workspace(){return workspace;}
    public List<String> activity(){return activity("");}
    public List<String> activity(String query){
        String needle=Objects.toString(query,"").toLowerCase(Locale.ROOT);
        if(eventStore!=null)try{
            var events=eventStore.search(query,500);var known=events.stream().map(e->e.message().toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
            var result=new ArrayList<>(events.stream().map(e->e.display(ZoneId.systemDefault())).toList());
            for(String line:legacyActivity){String message=line.substring(Math.min(line.indexOf(' ')+1,line.length()));if(!known.contains(message.toLowerCase(Locale.ROOT))&&line.toLowerCase(Locale.ROOT).contains(needle))result.add(line);}
            return result.stream().limit(500).toList();
        }catch(IOException ignored){}
        synchronized(activity){return activity.stream().filter(line->line.toLowerCase(Locale.ROOT).contains(needle)).toList();}
    }
    public synchronized String endpoint(){return binding.getOrDefault("host","")+":"+binding.getOrDefault("control","");}
    public synchronized String coordinatorPin(){return binding.get("pin");}
    public void log(String message){
        String line=Instant.now()+" "+message;
        synchronized(activity){
            activity.add(line);while(activity.size()>300)activity.poll();
            try{
                if(eventStore!=null)eventStore.append(message);
                Path folder=workspace.root().resolve(".peercode"),file=folder.resolve("activity.log"),previous=folder.resolve("activity.previous.log");
                if(Files.isSymbolicLink(folder)||Files.isSymbolicLink(file)||Files.isSymbolicLink(previous)||!folder.toRealPath().equals(folder.toAbsolutePath().normalize()))throw new IOException("Activity log path link blocked");
                if(Files.exists(file)&&Files.size(file)>2*1024*1024)Files.move(file,file.resolveSibling("activity.previous.log"),StandardCopyOption.REPLACE_EXISTING);
                Files.writeString(file,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            }catch(IOException ignored){}
        }
    }
    private void restoreActivity(){
        try{
            Path folder=workspace.root().resolve(".peercode");
            Path current=folder.resolve("activity.log"),previous=folder.resolve("activity.previous.log");
            if(Files.isSymbolicLink(folder)||Files.isSymbolicLink(current)||Files.isSymbolicLink(previous))return;
            synchronized(activity){
                for(Path file:List.of(previous,current))if(Files.isRegularFile(file)&&Files.size(file)<=2*1024*1024){
                    for(String line:Files.readAllLines(file))if(!line.isBlank()){activity.addLast(line);legacyActivity.add(line);while(activity.size()>300)activity.pollFirst();while(legacyActivity.size()>300)legacyActivity.removeFirst();}
                }
            }
        }catch(IOException ignored){}
    }
    private synchronized void saveBinding()throws IOException{
        binding.put("cursor",Long.toString(cursor));Path file=workspace.root().resolve(".peercode/binding.bin"),temp=file.resolveSibling("binding.tmp");
        Files.write(temp,MetadataWire.encode(binding));
        try{Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException e){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
    }
    private static String advertised(String bind)throws IOException{return bind.equals("0.0.0.0")?new vn.peercode.network.NetworkEnvironmentService().preferredAddress():bind;}
    @Override public void close()throws IOException{
        if(!closeStarted.compareAndSet(false,true))return;
        closed=true;background.shutdownNow();IOException failure=null;
        boolean interrupted=Thread.interrupted();
        for(AutoCloseable resource:new AutoCloseable[]{watcher,dataServer,bootstrap,controlServer,discovery,automaticLan}){
            if(resource!=null)try{resource.close();}catch(Exception e){failure=new IOException("Closing peer failed",e);}
        }
        try{if(!background.awaitTermination(25,TimeUnit.SECONDS))failure=new IOException("Peer background did not stop within shutdown timeout");}
        catch(InterruptedException e){interrupted=true;}
        for(AutoCloseable resource:new AutoCloseable[]{authority,eventStore,workspace}){
            if(resource!=null)try{resource.close();}catch(Exception e){failure=new IOException("Closing peer failed",e);}
        }
        if(interrupted)Thread.currentThread().interrupt();
        if(failure!=null)throw failure;
    }
}
