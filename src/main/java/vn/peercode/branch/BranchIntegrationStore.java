package vn.peercode.branch;
import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import vn.peercode.session.MetadataWire;
import vn.peercode.integration.IntegrationRun;

/** Durable branch registry separate from legacy file revision/CAS storage. */
public final class BranchIntegrationStore implements AutoCloseable {
 public record Source(BranchCheckpoint checkpoint,String host,int port,int controlPort,long seen,boolean selected){
  public Source(BranchCheckpoint checkpoint,String host,int port,long seen,boolean selected){
   this(checkpoint,host,port,0,seen,selected);
  }
  public boolean active(){return System.currentTimeMillis()-seen<15000;}
  public String key(){return checkpoint.sourceKey();}
  public String toString(){return (selected?"✓ ":"○ ")+checkpoint.name()+" · "+checkpoint.branch()+" · "+checkpoint.head().substring(0,8)+
   " · "+checkpoint.coverage()+" · "+(active()?"Online":"Offline");}
 }
 private final Connection db;
 public BranchIntegrationStore(Path file)throws IOException {
  try{Files.createDirectories(file.getParent());db=DriverManager.getConnection("jdbc:sqlite:"+file);
   try(var s=db.createStatement()){s.execute("PRAGMA journal_mode=WAL");s.execute("PRAGMA busy_timeout=5000");
    s.execute("CREATE TABLE IF NOT EXISTS sources (id TEXT PRIMARY KEY,payload BLOB NOT NULL,host TEXT NOT NULL,port INTEGER NOT NULL,control_port INTEGER NOT NULL DEFAULT 0,seen INTEGER NOT NULL,selected INTEGER NOT NULL DEFAULT 1)");
    boolean hasControlPort=false;
    try(var cols=s.executeQuery("PRAGMA table_info(sources)")){while(cols.next())if("control_port".equals(cols.getString("name"))){hasControlPort=true;break;}}
    if(!hasControlPort)s.execute("ALTER TABLE sources ADD COLUMN control_port INTEGER NOT NULL DEFAULT 0");
    s.execute("CREATE TABLE IF NOT EXISTS session_meta (k TEXT PRIMARY KEY,v TEXT NOT NULL)");
    s.execute("CREATE TABLE IF NOT EXISTS integration_runs (id TEXT PRIMARY KEY,generation INTEGER NOT NULL,created INTEGER NOT NULL,status TEXT NOT NULL,payload BLOB NOT NULL)");
    s.execute("CREATE INDEX IF NOT EXISTS integration_runs_generation ON integration_runs(generation DESC)");
   }
  }catch(SQLException e){throw new IOException(e);}
 }
 public synchronized void register(String authenticated,BranchCheckpoint c,String host,int port)throws IOException {
  register(authenticated,c,host,port,0);
 }
 public synchronized void register(String authenticated,BranchCheckpoint c,String host,int port,int controlPort)throws IOException {
  if(!authenticated.equals(c.owner())||port<1||port>65535||controlPort<0||controlPort>65535)throw new IOException("Checkpoint identity/port mismatch");
  var all=sources();var previous=all.stream().filter(s->s.key().equals(c.sourceKey())).findFirst();
  if(previous.isEmpty()&&all.size()>=8)throw new IOException("Phiên giới hạn 8 nguồn");
  if(previous.isPresent()){
   var old=previous.get().checkpoint();
   if(c.generation()<old.generation())throw new IOException("STALE_GENERATION");
   if(c.generation()==old.generation()&&!Arrays.equals(c.encode(),old.encode()))throw new IOException("Checkpoint generation payload changed");
  }
  try(var s=db.prepareStatement("INSERT INTO sources(id,payload,host,port,control_port,seen) VALUES(?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET payload=excluded.payload,host=excluded.host,port=excluded.port,control_port=CASE WHEN excluded.control_port>0 THEN excluded.control_port ELSE sources.control_port END,seen=excluded.seen")){
   s.setString(1,c.sourceKey());s.setBytes(2,c.encode());s.setString(3,host);s.setInt(4,port);s.setInt(5,controlPort);s.setLong(6,System.currentTimeMillis());s.executeUpdate();
  }catch(SQLException e){throw new IOException(e);}
 }
 public synchronized void seedSources(List<Source> initial)throws IOException {
  if(initial==null||initial.isEmpty())return;
  var existing=new HashMap<String,Source>();
  for(var s:sources())existing.put(s.key(),s);
  for(var src:initial){
   var cur=existing.get(src.key());
   if(cur!=null&&cur.checkpoint().generation()>src.checkpoint().generation())continue;
   if(cur==null&&existing.size()>=8)continue;
   try(var s=db.prepareStatement("INSERT INTO sources(id,payload,host,port,control_port,seen,selected) VALUES(?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET payload=excluded.payload,host=excluded.host,port=excluded.port,control_port=CASE WHEN excluded.control_port>0 THEN excluded.control_port ELSE sources.control_port END,seen=MAX(sources.seen,excluded.seen),selected=excluded.selected")){
    s.setString(1,src.key());s.setBytes(2,src.checkpoint().encode());s.setString(3,src.host());s.setInt(4,src.port());
    s.setInt(5,src.controlPort());s.setLong(6,src.seen());s.setInt(7,src.selected()?1:0);s.executeUpdate();
    existing.put(src.key(),src);
   }catch(SQLException e){throw new IOException(e);}
  }
 }
 public synchronized String meta(String key,String fallback)throws IOException {
  try(var s=db.prepareStatement("SELECT v FROM session_meta WHERE k=?")){
   s.setString(1,key);try(var r=s.executeQuery()){return r.next()?r.getString(1):fallback;}
  }catch(SQLException e){throw new IOException(e);}
 }
 public synchronized void putMeta(String key,String value)throws IOException {
  try(var s=db.prepareStatement("INSERT INTO session_meta(k,v) VALUES(?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v")){
   s.setString(1,key);s.setString(2,value);s.executeUpdate();
  }catch(SQLException e){throw new IOException(e);}
 }
 public synchronized List<Source> sources()throws IOException {
  var rows=new ArrayList<Source>();
  try(var s=db.createStatement();var r=s.executeQuery("SELECT * FROM sources ORDER BY id")){
   while(r.next())rows.add(new Source(BranchCheckpoint.from(MetadataWire.decode(r.getBytes("payload"))),r.getString("host"),r.getInt("port"),r.getInt("control_port"),r.getLong("seen"),r.getInt("selected")==1));
  }catch(SQLException e){throw new IOException(e);}return List.copyOf(rows);
 }
 public synchronized void select(String key,boolean value)throws IOException {
  try(var s=db.prepareStatement("UPDATE sources SET selected=? WHERE id=?")){s.setInt(1,value?1:0);s.setString(2,key);s.executeUpdate();}
  catch(SQLException e){throw new IOException(e);}
 }
 public synchronized void suspend(String key)throws IOException {
  try(var s=db.prepareStatement("UPDATE sources SET seen=0 WHERE id=?")){s.setString(1,key);s.executeUpdate();}
  catch(SQLException e){throw new IOException(e);}
 }
 public synchronized void saveRun(IntegrationRun run)throws IOException {
  byte[] payload=MetadataWire.encode(run.fields());
  try(var s=db.prepareStatement("INSERT INTO integration_runs(id,generation,created,status,payload) VALUES(?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET generation=excluded.generation,created=excluded.created,status=excluded.status,payload=excluded.payload")){
   s.setString(1,run.id());s.setLong(2,run.generation());s.setLong(3,run.created());s.setString(4,run.status());s.setBytes(5,payload);s.executeUpdate();
  }catch(SQLException e){throw new IOException("Could not persist integration history",e);}
  try(var s=db.prepareStatement("DELETE FROM integration_runs WHERE created<? OR id NOT IN (SELECT id FROM integration_runs ORDER BY generation DESC,created DESC LIMIT 500)")){
   s.setLong(1,System.currentTimeMillis()-java.time.Duration.ofDays(90).toMillis());s.executeUpdate();
  }catch(SQLException e){throw new IOException("Could not prune integration history",e);}
 }
 public synchronized List<IntegrationRun> runs(int limit)throws IOException {
  int bounded=Math.max(1,Math.min(limit,100));var result=new ArrayList<IntegrationRun>();
  try(var s=db.prepareStatement("SELECT id,payload FROM integration_runs ORDER BY generation DESC,created DESC LIMIT ?")){
   s.setInt(1,bounded);try(var rows=s.executeQuery()){
    while(rows.next()){
     var run=IntegrationRun.from(MetadataWire.decode(rows.getBytes("payload")));
     if(!run.id().equals(rows.getString("id")))throw new IOException("Integration history ID mismatch");result.add(run);
    }
   }
  }catch(SQLException e){throw new IOException("Could not read integration history",e);}
  return List.copyOf(result);
 }
 public synchronized Optional<IntegrationRun> run(String id)throws IOException {
  try(var s=db.prepareStatement("SELECT payload FROM integration_runs WHERE id=?")){
   s.setString(1,id);try(var row=s.executeQuery()){
    if(!row.next())return Optional.empty();var run=IntegrationRun.from(MetadataWire.decode(row.getBytes(1)));
    if(!run.id().equals(id))throw new IOException("Integration history ID mismatch");return Optional.of(run);
   }
  }catch(SQLException e){throw new IOException("Could not read integration history",e);}
 }
 public synchronized void close()throws IOException {try{db.close();}catch(SQLException e){throw new IOException(e);}}
}

