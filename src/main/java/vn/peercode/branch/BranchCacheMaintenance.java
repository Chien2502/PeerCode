package vn.peercode.branch;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import vn.peercode.integration.IntegrationRun;
import vn.peercode.session.MetadataWire;

/** Application budget and cleanup affect only UUID run directories inside the private cache. */
public final class BranchCacheMaintenance {
 public static final long DEFAULT_LIMIT=5L*1024*1024*1024;
 public static void check(Path cache,long limit)throws IOException{
  if(!Files.isDirectory(cache))return;
  Files.walkFileTree(cache,new SimpleFileVisitor<>(){
   long total;
   private void validate(Path path)throws IOException{
    if(Files.isSymbolicLink(path)||!path.toRealPath().equals(path.toAbsolutePath().normalize()))throw new IOException("Integration cache link blocked");
   }
   public FileVisitResult preVisitDirectory(Path dir,java.nio.file.attribute.BasicFileAttributes attrs)throws IOException{
    try{validate(dir);return FileVisitResult.CONTINUE;}catch(NoSuchFileException e){return FileVisitResult.SKIP_SUBTREE;}
   }
   public FileVisitResult visitFile(Path file,java.nio.file.attribute.BasicFileAttributes attrs)throws IOException{
    try{validate(file);if(attrs.isRegularFile()&&(total+=attrs.size())>limit)throw new IOException("Integration cache vượt budget "+limit+" bytes");}
    catch(NoSuchFileException ignored){}return FileVisitResult.CONTINUE;
   }
   public FileVisitResult visitFileFailed(Path file,IOException error)throws IOException{
    if(error instanceof NoSuchFileException)return FileVisitResult.CONTINUE;throw error;
   }
   public FileVisitResult postVisitDirectory(Path dir,IOException error)throws IOException{
    if(error!=null&&!(error instanceof NoSuchFileException))throw error;return FileVisitResult.CONTINUE;
   }
  });
 }
 public static void pruneRuns(Path runs,String preserve,int keep)throws IOException{
  if(!Files.isDirectory(runs))return;
  var all=new ArrayList<IntegrationRun>();
  try(var dirs=Files.list(runs)){
   for(Path dir:dirs.toList()){
    try{UUID.fromString(dir.getFileName().toString());}catch(IllegalArgumentException e){continue;}
    Path manifest=dir.resolve("manifest.bin");
    if(Files.isRegularFile(manifest))try{
     var r=IntegrationRun.from(MetadataWire.decode(Files.readAllBytes(manifest)));
     if(r.repository().equals(dir.resolve("repository")))all.add(r);
    }catch(IOException ignored){}
   }
  }
  all.sort(Comparator.comparingLong(IntegrationRun::generation).reversed());
  for(int i=keep;i<all.size();i++){
   var r=all.get(i);
   if(!r.id().equals(preserve)&&!r.status().equals("RUNNING"))deleteOwned(runs.resolve(r.id()),runs);
  }
 }
 public static void recoverInterrupted(Path runs)throws IOException{
  if(!Files.isDirectory(runs))return;
  try(var dirs=Files.list(runs)){
   for(Path dir:dirs.toList()){
    try{UUID.fromString(dir.getFileName().toString());}catch(IllegalArgumentException e){continue;}
    Path manifest=dir.resolve("manifest.bin");if(!Files.isRegularFile(manifest))continue;
    var r=IntegrationRun.from(MetadataWire.decode(Files.readAllBytes(manifest)));
    if(r.repository().equals(dir.resolve("repository"))&&r.status().equals("RUNNING"))
     r.state("INTERRUPTED",r.target(),r.commit(),r.completed(),r.conflicts(),r.pairwise(),"Head restart: lượt cũ chưa hoàn tất; giữ input để tra cứu").save();
   }
  }
 }
 public static void discardPreviewStage(Path dir,Path owner)throws IOException{
  String name=dir.getFileName().toString();
  if(!name.startsWith("stage-"))throw new IOException("Not an owned preview stage");
  try{UUID.fromString(name.substring(6));}catch(IllegalArgumentException e){throw new IOException("Invalid preview stage ID",e);}
  if(Files.exists(dir,LinkOption.NOFOLLOW_LINKS))deleteOwned(dir,owner);
 }
 private static void deleteOwned(Path dir,Path owner)throws IOException{
  Path base=owner.toRealPath();
  if(!dir.toAbsolutePath().normalize().startsWith(base)||!dir.toRealPath().startsWith(base))throw new IOException("Cleanup target escaped cache");
  try(var paths=Files.walk(dir)){
   var entries=paths.toList();
   for(Path p:entries)if(Files.isSymbolicLink(p)||!p.toRealPath().startsWith(base)||!p.toRealPath().equals(p.toAbsolutePath().normalize()))throw new IOException("Cleanup link blocked");
   for(Path p:entries.reversed()){makeDeletable(p);Files.delete(p);}
  }
 }
 private static void makeDeletable(Path path)throws IOException{
  var dos=Files.getFileAttributeView(path,java.nio.file.attribute.DosFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
  if(dos!=null&&dos.readAttributes().isReadOnly())dos.setReadOnly(false);
  var posix=Files.getFileAttributeView(path,java.nio.file.attribute.PosixFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
  if(posix!=null){var permissions=posix.readAttributes().permissions();permissions.add(java.nio.file.attribute.PosixFilePermission.OWNER_WRITE);posix.setPermissions(permissions);}
 }
}
