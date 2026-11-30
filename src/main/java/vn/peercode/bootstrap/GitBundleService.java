package vn.peercode.bootstrap;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.*;
import org.eclipse.jgit.transport.BundleWriter;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import vn.peercode.domain.model.RelativeProjectPath;
public final class GitBundleService{
 public static final long MAX_BUNDLE=256L*1024*1024,MAX_WORKSPACE=2L*1024*1024*1024;
 public static final String REF="refs/heads/peercode-session";
 public static ProgressMonitor monitor(Consumer<String> progress){
  return new ProgressMonitor(){
   public void start(int n){}public void beginTask(String s,int n){progress.accept(s);}
   public void update(int n){}public void endTask(){}public boolean isCancelled(){return Thread.currentThread().isInterrupted();}
   public void showDuration(boolean b){}
  };
 }
 public static void checkCancelled()throws InterruptedIOException{if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Đã hủy; dữ liệu verified được giữ để thử lại");}
 /** Reads at most limit + 1 bytes, including when the file grows after its size was inspected. */
 public static byte[] readBounded(Path file,int limit)throws IOException{
  checkCancelled();
  try(var input=Files.newInputStream(file)){
   byte[] bytes=input.readNBytes(limit+1);
   if(bytes.length>limit)throw new IOException("File vượt giới hạn đọc: "+file.getFileName());
   return bytes;
  }
 }
 public static String hash(Path path)throws IOException{
  try{var digest=MessageDigest.getInstance("SHA-256");try(var input=Files.newInputStream(path)){byte[] b=new byte[65536];for(int n;(n=input.read(b))!=-1;){checkCancelled();digest.update(b,0,n);}}
   return HexFormat.of().formatHex(digest.digest());
  }catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
 }
 public static void exportBundle(Path project,String base,Path output)throws IOException{
  Path temp=output.resolveSibling(output.getFileName()+".part");Files.createDirectories(output.getParent());
  try(var git=Git.open(project.toFile());var stream=Files.newOutputStream(temp)){
   var writer=new BundleWriter(git.getRepository());writer.include(REF,ObjectId.fromString(base));
   writer.writeBundle(monitor(s->{}),new FilterOutputStream(stream){
    long count;public void write(int b)throws IOException{if(++count>MAX_BUNDLE)throw new IOException("Git bundle vượt 256 MiB");out.write(b);}
    public void write(byte[] b,int off,int len)throws IOException{checkCancelled();if((count+=len)>MAX_BUNDLE)throw new IOException("Git bundle vượt 256 MiB");out.write(b,off,len);}
   });
  }catch(Exception e){Files.deleteIfExists(temp);if(e instanceof IOException io)throw io;throw new IOException("Cannot export Git bundle",e);}
  Files.move(temp,output,StandardCopyOption.REPLACE_EXISTING);
 }
 public static void importBundle(Path bundle,Path project,String base,String origin,Consumer<String> progress)throws IOException{
  checkCancelled();
  try(var git=Files.isDirectory(project.resolve(".git"))?Git.open(project.toFile()):Git.init().setDirectory(project.toFile()).call()){
   git.fetch().setRemote(bundle.toAbsolutePath().toString()).setRefSpecs(new RefSpec(REF+":"+REF)).setProgressMonitor(monitor(progress)).call();
   if(!base.equals(git.getRepository().resolve(REF).name()))throw new IOException("Bundle base mismatch");
   long total=0;Set<String> paths=new HashSet<>();
   try(var walk=new RevWalk(git.getRepository());var tree=new TreeWalk(git.getRepository())){
    tree.addTree(walk.parseCommit(ObjectId.fromString(base)).getTree());tree.setRecursive(true);
    while(tree.next()){
     checkCancelled();String path=tree.getPathString();new RelativeProjectPath(path);
     if(Arrays.stream(path.split("/")).anyMatch(s->s.equalsIgnoreCase(".git")||s.equalsIgnoreCase(".peercode")))
      throw new IOException("Reserved Git path");
     if(!paths.add(path.toLowerCase(Locale.ROOT))||tree.getFileMode(0).equals(FileMode.SYMLINK)||tree.getFileMode(0).equals(FileMode.GITLINK))
      throw new IOException("Unsupported Git path/mode");
     total+=git.getRepository().getObjectDatabase().open(tree.getObjectId(0)).getSize();
     if(total>MAX_WORKSPACE||paths.size()>100000)throw new IOException("Git checkout vượt bootstrap budget");
    }
   }
   checkBudget(project);
   git.checkout().setName("peercode-session").setProgressMonitor(monitor(progress)).call();
   var config=git.getRepository().getConfig();config.setString("remote","origin","url",origin);
   config.setStringList("remote","origin","fetch",List.of("+refs/heads/*:refs/remotes/origin/*"));config.save();checkBudget(project);
  }catch(Exception e){if(e instanceof IOException io)throw io;throw new IOException("Cannot import Git bundle: "+e.getMessage(),e);}
 }
 public static void checkBudget(Path root)throws IOException{
  long bytes=0;try(var files=Files.walk(root)){for(Path p:files.toList()){
   checkCancelled();if(Files.isSymbolicLink(p)||!p.toRealPath().equals(p.toAbsolutePath().normalize()))throw new IOException("Staging link blocked");
   if(Files.isRegularFile(p))bytes+=Files.size(p);if(bytes>MAX_WORKSPACE)throw new IOException("Bootstrap vượt 2 GiB");
  }}
 }
}
