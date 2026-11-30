package vn.peercode.runtime;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.eclipse.jgit.api.Git;

/** Actual independent JVMs with separate repositories and persistent identities. */
class ThreeProcessIntegrationTest {
 @TempDir Path temp;
 @Test void threePeersDirectTransferConflictAndCoordinatorRestart()throws Exception{
  Path a=temp.resolve("A"),b=temp.resolve("B"),c=temp.resolve("C");
  try(Git git=Git.init().setDirectory(a.toFile()).call()){
   Files.writeString(a.resolve(".gitattributes"),"* -text\n");git.add().addFilepattern(".gitattributes").call();
   Files.writeString(a.resolve("shared.txt"),"base\n");git.add().addFilepattern("shared.txt").call();
   git.commit().setMessage("baseline").setAuthor("test","test@example.invalid").setCommitter("test","test@example.invalid").call();
  }
  try(Git ignored=Git.cloneRepository().setURI(a.toUri().toString()).setDirectory(b.toFile()).call()){}
  try(Git ignored=Git.cloneRepository().setURI(a.toUri().toString()).setDirectory(c.toFile()).call()){}
  int port;
  try(Child admin=new Child("create",a,"A","--control","0","--discovery","0")){
   port=Integer.parseInt(admin.endpoint.substring(admin.endpoint.lastIndexOf(':')+1));
   try(Child bob=new Child("join",b,"B","--host","127.0.0.1","--control",Integer.toString(port),"--pin",admin.id);
       Child carol=new Child("join",c,"C","--host","127.0.0.1","--control",Integer.toString(port),"--pin",admin.id)){
    admin.command("tick");admin.command("approve "+bob.id);admin.command("approve "+carol.id);admin.command("shared");
    bob.command("tick");carol.command("tick");
    Files.writeString(b.resolve("shared.txt"),"from B\n");bob.command("publish");carol.command("tick");
    assertEquals("base\n",Files.readString(c.resolve("shared.txt")));
    assertTrue(carol.command("status").contains("INCOMING_CHANGE"));
    assertTrue(carol.command("activity").contains("P2P B["));
    carol.command("apply shared.txt");assertEquals("from B\n",Files.readString(c.resolve("shared.txt")));
    Files.writeString(b.resolve("shared.txt"),"B second\n");bob.command("publish");
    Files.writeString(c.resolve("shared.txt"),"C concurrent\n");carol.command("publish");carol.command("tick");
    assertTrue(carol.command("status").contains("DIVERGED"));
    carol.command("keep local shared.txt");carol.command("publish");
    bob.command("tick");assertTrue(bob.command("status").contains("INCOMING_CHANGE"));bob.command("apply shared.txt");
    assertEquals("C concurrent\n",Files.readString(b.resolve("shared.txt")));
    admin.close();
    Files.writeString(b.resolve("shared.txt"),"offline draft\n");
    bob.command("publish");bob.command("tick");assertEquals("offline draft\n",Files.readString(b.resolve("shared.txt")));
    assertTrue(bob.command("status").contains("COORDINATOR_UNREACHABLE"));
    try(Child restarted=new Child("create",a,"A","--control",Integer.toString(port),"--discovery","0")){
     long deadline=System.nanoTime()+20_000_000_000L;String status="";
     while(System.nanoTime()<deadline){
      Thread.sleep(1100);bob.command("tick");carol.command("tick");
      status=carol.command("status");if(status.contains("INCOMING_CHANGE")&&status.contains(" 4"))break;
     }
     assertTrue(status.contains("INCOMING_CHANGE"),status);carol.command("apply shared.txt");
     assertEquals("offline draft\n",Files.readString(c.resolve("shared.txt")));
     assertEquals(admin.id,restarted.id);
     assertTrue(restarted.command("activity").contains("Session"),"Host activity should survive process restart in the local event database");
     assertTrue(bob.command("activity").contains("Publish"),"Peer activity should remain searchable after process restart");
    }
   }
  }
 }
 static final class Child implements AutoCloseable {
  final Process process;final BufferedWriter input;final BlockingQueue<String> lines=new LinkedBlockingQueue<>();
  String id,endpoint;boolean closed;
  Child(String mode,Path project,String name,String... extra)throws Exception{
   String cp=System.getProperty("jdk.module.path","")+java.io.File.pathSeparator+
       System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
   List<String> args=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin","java").toString(),
      "-cp",cp,"vn.peercode.PeerCodeCli",mode,"--project",project.toString(),"--name",name,"--bind","127.0.0.1","--data","0"));
   args.addAll(List.of(extra));process=new ProcessBuilder(args).redirectErrorStream(true).start();
   input=new BufferedWriter(new OutputStreamWriter(process.getOutputStream()));
   Thread.ofVirtual().start(()->{try(var reader=process.inputReader(java.nio.charset.StandardCharsets.UTF_8)){for(String line;(line=reader.readLine())!=null;)lines.add(line);}catch(IOException ignored){}});
   long deadline=System.nanoTime()+20_000_000_000L;StringBuilder log=new StringBuilder();
   while(System.nanoTime()<deadline){
    String line=lines.poll(1,TimeUnit.SECONDS);if(line!=null){log.append(line).append('\n');if(line.startsWith("READY ")){String[] p=line.split(" ");id=p[1];endpoint=p[2];return;}}
    if(!process.isAlive())break;
   }process.destroyForcibly();throw new IOException("Peer did not start: "+log);
  }
  String command(String command)throws Exception{
   input.write(command);input.newLine();input.flush();long deadline=System.nanoTime()+30_000_000_000L;StringBuilder out=new StringBuilder();
   while(System.nanoTime()<deadline){
    String line=lines.poll(1,TimeUnit.SECONDS);if(line==null){if(!process.isAlive())throw new IOException("Peer exited: "+out);continue;}
    out.append(line).append('\n');if(line.startsWith("DONE ")||line.startsWith("ERROR "))return out.toString();
   }throw new IOException("Command timed out: "+command+" "+out);
  }
  public void close()throws Exception{
   if(closed)return;closed=true;
   if(process.isAlive()){input.write("quit\n");input.flush();if(!process.waitFor(10,TimeUnit.SECONDS))process.destroyForcibly();}
  }
 }
}
