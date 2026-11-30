package vn.peercode.demo;
import java.nio.file.*;
import org.eclipse.jgit.api.Git;
/** Creates disposable Git clones for a personal LAN demo; refuses an existing destination. */
public final class DemoWorkspaces {
 public static void main(String[] args)throws Exception{
  if(args.length!=1)throw new IllegalArgumentException("Supply a new demo directory");
  Path root=Path.of(args[0]).toAbsolutePath();Files.createDirectory(root);Path a=root.resolve("A");
  try(Git git=Git.init().setDirectory(a.toFile()).call()){
   Files.writeString(a.resolve(".gitattributes"),"* -text\n");Files.createDirectories(a.resolve("shared"));
   Files.writeString(a.resolve("shared/config.txt"),"title=PeerCode\nmode=review\n");
   git.add().addFilepattern(".").call();git.commit().setMessage("PeerCode demo baseline").setAuthor("PeerCode","demo@example.invalid").setCommitter("PeerCode","demo@example.invalid").call();
   var config=git.getRepository().getConfig();config.setString("remote","origin","url","https://github.com/peercode-demo/lan-demo.git");config.save();
  }
  for(String peer:new String[]{"B","C"})try(Git ignored=Git.cloneRepository().setURI(a.toUri().toString()).setDirectory(root.resolve(peer).toFile()).call()){}
  System.out.println("Demo workspaces: "+root);System.out.println("Use separate A/B/C folders; source bytes have identical newline policy.");
 }
}
