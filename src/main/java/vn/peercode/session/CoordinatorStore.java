package vn.peercode.session;

import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import vn.peercode.domain.model.*;
import vn.peercode.workspace.*;
import vn.peercode.storage.LocalBlobStore;

/** Serial durable authority. One transaction commits CAS, head, event and immutable proposal outcome. */
public final class CoordinatorStore implements AutoCloseable {
    private final Connection db;
    private final ProjectFilePolicy scope;
    private final Map<String,Long> heartbeats = new HashMap<>();
    public CoordinatorStore(Path state, ProjectFilePolicy scope) throws IOException {
        this.scope = scope;
        try {
            Files.createDirectories(state);
            db = DriverManager.getConnection("jdbc:sqlite:" + state.resolve("coordinator.db").toAbsolutePath());
            try (Statement s = db.createStatement()) {
                s.execute("PRAGMA journal_mode=WAL"); s.execute("PRAGMA synchronous=FULL"); s.execute("PRAGMA busy_timeout=5000");
                s.execute("CREATE TABLE IF NOT EXISTS config(k TEXT PRIMARY KEY,v TEXT NOT NULL)");
                s.execute("CREATE TABLE IF NOT EXISTS members(id TEXT PRIMARY KEY,name TEXT,host TEXT,port INTEGER,role TEXT,approved INTEGER,revoked INTEGER)");
                s.execute("CREATE TABLE IF NOT EXISTS heads(path TEXT PRIMARY KEY,revision INTEGER,live INTEGER,hash TEXT,size INTEGER,author TEXT)");
                s.execute("CREATE TABLE IF NOT EXISTS proposals(id TEXT PRIMARY KEY,author TEXT,payload BLOB,outcome BLOB)");
                s.execute("CREATE TABLE IF NOT EXISTS events(seq INTEGER PRIMARY KEY AUTOINCREMENT,kind TEXT,payload BLOB)");
                s.execute("CREATE TABLE IF NOT EXISTS holders(hash TEXT,peer TEXT,PRIMARY KEY(hash,peer))");
                s.execute("CREATE TABLE IF NOT EXISTS policy(prefix TEXT PRIMARY KEY,owners TEXT,shared INTEGER)");
                s.execute("CREATE TABLE IF NOT EXISTS revisions(path TEXT,revision INTEGER,live INTEGER,hash TEXT,size INTEGER,author TEXT,PRIMARY KEY(path,revision))");
                s.execute("INSERT OR IGNORE INTO revisions SELECT * FROM heads");
                s.execute("CREATE TABLE IF NOT EXISTS member_status(id TEXT PRIMARY KEY,seq INTEGER,ready INTEGER)");
                s.execute("CREATE TABLE IF NOT EXISTS endpoint_versions(id TEXT PRIMARY KEY,generation INTEGER)");
            }
        } catch (SQLException e) { throw new IOException("Cannot open coordinator state",e); }
    }
    public synchronized void initialize(String name, String baseCommit, BaselineManifest baseline,
            String admin, String host, int port) throws IOException {
        transaction(() -> {
            if (config("session") != null) return Map.of();
            setConfig("session",UUID.randomUUID().toString()); setConfig("name",name);
            setConfig("base",baseCommit); setConfig("baseline",baseline.digest().value()); setConfig("policyVersion","0");
            setConfig("scope",scope.fingerprint());
            update("INSERT INTO members VALUES(?,?,?,?,?,1,0)",admin,name,host,port,"ADMIN");
            update("INSERT INTO policy VALUES('',?,0)",admin);
            for (ManifestEntry entry : baseline.entries()) {
                update("INSERT INTO heads VALUES(?,0,1,?,?,?)",entry.path().value(),entry.contentHash().value(),entry.size(),admin);
                update("INSERT INTO revisions VALUES(?,0,1,?,?,?)",entry.path().value(),entry.contentHash().value(),entry.size(),admin);
                update("INSERT OR IGNORE INTO holders VALUES(?,?)",entry.contentHash().value(),admin);
            }
            return Map.of();
        });
    }
    public synchronized Map<String,String> handle(String identity, String remoteHost, Map<String,String> request) throws IOException {
        try {
            String action = MetadataWire.required(request,"action");
            if (action.equals("INFO")) return info();
            if (action.equals("JOIN")) return join(identity,remoteHost,request);
            if (!active(identity)) return Map.of("status","UNAUTHORIZED");
            heartbeats.put(identity,System.nanoTime());
            return switch(action) {
                case "HEARTBEAT" -> heartbeat(identity,remoteHost,request);
                case "MEMBERS" -> members();
                case "HEADS" -> headsPage(Integer.parseInt(request.getOrDefault("offset","0")));
                case "HEAD" -> headReply(request);
                case "EVENTS" -> events(Long.parseLong(request.getOrDefault("after","0")));
                case "PROPOSE" -> propose(identity,request);
                case "APPROVE" -> approve(identity,request);
                case "POLICY" -> policies();
                case "SET_POLICY" -> setPolicy(identity,request);
                case "REVOKE" -> revoke(identity,request);
                case "HAVE" -> have(identity,request);
                case "HAVE_BATCH" -> haveBatch(identity,request);
                case "ACCESS" -> access(request);
                case "CAN_WRITE" -> Map.of("status",canPublish(identity,new RelativeProjectPath(MetadataWire.required(request,"path")).value())?"OK":"OWNERSHIP_DENIED");
                case "WORKSPACE_STATUS" -> reportStatus(identity,request);
                case "LEAVE" -> Map.of("status","OK");
                default -> Map.of("status","INVALID_ACTION");
            };
        } catch (SQLException | IllegalArgumentException e) { throw new IOException("Invalid session operation",e); }
    }
    public synchronized boolean isActive(String identity) {
        try { return active(identity); } catch(SQLException e) { return false; }
    }
    public synchronized boolean mayEnroll(String id){try{var m=member(id);return m==null||!"1".equals(m.get("revoked"));}catch(SQLException e){return false;}}
    public synchronized void enableOpenOnboarding(String url)throws IOException{
        transaction(()->{
            if(config("joinMode")==null){
                setConfig("joinMode","OPEN");setConfig("repositoryUrl",url);
                update("UPDATE policy SET shared=1 WHERE prefix=''");
                setConfig("policyVersion",Long.toString(Long.parseLong(config("policyVersion"))+1));
                event("POLICY",Map.of("version",config("policyVersion")));
            }return Map.of();
        });
    }
    public synchronized Map<String,String> baselinePage(int offset)throws IOException{
        if(offset<0)throw new IOException("Invalid offset");
        try{
            Map<String,String> result=new LinkedHashMap<>();int i=0;
            try(var s=db.prepareStatement("SELECT * FROM revisions WHERE revision=0 AND live=1 ORDER BY path LIMIT 128 OFFSET ?")){
                s.setInt(1,offset);try(var rows=s.executeQuery()){while(rows.next()){String prefix="b"+i+++".";readHead(rows).fields().forEach((k,v)->result.put(prefix+k,v));}}
            }
            result.put("count",Integer.toString(i));result.put("total",Long.toString(scalarLong("SELECT COUNT(*) FROM revisions WHERE revision=0 AND live=1")));
            result.put("status","OK");return result;
        }catch(SQLException e){throw new IOException(e);}
    }
    public synchronized boolean matchesSession(String session) {
        try { return Objects.equals(config("session"),session); } catch(SQLException e) { return false; }
    }
    private Map<String,String> info() throws SQLException {
        Map<String,String> out = new LinkedHashMap<>();
        for (String key : List.of("session","name","base","baseline","policyVersion","scope")) out.put(key,config(key));
        out.put("seq",Long.toString(sequence())); out.put("status","OK");
        out.put("joinMode",Objects.toString(config("joinMode"),"MANUAL"));
        out.put("repositoryUrl",Objects.toString(config("repositoryUrl"),""));
        return out;
    }
    private Map<String,String> heartbeat(String id,String host,Map<String,String> request)throws IOException,SQLException{
        if(request.containsKey("port"))return transaction(()->{
            int port=Integer.parseInt(request.get("port"));long generation=Long.parseLong(request.getOrDefault("generation","0"));
            if(port<1||port>65535)return Map.of("status","INVALID_MEMBER");
            long previous=scalarLong("SELECT COALESCE(MAX(generation),0) FROM endpoint_versions WHERE id=?",id);
            if(generation<previous)return Map.of("status","STALE_ENDPOINT");
            if(scalarLong("SELECT COUNT(*) FROM members WHERE id=? AND host=? AND port=?",id,host,port)==0){
                update("UPDATE members SET host=?,port=? WHERE id=?",host,port,id);event("MEMBER",Map.of("peer",id,"kind","ENDPOINT"));
            }
            update("INSERT INTO endpoint_versions VALUES(?,?) ON CONFLICT(id) DO UPDATE SET generation=excluded.generation",id,generation);
            return info();
        });
        return info();
    }
    private Map<String,String> join(String id,String host,Map<String,String> r) throws IOException {
        return transaction(() -> {
            if (!Objects.equals(config("base"),r.get("base"))) return Map.of("status","BASE_MISMATCH");
            if (!Objects.equals(config("baseline"),r.get("baseline"))) return Map.of("status","MANIFEST_MISMATCH");
            if (!Objects.equals(config("scope"),MetadataWire.required(r,"scope"))) return Map.of("status","SCOPE_MISMATCH");
            String name = r.getOrDefault("name","Peer");
            int port = Integer.parseInt(MetadataWire.required(r,"port"));
            if (port < 1 || port > 65535 || name.length() > 80) return Map.of("status","INVALID_MEMBER");
            if (scalarLong("SELECT COUNT(*) FROM members") >= 32 && member(id) == null) return Map.of("status","SESSION_FULL");
            Map<String,String> old = member(id);
            if (old != null && old.get("revoked").equals("1")) return Map.of("status","MEMBER_REVOKED");
            update("INSERT INTO members VALUES(?,?,?,?,?,0,0) ON CONFLICT(id) DO UPDATE SET name=excluded.name,host=excluded.host,port=excluded.port",id,name,host,port,"DEVELOPER");
            if("OPEN".equals(config("joinMode")))update("UPDATE members SET approved=1 WHERE id=?",id);
            return Map.of("status",active(id) ? "APPROVED" : "PENDING");
        });
    }
    private Map<String,String> approve(String admin, Map<String,String> r) throws IOException {
        return transaction(() -> {
            if (!role(admin).equals("ADMIN")) return Map.of("status","UNAUTHORIZED");
            String role = r.getOrDefault("role","DEVELOPER");
            if (!List.of("ADMIN","DEVELOPER","OBSERVER").contains(role)) return Map.of("status","INVALID_ROLE");
            String target = MetadataWire.required(r,"peer");
            if (member(target) == null) return Map.of("status","NOT_FOUND");
            update("UPDATE members SET approved=1,revoked=0,role=? WHERE id=?",role,target);
            event("MEMBER",Map.of("peer",target,"role",role)); return Map.of("status","OK");
        });
    }
    private Map<String,String> revoke(String admin,Map<String,String> r) throws IOException {
        return transaction(() -> {
            if (!role(admin).equals("ADMIN") || admin.equals(r.get("peer"))) return Map.of("status","UNAUTHORIZED");
            update("UPDATE members SET revoked=1 WHERE id=?",MetadataWire.required(r,"peer"));
            event("MEMBER",Map.of("peer",r.get("peer"),"role","REVOKED")); return Map.of("status","OK");
        });
    }
    private Map<String,String> setPolicy(String admin,Map<String,String> r) throws IOException {
        return transaction(() -> {
            if (!role(admin).equals("ADMIN")) return Map.of("status","UNAUTHORIZED");
            if (!Objects.equals(config("policyVersion"),r.get("version"))) return Map.of("status","POLICY_STALE");
            String prefix = r.getOrDefault("prefix","");
            if (!prefix.isEmpty()) new RelativeProjectPath(prefix);
            String owners = r.getOrDefault("owners","");
            for (String owner : owners.split(",")) if (!owner.isEmpty() && !active(owner)) return Map.of("status","INVALID_OWNER");
            update("INSERT INTO policy VALUES(?,?,?) ON CONFLICT(prefix) DO UPDATE SET owners=excluded.owners,shared=excluded.shared",
                prefix,owners,Boolean.parseBoolean(r.getOrDefault("shared","false")) ? 1 : 0);
            setConfig("policyVersion",Long.toString(Long.parseLong(config("policyVersion"))+1));
            event("POLICY",Map.of("version",config("policyVersion"))); return Map.of("status","OK");
        });
    }
    private boolean canPublish(String peer,String path) throws SQLException {
        if (role(peer).equals("OBSERVER")) return false;
        try (Statement s = db.createStatement(); ResultSet rows = s.executeQuery("SELECT * FROM policy ORDER BY length(prefix) DESC")) {
            while(rows.next()) {
                String prefix = rows.getString("prefix");
                if (prefix.isEmpty() || path.equals(prefix) || path.startsWith(prefix+"/")) {
                    return rows.getInt("shared")==1 || Arrays.asList(rows.getString("owners").split(",")).contains(peer);
                }
            }
        }
        return false;
    }
    private Map<String,String> propose(String author,Map<String,String> r) throws IOException {
        return transaction(() -> {
            String id = MetadataWire.required(r,"id"); UUID.fromString(id);
            byte[] payload = MetadataWire.encode(r);
            try (PreparedStatement s = db.prepareStatement("SELECT author,payload,outcome FROM proposals WHERE id=?")) {
                s.setString(1,id);
                try(ResultSet row=s.executeQuery()) {
                    if(row.next()) {
                        if(!author.equals(row.getString(1)) || !Arrays.equals(payload,row.getBytes(2))) return Map.of("status","PROPOSAL_ID_REUSED");
                        return MetadataWire.decode(row.getBytes(3));
                    }
                }
            }
            RelativeProjectPath path = new RelativeProjectPath(MetadataWire.required(r,"path"));
            SessionHead current = head(path.value());
            String denial = null;
            boolean live = Boolean.parseBoolean(MetadataWire.required(r,"exists"));
            String hash = live ? new ContentHash(MetadataWire.required(r,"hash")).value() : "";
            long size = Long.parseLong(MetadataWire.required(r,"size"));
            if (size<0 || size>LocalBlobStore.MAX_BLOB_SIZE || (!live && size!=0)) denial="TOO_LARGE";
            else if(!scope.includes(path)) denial="INVALID_PATH";
            else if(!Objects.equals(config("policyVersion"),r.get("policyVersion"))) denial="POLICY_STALE";
            else if(!canPublish(author,path.value())) denial="OWNERSHIP_DENIED";
            else if(current.head().revision().value()!=Long.parseLong(MetadataWire.required(r,"expected"))
                || current.head().exists()!=Boolean.parseBoolean(MetadataWire.required(r,"baseExists"))
                || !Objects.equals(current.head().exists() ? current.head().contentHash().value() : "",r.get("baseHash"))) denial="STALE_HEAD";
            else if(caseCollision(path.value())) denial="CASE_COLLISION";
            else if(!current.head().exists() && live && scalarLong("SELECT COUNT(*) FROM heads")>=10000) denial="QUOTA_EXCEEDED";
            Map<String,String> result = new LinkedHashMap<>(current.fields());
            if(denial==null) {
                long revision=current.head().revision().value()+1;
                update("INSERT INTO heads VALUES(?,?,?,?,?,?) ON CONFLICT(path) DO UPDATE SET revision=excluded.revision,live=excluded.live,hash=excluded.hash,size=excluded.size,author=excluded.author",
                    path.value(),revision,live?1:0,hash,size,author);
                update("INSERT INTO revisions VALUES(?,?,?,?,?,?)",path.value(),revision,live?1:0,hash,size,author);
                result=new LinkedHashMap<>(head(path.value()).fields()); result.put("status","ACCEPTED");
                event("HEAD",result); result.put("seq",Long.toString(sequence()));
                if(live) update("INSERT OR IGNORE INTO holders VALUES(?,?)",hash,author);
            } else result.put("status",denial);
            update("INSERT INTO proposals VALUES(?,?,?,?)",id,author,payload,MetadataWire.encode(result));
            return result;
        });
    }
    private boolean caseCollision(String path) throws SQLException {
        try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT path FROM heads")) {
            while(r.next()){String existing=r.getString(1);if(existing.equalsIgnoreCase(path)&&!existing.equals(path))return true;}
            return false;
        }
    }
    private Map<String,String> have(String id,Map<String,String> r) throws IOException {
        return transaction(() -> {
            String hash=new ContentHash(MetadataWire.required(r,"hash")).value();
            if(scalarLong("SELECT COUNT(*) FROM revisions WHERE hash=?",hash)==0) return Map.of("status","NOT_FOUND");
            update("INSERT OR IGNORE INTO holders VALUES(?,?)",hash,id); return Map.of("status","OK");
        });
    }
    private Map<String,String> haveBatch(String id,Map<String,String> r) throws IOException {
        return transaction(() -> {
            int count=Integer.parseInt(r.getOrDefault("count","0"));
            if(count<0||count>128)return Map.of("status","INVALID_FRAME");
            for(int i=0;i<count;i++){
                String hash=new ContentHash(MetadataWire.required(r,"h"+i)).value();
                if(scalarLong("SELECT COUNT(*) FROM revisions WHERE hash=?",hash)>0)update("INSERT OR IGNORE INTO holders VALUES(?,?)",hash,id);
            }
            return Map.of("status","OK");
        });
    }
    private Map<String,String> access(Map<String,String> r) throws SQLException,IOException {
        String peer=MetadataWire.required(r,"peer"),hash=new ContentHash(MetadataWire.required(r,"hash")).value();
        if(!active(peer) || scalarLong("SELECT COUNT(*) FROM revisions WHERE hash=?",hash)==0) return Map.of("status","DENIED");
        return Map.of("status","OK");
    }
    private Map<String,String> members() throws SQLException {
        Map<String,String> out=new LinkedHashMap<>();int i=0;
        try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT * FROM members ORDER BY id")) {
            while(r.next()) {
                String p="m"+i+++".";
                for(String key:List.of("id","name","host","port","role","approved","revoked"))out.put(p+key,r.getString(key));
                long elapsed=System.nanoTime()-heartbeats.getOrDefault(r.getString("id"),0L);
                out.put(p+"presence",elapsed<6_000_000_000L?"ACTIVE":elapsed<10_000_000_000L?"SUSPECT":"OFFLINE");
                out.put(p+"ready",Boolean.toString(elapsed<6_000_000_000L&&scalarLong("SELECT COUNT(*) FROM member_status WHERE id=? AND seq=? AND ready=1",r.getString("id"),sequence())>0));
            }
        }
        out.put("count",Integer.toString(i));out.put("status","OK"); return out;
    }
    private Map<String,String> headReply(Map<String,String> request)throws SQLException,IOException{
        Map<String,String> result=new LinkedHashMap<>(head(new RelativeProjectPath(MetadataWire.required(request,"path")).value()).fields());
        result.put("status","OK");return result;
    }
    private Map<String,String> reportStatus(String identity,Map<String,String> request)throws IOException{
        return transaction(()->{
            update("INSERT INTO member_status VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET seq=excluded.seq,ready=excluded.ready",
                identity,Long.parseLong(MetadataWire.required(request,"seq")),Boolean.parseBoolean(request.getOrDefault("ready","false"))?1:0);
            return Map.of("status","OK");
        });
    }
    private Map<String,String> policies() throws SQLException {
        Map<String,String> out=new LinkedHashMap<>();int i=0;
        try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT * FROM policy ORDER BY prefix")) {
            while(r.next()){String p="p"+i+++".";for(String k:List.of("prefix","owners","shared"))out.put(p+k,r.getString(k));}
        }
        out.put("count",Integer.toString(i));out.put("version",config("policyVersion"));out.put("status","OK");return out;
    }
    private Map<String,String> headsPage(int offset) throws SQLException {
        if(offset<0)throw new IllegalArgumentException("Negative offset");
        Map<String,String> out=new LinkedHashMap<>();int i=0;
        try(PreparedStatement s=db.prepareStatement("SELECT * FROM heads ORDER BY path LIMIT 128 OFFSET ?")) {
            s.setInt(1,offset);try(ResultSet r=s.executeQuery()) {
                while(r.next()){String p="h"+i+++".";readHead(r).fields().forEach((k,v)->out.put(p+k,v));}
            }
        }
        out.put("count",Integer.toString(i));out.put("seq",Long.toString(sequence()));
        out.put("total",Long.toString(scalarLong("SELECT COUNT(*) FROM heads")));out.put("status","OK");return out;
    }
    private Map<String,String> events(long after) throws SQLException,IOException {
        Map<String,String> out=new LinkedHashMap<>();int i=0;
        try(PreparedStatement s=db.prepareStatement("SELECT * FROM events WHERE seq>? ORDER BY seq LIMIT 64")) {
            s.setLong(1,after);try(ResultSet r=s.executeQuery()){
                while(r.next()){String p="e"+i+++".";out.put(p+"seq",r.getString("seq"));out.put(p+"kind",r.getString("kind"));
                    MetadataWire.decode(r.getBytes("payload")).forEach((k,v)->out.put(p+k,v));}
            }
        }
        out.put("count",Integer.toString(i));out.put("status","OK");return out;
    }
    private SessionHead head(String path) throws SQLException {
        try(PreparedStatement s=db.prepareStatement("SELECT * FROM heads WHERE path=?")) {
            s.setString(1,path);try(ResultSet r=s.executeQuery()) {
                if(r.next())return readHead(r);
                return new SessionHead(new RelativeProjectPath(path),new FileHead(new FileRevision(0),false,null),0,"");
            }
        }
    }
    private static SessionHead readHead(ResultSet r) throws SQLException {
        boolean live=r.getInt("live")==1;
        return new SessionHead(new RelativeProjectPath(r.getString("path")),new FileHead(new FileRevision(r.getLong("revision")),live,
            live?new ContentHash(r.getString("hash")):null),r.getLong("size"),r.getString("author"));
    }
    private Map<String,String> member(String id) throws SQLException {
        try(PreparedStatement s=db.prepareStatement("SELECT * FROM members WHERE id=?")) {
            s.setString(1,id);try(ResultSet r=s.executeQuery()) {
                if(!r.next())return null;Map<String,String> out=new HashMap<>();
                for(String k:List.of("role","approved","revoked"))out.put(k,r.getString(k));return out;
            }
        }
    }
    private boolean active(String id) throws SQLException {Map<String,String> m=member(id);return m!=null&&m.get("approved").equals("1")&&m.get("revoked").equals("0");}
    private String role(String id) throws SQLException {Map<String,String> m=member(id);return m==null?"OBSERVER":m.get("role");}
    private String config(String key) throws SQLException {
        try(PreparedStatement s=db.prepareStatement("SELECT v FROM config WHERE k=?")){s.setString(1,key);try(ResultSet r=s.executeQuery()){return r.next()?r.getString(1):null;}}
    }
    private void setConfig(String k,String v) throws SQLException {update("INSERT OR REPLACE INTO config VALUES(?,?)",k,v);}
    private long sequence() throws SQLException {return scalarLong("SELECT COALESCE(MAX(seq),0) FROM events");}
    private void event(String kind,Map<String,String> payload) throws SQLException,IOException {update("INSERT INTO events(kind,payload) VALUES(?,?)",kind,MetadataWire.encode(payload));}
    private long scalarLong(String sql,Object...args) throws SQLException {
        try(PreparedStatement s=db.prepareStatement(sql)){bind(s,args);try(ResultSet r=s.executeQuery()){return r.next()?r.getLong(1):0;}}
    }
    private void update(String sql,Object...args) throws SQLException {try(PreparedStatement s=db.prepareStatement(sql)){bind(s,args);s.executeUpdate();}}
    private static void bind(PreparedStatement s,Object[] args) throws SQLException {for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);}
    @FunctionalInterface private interface Work {Map<String,String> run() throws SQLException,IOException;}
    private Map<String,String> transaction(Work work) throws IOException {
        try {db.setAutoCommit(false);try {Map<String,String> result=work.run();db.commit();return result;}
            catch(Exception e){db.rollback();if(e instanceof IOException io)throw io;throw new IOException("Coordinator transaction failed",e);}
            finally{db.setAutoCommit(true);}
        }catch(SQLException e){throw new IOException("Coordinator transaction failed",e);}
    }
    @Override public synchronized void close() throws IOException {try{db.close();}catch(SQLException e){throw new IOException(e);}}
}
