package vn.peercode.runtime;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
class AutomaticLanIntegrationTest{
 @TempDir Path temp;
 @Test void threeIndependentProcessesDiscoverAndBootstrapEmptyFolders()throws Exception{
  Path a=temp.resolve("A"),b=temp.resolve("B"),c=temp.resolve("C");
  String url="https://github.com/peercode-tests/demo-"+temp.getFileName()+".git";
  try(var git=Git.init().setDirectory(a.toFile()).call()){
   Files.writeString(a.resolve(".gitattributes"),"* -text\n");Files.writeString(a.resolve("shared.txt"),"base\n");
   git.add().addFilepattern(".").call();git.commit().setMessage("base").setAuthor("test","a@example.invalid").setCommitter("test","a@example.invalid").call();
   var config=git.getRepository().getConfig();config.setString("remote","origin","url",url);config.save();
  }
  try(var head=new ThreeProcessIntegrationTest.Child("auto-create",a,"A","--url",url);
      var bob=new ThreeProcessIntegrationTest.Child("auto-join",b,"B","--url",url);
      var carol=new ThreeProcessIntegrationTest.Child("auto-join",c,"C","--url",url)){
   assertTrue(Files.isDirectory(b.resolve(".git")));assertTrue(Files.isDirectory(c.resolve(".git")));
   assertEquals("base\n",Files.readString(c.resolve("shared.txt")));
   assertTrue(bob.command("status").contains("ACTIVE"));
   head.command("tick");bob.command("tick");carol.command("tick");
   Files.writeString(b.resolve("shared.txt"),"automatic B\n");bob.command("publish");
   long deadline=System.nanoTime()+10_000_000_000L;String status="";
   while(System.nanoTime()<deadline){carol.command("tick");status=carol.command("status");if(status.contains("INCOMING_CHANGE")&&carol.command("activity").contains("P2P B["))break;Thread.sleep(200);}
   assertTrue(status.contains("INCOMING_CHANGE"),status);assertEquals("base\n",Files.readString(c.resolve("shared.txt")));
   assertTrue(carol.command("apply shared.txt").contains("DONE apply"));assertEquals("automatic B\n",Files.readString(c.resolve("shared.txt")));
   assertTrue(carol.command("activity").contains("P2P B["));
   String oldEndpoint=head.endpoint;head.close();
   Files.writeString(b.resolve("shared.txt"),"offline automatic draft\n");bob.command("publish");bob.command("tick");
   assertTrue(bob.command("status").contains("COORDINATOR_UNREACHABLE"));
   try(var restarted=new ThreeProcessIntegrationTest.Child("auto-create",a,"A","--url",url)){
    assertEquals(head.id,restarted.id);assertNotEquals(oldEndpoint,restarted.endpoint);
    long reconnect=System.nanoTime()+25_000_000_000L;String recovered="";
    while(System.nanoTime()<reconnect){bob.command("tick");carol.command("tick");recovered=carol.command("status");
     if(recovered.contains("INCOMING_CHANGE")&&carol.command("activity").contains("Rediscovered head"))break;Thread.sleep(300);
    }
    assertTrue(bob.command("activity").contains("Rediscovered head"));assertTrue(recovered.contains("INCOMING_CHANGE"),recovered);
    long content=System.nanoTime()+8_000_000_000L;String applied="";
    while(System.nanoTime()<content){carol.command("tick");applied=carol.command("apply shared.txt");if(applied.contains("DONE apply"))break;Thread.sleep(200);}
    assertTrue(applied.contains("DONE apply"),applied);assertEquals("offline automatic draft\n",Files.readString(c.resolve("shared.txt")));
   }
  }
 }
}
