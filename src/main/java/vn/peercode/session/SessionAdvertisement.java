package vn.peercode.session;
import java.io.*;
import java.util.*;
/** Bounded discovery hint. Pin becomes trusted only when the user selects this session. */
public record SessionAdvertisement(String session,String name,String head,String repositoryKey,String pin,
 List<String> hosts,int controlPort,int dataPort,int bootstrapPort,String joinMode,long generation,long seen,long term){
 public SessionAdvertisement(String session,String name,String head,String repositoryKey,String pin,
  List<String> hosts,int controlPort,int dataPort,int bootstrapPort,String joinMode,long generation,long seen){
  this(session,name,head,repositoryKey,pin,hosts,controlPort,dataPort,bootstrapPort,joinMode,generation,seen,1L);
 }
 public SessionAdvertisement{
  UUID.fromString(session);new vn.peercode.domain.model.ContentHash(pin);
  if(name==null||name.length()>80||head==null||head.length()>80||repositoryKey.length()>64||hosts.size()>8
   ||controlPort<1||controlPort>65535||dataPort<1||dataPort>65535||bootstrapPort<0||bootstrapPort>65535||term<1)
   throw new IllegalArgumentException("Invalid advertisement");
  for(String host:hosts)if(!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")||host.equals("0.0.0.0"))throw new IllegalArgumentException("Invalid IPv4");
  hosts=List.copyOf(hosts);
 }
 public Map<String,String> fields(String action){
  return Map.ofEntries(Map.entry("action",action),Map.entry("version","2"),Map.entry("session",session),Map.entry("name",name),
   Map.entry("head",head),Map.entry("repo",repositoryKey),Map.entry("pin",pin),Map.entry("hosts",String.join(",",hosts)),
   Map.entry("control",Integer.toString(controlPort)),Map.entry("data",Integer.toString(dataPort)),
   Map.entry("bootstrap",Integer.toString(bootstrapPort)),Map.entry("mode",joinMode),Map.entry("generation",Long.toString(generation)),
   Map.entry("term",Long.toString(term)));
 }
 public static SessionAdvertisement from(Map<String,String> m,String source,long now)throws IOException{
  try{
   if(!"2".equals(m.get("version")))throw new IllegalArgumentException("Version");
   List<String> hosts=new ArrayList<>();hosts.add(source);
   for(String host:m.getOrDefault("hosts","").split(","))if(!host.isEmpty()&&!hosts.contains(host)&&hosts.size()<8)hosts.add(host);
   return new SessionAdvertisement(m.get("session"),m.get("name"),m.get("head"),m.getOrDefault("repo",""),m.get("pin"),hosts,
    Integer.parseInt(m.get("control")),Integer.parseInt(m.get("data")),Integer.parseInt(m.getOrDefault("bootstrap","0")),
    m.getOrDefault("mode","MANUAL"),Long.parseLong(m.getOrDefault("generation","0")),now,Long.parseLong(m.getOrDefault("term","1")));
  }catch(RuntimeException e){throw new IOException("Invalid advertisement",e);}
 }
 public String toString(){return name+" · Máy điều phối: "+head+(term>1?" · Kỳ #"+term:"")+" · "+(joinMode.equals("BRANCH_INTEGRATION")?"Tích hợp nhánh":joinMode.equals("OPEN")?"Đồng bộ workspace":"Phiên thủ công");}
}
