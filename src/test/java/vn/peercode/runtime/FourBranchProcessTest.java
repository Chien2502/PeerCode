package vn.peercode.runtime;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
class FourBranchProcessTest {
 @TempDir Path dir;
 private void commit(Git git,String msg)throws Exception{git.add().addFilepattern(".").call();git.commit().setMessage(msg).setAuthor("Test","test@example.invalid").setCommitter("Test","test@example.invalid").call();}
 private String waitRun(ThreeProcessIntegrationTest.Child head,String state,int count)throws Exception{
  long until=System.nanoTime()+25_000_000_000L;String last="";
  while(System.nanoTime()<until){
   head.command("tick");last=head.command("status");
   if(last.matches("(?s).*RUN [^ ]+ "+state+" "+count+" [0-9]+ false false.*"))return last;
   Thread.sleep(150);
  }fail(last+"\n"+head.command("activity"));return last;
 }
 @Test void fourJvmDiscoveryDraftBurstBranchSwitchHeadRestartAndConflictResolution()throws Exception{
  String url="https://github.com/test/four-"+dir.getFileName()+".git";Path seed=dir.resolve("seed");String base;
  try(var git=Git.init().setDirectory(seed.toFile()).call()){
   Files.writeString(seed.resolve(".gitattributes"),"* -text\n");Files.writeString(seed.resolve(".gitignore"),".peercode/\n");
   Files.writeString(seed.resolve("shared.txt"),"base\n");commit(git,"base");base=git.getRepository().resolve("HEAD").name();
  }
  var roots=new ArrayList<Path>();var indices=new ArrayList<byte[]>();
  for(int i=0;i<4;i++){
   Path p=dir.resolve("P"+i);roots.add(p);
   try(var git=Git.cloneRepository().setURI(seed.toString()).setDirectory(p.toFile()).call()){
    var config=git.getRepository().getConfig();config.setString("remote","origin","url",url);config.save();
    git.checkout().setCreateBranch(true).setName("feature/"+i).setStartPoint(base).call();Files.writeString(p.resolve("peer"+i+".txt"),"committed "+i+"\n");commit(git,"feature "+i);
   }indices.add(Files.readAllBytes(p.resolve(".git/index")));
  }
  Files.writeString(roots.get(1).resolve("draft.txt"),"saved B\n");
  var head=new ThreeProcessIntegrationTest.Child("branch-create",roots.get(0),"A","--url",url);
  try(var b=new ThreeProcessIntegrationTest.Child("branch-join",roots.get(1),"B","--url",url);
      var c=new ThreeProcessIntegrationTest.Child("branch-join",roots.get(2),"C","--url",url);
      var d=new ThreeProcessIntegrationTest.Child("branch-join",roots.get(3),"D","--url",url)){
   waitRun(head,"CLEAN",4);
   String preview=d.command("preview");assertFalse(preview.contains("ERROR"),preview);
   Path folder=Path.of(preview.lines().filter(s->s.startsWith("PREVIEW_FOLDER ")).findFirst().orElseThrow().substring(15));
   assertEquals("saved B\n",Files.readString(folder.resolve("draft.txt")));
   for(int i=0;i<4;i++){assertEquals("committed "+i+"\n",Files.readString(folder.resolve("peer"+i+".txt")));assertArrayEquals(indices.get(i),Files.readAllBytes(roots.get(i).resolve(".git/index")));}
   for(int i=0;i<8;i++){Files.writeString(roots.get(1).resolve("draft.txt"),"burst "+i+"\n");assertFalse(b.command("tick").contains("ERROR"));Files.writeString(roots.get(2).resolve("c-draft.txt"),"C "+i+"\n");c.command("tick");}
   try(var git=Git.open(roots.get(1).toFile())){git.checkout().setCreateBranch(true).setName("feature/switched").call();}
   indices.set(1,Files.readAllBytes(roots.get(1).resolve(".git/index")));b.command("tick");
   waitRun(head,"CLEAN",4);assertTrue(head.command("report").contains("feature/switched"));
   String pin=head.id,endpoint=head.endpoint;head.close();
   Files.writeString(roots.get(1).resolve("offline.txt"),"offline saved\n");b.command("tick");
   head=new ThreeProcessIntegrationTest.Child("branch-create",roots.get(0),"A","--url",url);
   assertEquals(pin,head.id);assertNotEquals(endpoint,head.endpoint);
   b.command("tick");c.command("tick");d.command("tick");waitRun(head,"CLEAN",4);
   preview=d.command("preview");assertFalse(preview.contains("ERROR"),preview);
   folder=Path.of(preview.lines().filter(s->s.startsWith("PREVIEW_FOLDER ")).findFirst().orElseThrow().substring(15));
   assertEquals("offline saved\n",Files.readString(folder.resolve("offline.txt")));
   Files.writeString(roots.get(1).resolve("shared.txt"),"B conflict\n");Files.writeString(roots.get(2).resolve("shared.txt"),"C conflict\n");b.command("tick");c.command("tick");
   waitRun(head,"CONFLICT",4);assertTrue(head.command("report").contains("shared.txt"));
   Path resolution=dir.resolve("resolution.txt");Files.writeString(resolution,"resolved in integration\n");
   assertFalse(head.command("resolve shared.txt "+resolution).contains("ERROR"));waitRun(head,"CLEAN",4);
   assertEquals("B conflict\n",Files.readString(roots.get(1).resolve("shared.txt")));assertEquals("C conflict\n",Files.readString(roots.get(2).resolve("shared.txt")));
   assertTrue(d.command("history").contains("CLEAN"));
   for(int i=0;i<4;i++)assertArrayEquals(indices.get(i),Files.readAllBytes(roots.get(i).resolve(".git/index")));
   Files.createDirectories(Path.of("target/qa"));Files.writeString(Path.of("target/qa/four-branch-report.md"),head.command("report"));
  }finally{head.close();}
 }
}

