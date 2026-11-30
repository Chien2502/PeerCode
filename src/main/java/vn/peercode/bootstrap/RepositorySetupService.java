package vn.peercode.bootstrap;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import org.eclipse.jgit.api.Git;
public final class RepositorySetupService{
 public static String canonicalUrl(String raw)throws IOException{
  if(raw==null)throw new IOException("Nhập URL repository GitHub");
  String text=raw.trim();
  if(text.startsWith("git@github.com:"))text="https://github.com/"+text.substring(15);
  try{
   var uri=URI.create(text);
   if(!"https".equals(uri.getScheme())||!"github.com".equalsIgnoreCase(uri.getHost())||(uri.getPort()!=-1&&uri.getPort()!=443)||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null)
    throw new IllegalArgumentException();
   String path=uri.getPath().replaceAll("/+$","").replaceFirst("\\.git$","");
   if(!path.matches("/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))throw new IllegalArgumentException();
   return "https://github.com"+path+".git";
  }catch(RuntimeException e){throw new IOException("Nhập URL repository GitHub, ví dụ https://github.com/owner/project",e);}
 }
 public static String repositoryKey(String url)throws IOException{
  return vn.peercode.sync.WorkspaceEngine.hash(canonicalUrl(url).toLowerCase(Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8)).value();
 }
 public static Path prepare(Path requested,String rawUrl,Consumer<String> progress)throws IOException{
  String url=canonicalUrl(rawUrl);Path target=requested.toAbsolutePath().normalize();
  if(Files.isDirectory(target.resolve(".git"))){
   try(var git=Git.open(target.toFile())){
    String origin=git.getRepository().getConfig().getString("remote","origin","url");
    if(origin==null||!repositoryKey(origin).equals(repositoryKey(url)))throw new IOException("URL không khớp origin của thư mục");
   }return target;
  }
  var journal=BootstrapJournal.open(target,"github-clone",url);
  try(var channel=java.nio.channels.FileChannel.open(journal.container.resolve("attempt.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE)){
   java.nio.channels.FileLock lock;
   try{lock=channel.tryLock();}catch(java.nio.channels.OverlappingFileLockException e){throw new IOException("Onboarding đang chạy",e);}
   if(lock==null)throw new IOException("Onboarding đang chạy");
   try(lock){
    progress.accept("Đang clone GitHub…");
    if(!"CLONE_VERIFIED".equals(journal.state.get("clone"))){
     if(Files.exists(journal.worktree))BootstrapJournal.deleteOwnedTree(journal.worktree);
     try(var git=Git.cloneRepository().setURI(url).setDirectory(journal.worktree.toFile()).setProgressMonitor(GitBundleService.monitor(progress)).call()){}
     catch(Exception e){throw new IOException("Clone GitHub thất bại: "+e.getMessage(),e);}
     journal.state.put("clone","CLONE_VERIFIED");journal.save("CLONE_VERIFIED");
    }
    try(var git=Git.open(journal.worktree.toFile())){if(git.getRepository().resolve("HEAD")==null)throw new IOException("Clone chưa có HEAD");}
    GitBundleService.checkBudget(journal.worktree);Path result=journal.promote();return result;
   }
  }
 }
}
