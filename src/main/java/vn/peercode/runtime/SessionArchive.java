package vn.peercode.runtime;
import java.io.*;
import java.nio.file.*;
import java.nio.channels.*;
import java.util.*;
public final class SessionArchive {
 private SessionArchive(){}
 /** Explicit new-session operation: retain old snapshots and identity, never modify source/Git. */
 public static Path archive(Path project)throws IOException{
  Path root=project.toRealPath(),state=root.resolve(".peercode");
  if(Files.isSymbolicLink(state)||!state.toRealPath().startsWith(root))throw new IOException("Invalid state directory");
  try(FileChannel channel=FileChannel.open(state.resolve("profile.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE)){
   FileLock lock;
   try{lock=channel.tryLock();}catch(OverlappingFileLockException e){throw new IOException("Close current peer before archiving",e);}
   if(lock==null)throw new IOException("Workspace still open in another process");
   try(lock){
    Path destination=state.resolve("archives/"+java.time.LocalDateTime.now().toString().replace(':','-')+"-"+UUID.randomUUID());
    Files.createDirectories(destination);
    for(String name:List.of("binding.bin","binding.tmp","workspace.db","workspace.db-wal","workspace.db-shm","coordinator.db","coordinator.db-wal","coordinator.db-shm",
        "blobs","backups","staging","bootstrap","bootstrap-ready.bin","activity.log","activity.previous.log")){
     Path source=state.resolve(name);if(Files.exists(source,LinkOption.NOFOLLOW_LINKS))Files.move(source,destination.resolve(name));
    }
    return destination;
   }
  }
 }
}
