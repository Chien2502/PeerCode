package vn.peercode;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import vn.peercode.runtime.*;
import vn.peercode.domain.model.*;

/** Headless runner used by the real multi-process harness and LAN demonstrations. */
public final class PeerCodeCli {
 public static void main(String[] args)throws Exception{
  System.setOut(new PrintStream(System.out,true,java.nio.charset.StandardCharsets.UTF_8));
  if(args.length>0&&args[0].startsWith("branch-")){BranchIntegrationCli.main(args);return;}
  if(args.length==0)throw new IllegalArgumentException("create|join --project path [--host IP --pin fingerprint]");
  if(!List.of("create","join","auto-create","auto-join").contains(args[0]))throw new IOException("create|join|auto-create|auto-join");
  Map<String,String> options=new HashMap<>();
  for(int i=1;i<args.length;i+=2){if(i+1>=args.length)throw new IllegalArgumentException("Missing option value");options.put(args[i],args[i+1]);}
  Path project=Path.of(options.get("--project"));String name=options.getOrDefault("--name","Peer"),bind=options.getOrDefault("--bind","127.0.0.1");
  int control=Integer.parseInt(options.getOrDefault("--control","45455")),data=Integer.parseInt(options.getOrDefault("--data","0"));
  try(PeerRuntime runtime=connect(args[0],project,name,bind,control,data,options)){
   System.out.println("READY "+runtime.id()+" "+runtime.endpoint());System.out.flush();
   BufferedReader input=new BufferedReader(new InputStreamReader(System.in,java.nio.charset.StandardCharsets.UTF_8));
   for(String line;(line=input.readLine())!=null;){
    if(line.startsWith("\uFEFF"))line=line.substring(1);
    String[] command=line.split(" ",3);
    try{
     switch(command[0]){
      case "quit"->{return;}
      case "tick"->runtime.tick();
      case "status"->{System.out.println("NETWORK "+runtime.network());for(var s:runtime.workspace().states())System.out.println("FILE "+s.known().path().value()+" "+s.status()+" "+s.known().head().revision().value());}
      case "members"->{for(var m:runtime.members())System.out.println("MEMBER "+m.id()+" "+m.role()+" "+m.active());}
      case "approve"->runtime.approve(command[1],command.length>2?command[2]:"DEVELOPER");
      case "shared"->runtime.setPolicy(command.length>1?command[1]:"","",true);
      case "publish"->{runtime.workspace().rescan();runtime.publishDrafts();}
      case "apply"->runtime.apply(new RelativeProjectPath(command[1]));
      case "keep"->{
       var preview=runtime.preview(new RelativeProjectPath(command[2]));
       runtime.resolve(preview,command[1].equals("local")?preview.local():command[1].equals("remote")?preview.remote():preview.result().candidate());
      }
      case "activity"->{for(String event:runtime.activity())System.out.println("EVENT "+event);}
      default->throw new IOException("Unknown command");
     }
     System.out.println("DONE "+command[0]);
    }catch(Exception e){System.out.println("ERROR "+e.getMessage());}
    System.out.flush();
   }
  }
 }
 private static PeerRuntime connect(String mode,Path project,String name,String bind,int control,int data,Map<String,String> options)throws Exception{
  if(mode.equals("auto-create"))return PeerRuntime.createAutomatic(project,options.get("--url"),name,System.out::println);
  if(mode.equals("auto-join")){
   String repositoryKey=options.get("--url")==null?null:vn.peercode.bootstrap.RepositorySetupService.repositoryKey(options.get("--url"));
   try(var discovery=new vn.peercode.session.AppDiscoveryService()){
    long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(Long.parseLong(options.getOrDefault("--timeout","20")));
    while(System.nanoTime()<deadline){
     var found=discovery.sessions().stream().filter(s->!BranchIntegrationRuntime.MODE.equals(s.joinMode())).filter(s->options.get("--session")==null||s.session().equals(options.get("--session")))
      .filter(s->repositoryKey==null||s.repositoryKey().equals(repositoryKey)).toList();
     if(found.size()>1)throw new IOException("Several sessions found; supply --session");
     if(found.size()==1)return PeerRuntime.joinAutomatic(project,found.getFirst(),name,System.out::println);
     discovery.query();Thread.sleep(300);
    }throw new IOException("No LAN session found");
   }
  }
  return mode.equals("create")?PeerRuntime.create(project,name,bind,control,data,Integer.parseInt(options.getOrDefault("--discovery","45454"))):
   PeerRuntime.join(project,name,options.get("--host"),control,options.get("--pin"),bind,data);
 }
}
