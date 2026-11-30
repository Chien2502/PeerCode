package vn.peercode;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import vn.peercode.runtime.BranchIntegrationRuntime;
import vn.peercode.session.AppDiscoveryService;
import vn.peercode.bootstrap.RepositorySetupService;

/** Four-JVM harness entry point and headless LAN demo for branch sessions. */
public final class BranchIntegrationCli {
 public static void main(String[] args)throws Exception{
  System.setOut(new PrintStream(System.out,true,java.nio.charset.StandardCharsets.UTF_8));
  if(args.length==0)throw new IOException("branch-create|branch-join --project folder --url GitHub");
  var options=new HashMap<String,String>();
  for(int i=1;i<args.length;i+=2){if(i+1>=args.length)throw new IOException("Missing option");options.put(args[i],args[i+1]);}
  Path folder=Path.of(options.get("--project"));String name=options.getOrDefault("--name","Peer"),url=options.get("--url");
  BranchIntegrationRuntime peer;
  if(args[0].equals("branch-create"))peer=BranchIntegrationRuntime.create(folder,url,name);
  else if(args[0].equals("branch-join")){
   try(var discovery=new AppDiscoveryService()){
    String key=RepositorySetupService.repositoryKey(url);long until=System.nanoTime()+30_000_000_000L;peer=null;
    while(System.nanoTime()<until){
     var found=discovery.sessions().stream().filter(s->s.repositoryKey().equals(key)&&s.joinMode().equals(BranchIntegrationRuntime.MODE))
      .filter(s->options.get("--session")==null||s.session().equals(options.get("--session"))).toList();
     if(found.size()>1)throw new IOException("Several heads; supply --session");
     if(found.size()==1){peer=BranchIntegrationRuntime.join(folder,found.getFirst(),name);break;}
     discovery.query();Thread.sleep(200);
    }
    if(peer==null)throw new IOException("No branch session in LAN");
   }
  }else throw new IOException("branch-create|branch-join");
  try(var runtime=peer;var reader=new BufferedReader(new InputStreamReader(System.in,java.nio.charset.StandardCharsets.UTF_8))){
   System.out.println("READY "+runtime.id()+" "+runtime.endpoint());System.out.flush();
   for(String line;(line=reader.readLine())!=null;){
    if(line.startsWith("\uFEFF"))line=line.substring(1);
    String[] command=line.split(" ",3);
    try{
     switch(command[0]){
      case "quit"->{return;}
      case "tick"->runtime.tick();
      case "analyze"->runtime.requestIntegration();
      case "status"->{
       System.out.println("NETWORK "+runtime.network());
       System.out.println("ROLE "+(runtime.isHead()?"HOST":"GUEST")+" "+runtime.term()+" "+runtime.pin());
       for(var s:runtime.sources())System.out.println("SOURCE "+s.key()+" "+s.checkpoint().branch()+" "+s.checkpoint().id());
       var r=runtime.latest();if(r!=null)System.out.println("RUN "+r.id()+" "+r.status()+" "+r.inputs().size()+" "+r.completed()+" "+runtime.busy()+" "+runtime.stale());
      }
      case "handoff"->{if(command.length<2)throw new IOException("Missing target pin");runtime.handoff(command[1].trim());}
      case "report"->System.out.println(runtime.report());
      case "preview"->System.out.println("PREVIEW_FOLDER "+runtime.previewFolder());
      case "history"->{for(var r:runtime.history())System.out.println(r);}
      case "select"->runtime.select(command[1],Boolean.parseBoolean(command[2]));
      case "resolve"->{var r=runtime.latest();if(r==null)throw new IOException("No run");runtime.resolve(r.id(),command[1],vn.peercode.bootstrap.GitBundleService.readBounded(Path.of(command[2]),10*1024*1024));}
      case "activity"->{for(String s:runtime.activity())System.out.println("EVENT "+s);}
      default->throw new IOException("Unknown branch command");
     }System.out.println("DONE "+command[0]);
    }catch(Exception e){System.out.println("ERROR "+e.getMessage());}System.out.flush();
   }
  }
 }
}
