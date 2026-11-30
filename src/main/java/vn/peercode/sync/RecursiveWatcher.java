package vn.peercode.sync;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;
import vn.peercode.workspace.*;

/** Events are hints. Debounce and periodic complete rescan are authoritative. */
public final class RecursiveWatcher implements AutoCloseable {
    private final WatchService watcher;
    private final ScheduledExecutorService scheduler=Executors.newSingleThreadScheduledExecutor();
    private final Map<WatchKey,Path> registered=new ConcurrentHashMap<>();
    private final Set<Path> paths=ConcurrentHashMap.newKeySet();
    private final WorkspaceEngine workspace;
    private final java.util.function.Consumer<String> report;
    private volatile boolean running=true;
    private volatile long changedAt=0;
    public RecursiveWatcher(WorkspaceEngine workspace,java.util.function.Consumer<String> report)throws IOException{
        this.workspace=workspace;this.report=report;watcher=FileSystems.getDefault().newWatchService();registerTree(workspace.root());
        Thread.ofVirtual().name("workspace-watch").start(()->{
            while(running)try{
                WatchKey key=watcher.take();Path dir=registered.get(key);
                for(WatchEvent<?> event:key.pollEvents()){
                    changedAt=System.nanoTime();
                    if(dir!=null&&event.kind()==StandardWatchEventKinds.ENTRY_CREATE){
                        Path child=dir.resolve((Path)event.context());if(Files.isDirectory(child,LinkOption.NOFOLLOW_LINKS))registerTree(child);
                    }
                }
                if(!key.reset()){Path old=registered.remove(key);paths.remove(old);changedAt=System.nanoTime();}
            }catch(InterruptedException e){Thread.currentThread().interrupt();break;}
            catch(IOException|RuntimeException e){if(running)report.accept("Watcher: "+e.getMessage());}
        });
        scheduler.scheduleWithFixedDelay(()->{
            long time=changedAt;
            if(time!=0&&System.nanoTime()-time>=400_000_000L){changedAt=0;scan();}
        },500,500,TimeUnit.MILLISECONDS);
        scheduler.scheduleWithFixedDelay(this::scan,30,30,TimeUnit.SECONDS);
    }
    private void scan(){try{workspace.rescan();registerTree(workspace.root());}catch(IOException|RuntimeException e){report.accept("Scan paused: "+e.getMessage());}}
    private void registerTree(Path root)throws IOException{
        ProjectFilePolicy policy=ProjectFilePolicy.load(workspace.root());
        Files.walkFileTree(root,new SimpleFileVisitor<>(){
            public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a)throws IOException{
                if(!dir.equals(workspace.root())){
                    if(!dir.toRealPath().equals(dir.toAbsolutePath().normalize()))return FileVisitResult.SKIP_SUBTREE;
                    var path=new vn.peercode.domain.model.RelativeProjectPath(workspace.root().relativize(dir).toString().replace('\\','/'));
                    if(a.isSymbolicLink()||a.isOther()||!policy.includesDirectory(path)||Files.exists(dir.resolve(".git")))return FileVisitResult.SKIP_SUBTREE;
                }
                if(paths.add(dir))try{registered.put(dir.register(watcher,StandardWatchEventKinds.ENTRY_CREATE,StandardWatchEventKinds.ENTRY_MODIFY,StandardWatchEventKinds.ENTRY_DELETE),dir);}
                catch(IOException|RuntimeException e){paths.remove(dir);throw e;}
                return FileVisitResult.CONTINUE;
            }
        });
    }
    @Override public void close()throws IOException{running=false;scheduler.shutdownNow();watcher.close();}
}
