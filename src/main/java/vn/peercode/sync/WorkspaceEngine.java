package vn.peercode.sync;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.*;
import java.util.*;
import vn.peercode.domain.model.*;
import vn.peercode.workspace.*;
import vn.peercode.storage.*;
import vn.peercode.session.*;

/** Durable local working/base/head and immutable outbox. All filesystem apply passes through its journal. */
public final class WorkspaceEngine implements AutoCloseable {
    public record State(SessionHead known, FileHead applied, ContentHash working) {
        public WorkspaceSyncStatus status(){return new WorkspaceFileState(known.path(),known.head(),applied,working).synchronizationStatus();}
    }
    private final Path root,stateRoot;
    private final LocalBlobStore blobs;
    private final ProjectFilePolicy policy;
    private Connection db;
    private java.nio.channels.FileChannel lockChannel;
    private java.nio.channels.FileLock profileLock;
    public WorkspaceEngine(Path project)throws IOException {
        try {
            root=project.toRealPath();stateRoot=root.resolve(".peercode");Files.createDirectories(stateRoot);
            if (Files.isSymbolicLink(stateRoot) || !stateRoot.toRealPath().startsWith(root)) throw new IOException("State root must not be a link");
            Files.walkFileTree(stateRoot,new SimpleFileVisitor<>(){
                public FileVisitResult preVisitDirectory(Path directory,BasicFileAttributes attributes)throws IOException{
                    if(!directory.toRealPath().equals(directory.toAbsolutePath().normalize()))throw new IOException("State directory alias/link blocked");
                    return FileVisitResult.CONTINUE;
                }
                public FileVisitResult visitFile(Path file,BasicFileAttributes attributes)throws IOException{
                    if(attributes.isSymbolicLink()||attributes.isOther())throw new IOException("State file link blocked");
                    return FileVisitResult.CONTINUE;
                }
            });
            lockChannel=java.nio.channels.FileChannel.open(stateRoot.resolve("profile.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            try { profileLock=lockChannel.tryLock(); }
            catch(java.nio.channels.OverlappingFileLockException e){lockChannel.close();throw new IOException("Workspace already open in another peer",e);}
            if(profileLock==null){lockChannel.close();throw new IOException("Workspace already open in another process");}
            Path incoming=stateRoot.resolve("blobs/incoming");
            if(Files.isDirectory(incoming,LinkOption.NOFOLLOW_LINKS)){
                if(!incoming.toRealPath().startsWith(stateRoot.toRealPath()))throw new IOException("Incoming storage link blocked");
                try(var parts=Files.list(incoming)){
                    for(Path part:parts.filter(p->p.getFileName().toString().matches("[0-9a-f-]{36}\\.part")).toList())
                        Files.deleteIfExists(part);
                }
            }
            blobs=new LocalBlobStore(stateRoot);policy=ProjectFilePolicy.load(root);
            db=DriverManager.getConnection("jdbc:sqlite:"+stateRoot.resolve("workspace.db"));
            try(Statement s=db.createStatement()){
                s.execute("PRAGMA journal_mode=WAL");s.execute("PRAGMA synchronous=FULL");s.execute("PRAGMA busy_timeout=5000");
                s.execute("CREATE TABLE IF NOT EXISTS states(path TEXT PRIMARY KEY,payload BLOB)");
                s.execute("CREATE TABLE IF NOT EXISTS outbox(id TEXT PRIMARY KEY,path TEXT,payload BLOB,status TEXT)");
                s.execute("CREATE TABLE IF NOT EXISTS journals(id TEXT PRIMARY KEY,path TEXT,expected TEXT,target TEXT,backup TEXT,stage TEXT,phase TEXT)");
                s.execute("CREATE TABLE IF NOT EXISTS conflicts(path TEXT PRIMARY KEY,payload BLOB)");
                s.execute("CREATE TABLE IF NOT EXISTS resolutions(path TEXT,revision INTEGER,parents TEXT,candidate TEXT)");
            }
            recover();
        }catch(SQLException|IOException|RuntimeException e){
            if(db!=null)try{db.close();}catch(SQLException ignored){}
            if(profileLock!=null)try{profileLock.release();}catch(IOException ignored){}
            if(lockChannel!=null)try{lockChannel.close();}catch(IOException ignored){}
            throw new IOException("Cannot open workspace state: "+e.getMessage(),e);
        }
    }
    public Path root(){return root;}
    public LocalBlobStore blobs(){return blobs;}
    public synchronized boolean hasState()throws IOException{return !states().isEmpty();}
    public synchronized void initialize(BaselineManifest baseline,String author)throws IOException {
        if(hasState())return;
        var initial=new ArrayList<State>();
        for(var entry:baseline.entries()){
            var head=new SessionHead(entry.path(),new FileHead(new FileRevision(0),true,entry.contentHash()),entry.size(),author);
            initial.add(new State(head,head.head(),entry.contentHash()));
        }
        saveBatch(initial);
    }
    public synchronized List<State> states()throws IOException{
        List<State> out=new ArrayList<>();
        try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT payload FROM states ORDER BY path")){
            while(r.next())out.add(decodeState(MetadataWire.decode(r.getBytes(1))));
        }catch(SQLException e){throw new IOException(e);}return out;
    }
    public synchronized State state(RelativeProjectPath path)throws IOException {
        try(PreparedStatement s=db.prepareStatement("SELECT payload FROM states WHERE path=?")){
            s.setString(1,path.value());try(ResultSet r=s.executeQuery()){
                if(r.next())return decodeState(MetadataWire.decode(r.getBytes(1)));
            }
        }catch(SQLException e){throw new IOException(e);}
        var absent=new FileHead(new FileRevision(0),false,null);
        return new State(new SessionHead(path,absent,0,""),absent,null);
    }
    public synchronized void receive(SessionHead incoming)throws IOException {
        if(!policy.includes(incoming.path()))throw new IOException("Head outside shared scope");
        State old=state(incoming.path());
        if(incoming.head().revision().value()<old.known().head().revision().value())return;
        if(incoming.head().revision().value()==old.known().head().revision().value()
            && !incoming.head().equals(old.known().head()))throw new IOException("Conflicting head at same revision");
        save(new State(incoming,old.applied(),old.working()));
    }
    public synchronized void rescan()throws IOException {
        Map<RelativeProjectPath,ContentHash> current=new TreeMap<>();
        Set<String> foldedPaths=new HashSet<>();
        Files.walkFileTree(root,new SimpleFileVisitor<>(){
            public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a)throws IOException{
                if(!dir.equals(root)){
                    if(!dir.toRealPath().equals(dir.toAbsolutePath().normalize()))return FileVisitResult.SKIP_SUBTREE;
                    if(a.isSymbolicLink()||a.isOther()||!policy.includesDirectory(protocol(dir)))return FileVisitResult.SKIP_SUBTREE;
                    if(Files.exists(dir.resolve(".git")))throw new IOException("Nested Git repository blocks workspace scan");
                }return FileVisitResult.CONTINUE;
            }
            public FileVisitResult visitFile(Path file,BasicFileAttributes a)throws IOException{
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Scan cancelled");
                if(!a.isRegularFile()||a.isSymbolicLink())return FileVisitResult.CONTINUE;
                RelativeProjectPath path=protocol(file);if(!policy.includes(path))return FileVisitResult.CONTINUE;
                if(current.size()>=10000)throw new IOException("Project exceeds 10000 file limit");
                ContentHash hash=stableSnapshot(file);
                if(!foldedPaths.add(path.value().toLowerCase(Locale.ROOT)))throw new IOException("Case collision");
                current.put(path,hash);return FileVisitResult.CONTINUE;
            }
        });
        var previous=new HashMap<RelativeProjectPath,State>();for(State s:states())previous.put(s.known().path(),s);
        Set<RelativeProjectPath> paths=new TreeSet<>(current.keySet());paths.addAll(previous.keySet());
        var changed=new ArrayList<State>();
        for(RelativeProjectPath path:paths){
            State old=previous.containsKey(path)?previous.get(path):state(path);
            State next=new State(old.known(),old.applied(),current.get(path));
            if(!next.equals(old)||!previous.containsKey(path))changed.add(next);
        }
        saveBatch(changed);
    }
    private ContentHash stableSnapshot(Path file)throws IOException{
        for(int i=0;i<3;i++){
            BasicFileAttributes before=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!before.isRegularFile()||before.isSymbolicLink())throw new IOException("Not a regular source file");
            StoredBlob blob=blobs.store(file);
            BasicFileAttributes after=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(before.size()==after.size()&&before.lastModifiedTime().equals(after.lastModifiedTime())&&Objects.equals(before.fileKey(),after.fileKey()))return blob.hash();
        }
        throw new IOException("Source changed while snapshotting: "+root.relativize(file));
    }
    public synchronized Map<String,String> proposal(RelativeProjectPath path,String policyVersion)throws IOException{
        for(Map<String,String> pending:outbox())if(pending.get("path").equals(path.value()))return pending;
        State s=state(path);
        if(Objects.equals(s.working(),s.applied().contentHash()))throw new IOException("No local draft");
        Map<String,String> p=new LinkedHashMap<>();
        p.put("id",UUID.randomUUID().toString());p.put("path",path.value());p.put("exists",Boolean.toString(s.working()!=null));
        p.put("hash",s.working()==null?"":s.working().value());p.put("size",Long.toString(s.working()==null?0:blobs.find(s.working()).orElseThrow().size()));
        p.put("expected",Long.toString(s.applied().revision().value()));p.put("baseExists",Boolean.toString(s.applied().exists()));
        p.put("baseHash",s.applied().exists()?s.applied().contentHash().value():"");p.put("policyVersion",policyVersion);
        try(PreparedStatement history=db.prepareStatement("SELECT parents FROM resolutions WHERE path=? AND revision=? ORDER BY rowid DESC LIMIT 1")){
            history.setString(1,path.value());history.setLong(2,s.applied().revision().value());
            try(ResultSet row=history.executeQuery()){if(row.next())p.put("mergeParents",row.getString(1));}
        }catch(SQLException e){throw new IOException(e);}
        try(PreparedStatement statement=db.prepareStatement("SELECT payload,status FROM outbox WHERE path=? ORDER BY rowid DESC LIMIT 1")){
            statement.setString(1,path.value());try(ResultSet row=statement.executeQuery()){
                if(row.next()&&!row.getString("status").equals("PENDING")){
                    var old=MetadataWire.decode(row.getBytes("payload"));
                    if(List.of("hash","exists","expected","policyVersion").stream().allMatch(k->Objects.equals(old.get(k),p.get(k))))
                        throw new IOException("Draft already reviewed by coordinator");
                }
            }
        }catch(SQLException e){throw new IOException(e);}
        execute("INSERT INTO outbox VALUES(?,?,?,'PENDING')",p.get("id"),path.value(),MetadataWire.encode(p));return p;
    }
    public synchronized List<Map<String,String>> outbox()throws IOException{
        List<Map<String,String>> out=new ArrayList<>();
        try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT payload FROM outbox WHERE status='PENDING' ORDER BY rowid")){
            while(r.next())out.add(MetadataWire.decode(r.getBytes(1)));
        }catch(SQLException e){throw new IOException(e);}return out;
    }
    public synchronized void outcome(Map<String,String> proposal,Map<String,String> response)throws IOException{
        if(response.get("status").equals("ACCEPTED")){
            SessionHead accepted=SessionHead.from(response);State old=state(accepted.path());
            SessionHead known=accepted.head().revision().value()>old.known().head().revision().value()?accepted:old.known();
            FileHead applied=accepted.head().revision().value()>old.applied().revision().value()?accepted.head():old.applied();
            State updated=new State(known,applied,old.working());save(updated);
            if(updated.status()!=WorkspaceSyncStatus.DIVERGED)execute("DELETE FROM conflicts WHERE path=?",accepted.path().value());
        }
        execute("UPDATE outbox SET status=? WHERE id=?",response.get("status"),proposal.get("id"));
    }
    public synchronized void apply(RelativeProjectPath path)throws IOException{
        State s=state(path);ContentHash actual=working(path);
        if(!Objects.equals(actual,s.applied().contentHash()))throw new IOException("LOCAL_CHANGED: resolve local draft first");
        if(s.known().head().equals(s.applied()))return;
        String journal=applyBytes(path,s.known().head().exists()?read(s.known().head().contentHash()):null,actual);
        finishApply(journal,new State(s.known(),s.known().head(),s.known().head().contentHash()));
    }
    /** Manual resolution keeps current remote as the publication base, then creates a fresh draft. */
    public synchronized void resolve(RelativeProjectPath path,byte[] bytes,ContentHash expectedWorking,FileHead expectedHead)throws IOException{
        State old=state(path);
        if(!old.known().head().equals(expectedHead))throw new IOException("STALE_HEAD: refresh resolution");
        if(!Objects.equals(working(path),expectedWorking))throw new IOException("LOCAL_CHANGED");
        ContentHash hash=bytes==null?null:blobs.store(new ByteArrayInputStream(bytes),bytes.length,hash(bytes)).hash();
        execute("INSERT INTO resolutions VALUES(?,?,?,?)",path.value(),expectedHead.revision().value(),
            (old.applied().exists()?old.applied().contentHash().value():"-")+","+(expectedWorking==null?"-":expectedWorking.value())+","+(expectedHead.exists()?expectedHead.contentHash().value():"-"),hash==null?"":hash.value());
        String journal=applyBytes(path,bytes,expectedWorking);
        finishApply(journal,new State(old.known(),old.known().head(),hash));
    }
    public byte[] read(ContentHash hash)throws IOException{try(InputStream in=blobs.open(hash)){return in.readAllBytes();}}
    public synchronized ContentHash working(RelativeProjectPath path)throws IOException{
        Path file=safe(path);return Files.exists(file,LinkOption.NOFOLLOW_LINKS)?stableSnapshot(file):null;
    }
    public synchronized void recordConflict(RelativeProjectPath path,Map<String,String> fields)throws IOException{
        execute("INSERT OR REPLACE INTO conflicts VALUES(?,?)",path.value(),MetadataWire.encode(fields));
    }
    public synchronized Path keepCopy(RelativeProjectPath path,byte[] bytes)throws IOException{
        ensureQuota(bytes.length);Path folder=stateRoot.resolve("backups");Files.createDirectories(folder);
        String id="kept-"+UUID.randomUUID();Path file=folder.resolve(id+".snapshot");
        Files.write(file,bytes,StandardOpenOption.CREATE_NEW);force(file);
        Files.writeString(folder.resolve(id+".info"),"path="+path.value()+"\nhash="+hash(bytes).value()+"\n");
        return file;
    }
    public synchronized Map<String,String> conflict(RelativeProjectPath path)throws IOException{
        try(PreparedStatement s=db.prepareStatement("SELECT payload FROM conflicts WHERE path=?")){
            s.setString(1,path.value());try(ResultSet r=s.executeQuery()){return r.next()?MetadataWire.decode(r.getBytes(1)):Map.of();}
        }catch(SQLException e){throw new IOException(e);}
    }
    private String applyBytes(RelativeProjectPath path,byte[] bytes,ContentHash expected)throws IOException{
        Path target=safe(path);Files.createDirectories(stateRoot.resolve("backups"));Files.createDirectories(stateRoot.resolve("staging"));
        ensureQuota((bytes==null?0:bytes.length)+(Files.exists(target)?Files.size(target):0));
        String id=UUID.randomUUID().toString();Path backup=stateRoot.resolve("backups/"+id),stage=stateRoot.resolve("staging/"+id);
        if(bytes!=null){Files.write(stage,bytes,StandardOpenOption.CREATE_NEW);force(stage);}
        if(expected!=null){Files.write(backup,read(expected),StandardOpenOption.CREATE_NEW);force(backup);}
        execute("INSERT INTO journals VALUES(?,?,?,?,?,?,'PREPARED')",id,path.value(),expected==null?"":expected.value(),
            bytes==null?"":hash(bytes).value(),backup.toString(),stage.toString());
        if(!Objects.equals(working(path),expected))throw new IOException("LOCAL_CHANGED before apply");
        target=safe(path);
        if(bytes==null)Files.deleteIfExists(target);
        else{
            Files.createDirectories(target.getParent());safe(path);
            try{Files.move(stage,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException e){Files.move(stage,target,StandardCopyOption.REPLACE_EXISTING);}
        }
        if(!Objects.equals(working(path),bytes==null?null:hash(bytes)))throw new IOException("Postimage changed before ledger commit");
        return id;
    }
    private void finishApply(String journal,State state)throws IOException{
        try{
            db.setAutoCommit(false);
            try{
                save(state);
                execute("DELETE FROM conflicts WHERE path=?",state.known().path().value());
                execute("UPDATE journals SET phase='DONE' WHERE id=?",journal);
                db.commit();
            }catch(IOException|SQLException e){db.rollback();throw new IOException("Apply metadata failed; recovery retains backup",e);}
            finally{db.setAutoCommit(true);}
        }catch(SQLException e){throw new IOException(e);}
    }
    private void recover()throws IOException {
        try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT * FROM journals WHERE phase='PREPARED'")){
            List<Map<String,String>> journals=new ArrayList<>();
            while(r.next()){Map<String,String> j=new HashMap<>();for(String k:List.of("id","path","expected","target","backup","stage"))j.put(k,r.getString(k));journals.add(j);}
            for(var j:journals){
                RelativeProjectPath path=new RelativeProjectPath(j.get("path"));ContentHash actual=working(path);
                String value=actual==null?"":actual.value();
                if(value.equals(j.get("target"))){ // move occurred before metadata update: rollback safely to protected bytes.
                    Path target=safe(path),backup=Path.of(j.get("backup"));
                    if(!j.get("expected").isEmpty()&&(!Files.exists(backup)||Files.size(backup)>LocalBlobStore.MAX_BLOB_SIZE
                        ||!hash(Files.readAllBytes(backup)).value().equals(j.get("expected")))){
                        recordConflict(path,Map.of("kind","BACKUP_MISSING_OR_CORRUPT","backup",j.get("backup")));
                        execute("UPDATE journals SET phase='NEEDS_REVIEW' WHERE id=?",j.get("id"));
                        continue;
                    }
                    if(Files.exists(backup))Files.copy(backup,target,StandardCopyOption.REPLACE_EXISTING);
                    else Files.deleteIfExists(target);
                    if(!j.get("target").isEmpty())recordConflict(path,Map.of("kind","RECOVERED_APPLY","candidate",j.get("target")));
                    execute("UPDATE journals SET phase='RECOVERED' WHERE id=?",j.get("id"));
                }else if(value.equals(j.get("expected")))execute("UPDATE journals SET phase='RECOVERED' WHERE id=?",j.get("id"));
                else {
                    recordConflict(path,Map.of("kind","RECOVERY_REVIEW","backup",j.get("backup")));
                    execute("UPDATE journals SET phase='NEEDS_REVIEW' WHERE id=?",j.get("id"));
                }
            }
        }catch(SQLException e){throw new IOException(e);}
    }
    public Path safe(RelativeProjectPath path)throws IOException{
        if(!policy.includes(path))throw new IOException("Path outside shared scope");
        Path target=root.resolve(path.value()).normalize();if(!target.startsWith(root))throw new IOException("Path escapes workspace");
        Path cursor=root;
        for(Path part:root.relativize(target)){
            cursor=cursor.resolve(part);
            if(Files.exists(cursor,LinkOption.NOFOLLOW_LINKS)){
                BasicFileAttributes a=Files.readAttributes(cursor,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if(a.isSymbolicLink()||a.isOther()||!cursor.toRealPath().startsWith(root))throw new IOException("Link/reparse path blocked");
                if(!cursor.equals(target)&&!a.isDirectory())throw new IOException("File-versus-directory collision");
                if(!cursor.equals(target)&&Files.exists(cursor.resolve(".git")))throw new IOException("Nested Git repository blocked");
            }
        }return target;
    }
    public long stateBytes()throws IOException{
        long total=0;
        try(var files=Files.walk(stateRoot)){
            for(Path file:files.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).toList())total=Math.addExact(total,Files.size(file));
        }return total;
    }
    private void ensureQuota(long extra)throws IOException{
        blobs.refreshProjectQuota();
        if(stateBytes()+extra>1024L*1024*1024)throw new IOException("Project state quota exceeded (1 GiB); retain or archive old snapshots");
    }
    private RelativeProjectPath protocol(Path file){return new RelativeProjectPath(root.relativize(file).toString().replace('\\','/'));}
    public static ContentHash hash(byte[] bytes){try{return new ContentHash(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static byte[] encodeState(State s)throws IOException{
        Map<String,String> fields=new LinkedHashMap<>(s.known().fields());fields.put("appliedRevision",Long.toString(s.applied().revision().value()));
        fields.put("appliedExists",Boolean.toString(s.applied().exists()));fields.put("appliedHash",s.applied().exists()?s.applied().contentHash().value():"");
        fields.put("working",s.working()==null?"":s.working().value());return MetadataWire.encode(fields);
    }
    private void save(State s)throws IOException{
        execute("INSERT OR REPLACE INTO states VALUES(?,?)",s.known().path().value(),encodeState(s));
    }
    /** A scan is one durable snapshot; a failure cannot publish a partial ledger. */
    private void saveBatch(List<State> states)throws IOException{
        if(states.isEmpty())return;
        try{
            db.setAutoCommit(false);
            try(var statement=db.prepareStatement("INSERT OR REPLACE INTO states VALUES(?,?)")){
                for(State s:states){statement.setString(1,s.known().path().value());statement.setBytes(2,encodeState(s));statement.addBatch();}
                statement.executeBatch();db.commit();
            }catch(SQLException|IOException|RuntimeException e){db.rollback();throw new IOException("Snapshot metadata write failed; previous ledger retained",e);}
            finally{db.setAutoCommit(true);}
        }catch(SQLException e){throw new IOException("Cannot commit workspace snapshot",e);}
    }
    private static State decodeState(Map<String,String> f){
        boolean live=Boolean.parseBoolean(f.get("appliedExists"));
        return new State(SessionHead.from(f),new FileHead(new FileRevision(Long.parseLong(f.get("appliedRevision"))),live,
            live?new ContentHash(f.get("appliedHash")):null),f.get("working").isEmpty()?null:new ContentHash(f.get("working")));
    }
    private void execute(String sql,Object... args)throws IOException{
        try(PreparedStatement s=db.prepareStatement(sql)){for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);s.executeUpdate();}
        catch(SQLException e){throw new IOException("Workspace metadata write failed",e);}
    }
    private static void force(Path file)throws IOException{try(var channel=java.nio.channels.FileChannel.open(file,StandardOpenOption.WRITE)){channel.force(true);}}
    @Override public synchronized void close()throws IOException{
        try{db.close();}catch(SQLException e){throw new IOException(e);}
        finally{profileLock.release();lockChannel.close();}
    }
}
