package vn.peercode.bootstrap;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import vn.peercode.session.MetadataWire;
/** Owned sibling staging; target is never recursively deleted. */
public final class BootstrapJournal{
 public final Path target,container,worktree;
 public final Map<String,String> state;
 private BootstrapJournal(Path target,Path container,Map<String,String> state){this.target=target;this.container=container;this.worktree=container.resolve("worktree");this.state=state;}
 public static BootstrapJournal open(Path requested,String session,String pin)throws IOException{
  Path target=requested.toAbsolutePath().normalize(),parent=target.getParent();
  if(parent==null||target.getFileName()==null)throw new IOException("Choose a project directory");
  Files.createDirectories(parent);if(!parent.toRealPath().equals(parent))throw new IOException("Target parent alias blocked");
  if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)){
   if(Files.isSymbolicLink(target)||!target.toRealPath().equals(target)||!Files.isDirectory(target))throw new IOException("Target must be a directory");
   try(var entries=Files.list(target)){if(entries.findAny().isPresent())throw new IOException("Thư mục đã có dữ liệu; chọn thư mục trống");}
  }
  Path container=parent.resolve("."+target.getFileName()+".peercode-onboarding");
  Map<String,String> state=new LinkedHashMap<>();
  if(Files.exists(container)){
   if(Files.isSymbolicLink(container)||!container.toRealPath().equals(container))throw new IOException("Staging alias blocked");
   Path file=container.resolve("journal.bin");if(!Files.isRegularFile(file))throw new IOException("Unowned staging exists");
   state.putAll(MetadataWire.decode(Files.readAllBytes(file)));
   if(!target.toString().equals(state.get("target"))||!session.equals(state.get("session"))||!pin.equals(state.get("pin")))
    throw new IOException("Staging belongs to another attempt/session");
  }else{
   Files.createDirectory(container);state.put("target",target.toString());state.put("session",session);state.put("pin",pin);
   state.put("attempt",UUID.randomUUID().toString());
  }
  var journal=new BootstrapJournal(target,container,state);journal.save("PREPARING");return journal;
 }
 public void save(String phase)throws IOException{
  state.put("phase",phase);Path file=container.resolve("journal.bin"),temp=file.resolveSibling("journal.tmp");
  Files.write(temp,MetadataWire.encode(state));
  try{Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
  catch(AtomicMoveNotSupportedException e){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
 }
 public Path promote()throws IOException{
  GitBundleService.checkCancelled();save("VERIFIED_READY");
  if(Files.exists(target))Files.delete(target); // only succeeds for an empty directory
  try{Files.move(worktree,target,StandardCopyOption.ATOMIC_MOVE);}
  catch(AtomicMoveNotSupportedException e){Files.move(worktree,target);}
  save("PROMOTED");return target;
 }
 public static void cleanupPromoted(Path requested)throws IOException{
  Path target=requested.toAbsolutePath().normalize(),container=target.getParent().resolve("."+target.getFileName()+".peercode-onboarding");
  if(!Files.exists(container))return;
  if(!container.toRealPath().equals(container))throw new IOException("Staging alias blocked");
  var marker=MetadataWire.decode(Files.readAllBytes(container.resolve("journal.bin")));
  if(!target.toString().equals(marker.get("target"))||!"PROMOTED".equals(marker.get("phase"))||Files.exists(container.resolve("worktree")))return;
  deleteOwnedTree(container);
 }
 static void deleteOwnedTree(Path root)throws IOException{
  if(!root.toRealPath().equals(root.toAbsolutePath().normalize()))throw new IOException("Staging alias blocked");
  Files.walkFileTree(root,new SimpleFileVisitor<>(){
   public FileVisitResult preVisitDirectory(Path dir,java.nio.file.attribute.BasicFileAttributes attrs)throws IOException{
    if(!dir.toRealPath().equals(dir.toAbsolutePath().normalize()))throw new IOException("Staging directory alias blocked");return FileVisitResult.CONTINUE;
   }
   public FileVisitResult visitFile(Path file,java.nio.file.attribute.BasicFileAttributes attrs)throws IOException{Files.delete(file);return FileVisitResult.CONTINUE;}
   public FileVisitResult postVisitDirectory(Path dir,IOException error)throws IOException{if(error!=null)throw error;Files.delete(dir);return FileVisitResult.CONTINUE;}
  });
 }
}
