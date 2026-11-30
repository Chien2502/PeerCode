package vn.peercode.network;
import java.io.*;
import java.net.*;
import java.nio.file.*;
public final class NetworkDiagnosticsService{
 public static String report(String endpoint,String discoveryError)throws IOException{
  var adapters=new NetworkEnvironmentService().adapters();StringBuilder text=new StringBuilder("Kết nối LAN\n");
  if(adapters.isEmpty())text.append("Chưa có interface LAN IPv4.\n");
  for(var a:adapters)text.append(a.name()).append(": ").append(a.address()).append("\n");
  if(endpoint!=null&&!endpoint.isBlank())try{
   int split=endpoint.lastIndexOf(':');try(var socket=new Socket()){
    socket.connect(new InetSocketAddress(endpoint.substring(0,split),Integer.parseInt(endpoint.substring(split+1))),1000);
    text.append("TCP endpoint mở: ").append(endpoint).append("\n");
   }
  }catch(IOException|RuntimeException e){text.append("Chưa kết nối được TCP endpoint: ").append(e.getMessage()).append("\n");}
  if(discoveryError!=null&&!discoveryError.isBlank())text.append("Discovery: ").append(discoveryError).append("\n");
  text.append("Kiểm tra local không chứng minh máy khác đã truy cập được. Nếu chưa thấy peer: kiểm tra cùng LAN, Windows Private profile/firewall và router client isolation.");
  return text.toString();
 }
 public static Process setupWindowsLan()throws IOException{
  if(!System.getProperty("os.name").startsWith("Windows"))throw new IOException("Helper này dành cho Windows");
  Path executable=ProcessHandle.current().info().command().map(Path::of).orElseThrow(()->new IOException("Không xác định được executable"));
  Path bundle=executable.getParent(),script=bundle.resolve("tools/setup-lan.ps1");
  if(!Files.isRegularFile(script))throw new IOException("Mở bản PeerCode.exe đã đóng gói để thiết lập firewall; bản source dùng scripts/setup-lan.ps1 với đường dẫn app-image");
  String scriptText=script.toAbsolutePath().toString().replace("'","''"),app=executable.toAbsolutePath().toString().replace("'","''");
  String inner="& '"+scriptText+"' -ProgramPath '"+app+"'";
  String encoded=java.util.Base64.getEncoder().encodeToString(inner.getBytes(java.nio.charset.StandardCharsets.UTF_16LE));
  String outer="$taskHelper = Start-Process powershell.exe -Verb RunAs -WindowStyle Hidden -ArgumentList @('-NoProfile','-ExecutionPolicy','Bypass','-EncodedCommand','"+encoded+"') -Wait -PassThru; exit $taskHelper.ExitCode";
  return new ProcessBuilder("powershell.exe","-NoProfile","-Command",outer).start();
 }
}
