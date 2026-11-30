package vn.peercode.integration;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import vn.peercode.branch.*;
import vn.peercode.session.MetadataWire;

/** Immutable inputs; each lifecycle update retains the same frozen checkpoint list. */
public record IntegrationRun(String id,long generation,String inputKey,String status,String target,String commit,
 Path repository,List<BranchCheckpoint> inputs,int completed,List<String> conflicts,List<String> pairwise,String message,long created){
 public IntegrationRun {
  UUID.fromString(id);new vn.peercode.domain.model.ContentHash(inputKey);
  inputs=List.copyOf(inputs);conflicts=List.copyOf(conflicts);pairwise=List.copyOf(pairwise);
  Objects.requireNonNull(repository);Objects.requireNonNull(target);Objects.requireNonNull(commit);Objects.requireNonNull(message);
  if(generation<1||created<0||inputs.isEmpty()||inputs.size()>8||inputs.stream().map(BranchCheckpoint::sourceKey).distinct().count()!=inputs.size()||completed<0||completed>inputs.size()||
    !Set.of("RUNNING","CLEAN","CONFLICT","BLOCKED","WAITING_ARTIFACT","INTERRUPTED").contains(status))throw new IllegalArgumentException("Invalid integration state");
  if(!RepositoryIntegrationEngine.inputKey(inputs).equals(inputKey))throw new IllegalArgumentException("Frozen input key mismatch");
 }
 public Map<String,String> fields(){
  var m=new LinkedHashMap<String,String>();
  m.put("id",id);m.put("generation",Long.toString(generation));m.put("inputKey",inputKey);m.put("state",status);
  m.put("target",target);m.put("commit",commit);m.put("repository",repository.toString());m.put("count",Integer.toString(inputs.size()));
  m.put("completed",Integer.toString(completed));m.put("conflicts",String.join("\n",conflicts));
  m.put("pairwise",String.join("\n",pairwise));m.put("message",message);m.put("created",Long.toString(created));
  for(int i=0;i<inputs.size();i++){String p="c"+i+".";inputs.get(i).fields().forEach((k,v)->m.put(p+k,v));}
  return m;
 }
 public static IntegrationRun from(Map<String,String> m)throws IOException{
  try{
   UUID.fromString(m.get("id"));int count=Integer.parseInt(m.get("count"));if(count<1||count>8)throw new IllegalArgumentException();
   var inputs=new ArrayList<BranchCheckpoint>();
   for(int i=0;i<count;i++){String p="c"+i+".";var c=new LinkedHashMap<String,String>();
    for(var e:m.entrySet())if(e.getKey().startsWith(p))c.put(e.getKey().substring(p.length()),e.getValue());inputs.add(BranchCheckpoint.from(c));}
   return new IntegrationRun(m.get("id"),Long.parseLong(m.get("generation")),m.get("inputKey"),m.get("state"),m.get("target"),m.get("commit"),Path.of(m.get("repository")),
    List.copyOf(inputs),Integer.parseInt(m.get("completed")),lines(m.get("conflicts")),lines(m.get("pairwise")),m.get("message"),Long.parseLong(m.get("created")));
  }catch(RuntimeException e){throw new IOException("Invalid integration manifest",e);}
 }
 private static List<String> lines(String s){return s==null||s.isEmpty()?List.of():List.of(s.split("\n"));}
 public IntegrationRun state(String status,String target,String commit,int completed,List<String> conflicts,List<String> pairwise,String message){
  return new IntegrationRun(id,generation,inputKey,status,target,commit,repository,inputs,completed,List.copyOf(conflicts),List.copyOf(pairwise),message,created);
 }
 public void save()throws IOException{
  Path dir=repository.getParent();Files.createDirectories(dir);Path temp=dir.resolve("manifest.tmp");
  Files.write(temp,MetadataWire.encode(fields()));Files.move(temp,dir.resolve("manifest.bin"),StandardCopyOption.REPLACE_EXISTING);
  Files.writeString(dir.resolve("report.md"),markdown(false));
 }
 public String markdown(boolean stale){
  var s=new StringBuilder("# PeerCode — Tích hợp nhánh\n\n");
  s.append("Run: ").append(id).append("\n\n").append("Trạng thái: **").append(status).append("**").append(stale?" · Có input mới":"").append("\n\n");
  s.append("Mốc tổ tiên chung: ").append(target).append("\n\n").append("Commit kết quả/prefix: ").append(commit).append("\n\n");
  s.append("Đã tích hợp: ").append(completed).append("/").append(inputs.size()).append("\n\n");
  s.append("| Peer | Nhánh | HEAD thật | Checkpoint | Phạm vi | Kết quả |\n|---|---|---|---|---|---|\n");
  for(int i=0;i<inputs.size();i++){var c=inputs.get(i);s.append("| ").append(escape(c.name())).append(" | ").append(escape(c.branch())).append(" | ").append(c.head()).append(" | ").append(c.tip())
   .append(" | ").append(escape(c.coverage())).append(" | ").append(i<completed?"Đã ghép":i==completed&&status.equals("CONFLICT")?"Conflict":"Chưa ghép").append(" |\n");}
  s.append("\n## Conflict\n\n");for(String p:conflicts)s.append("- ").append(escape(p)).append("\n");
  s.append("\n## Preflight từng cặp\n\n");for(String p:pairwise)s.append("- ").append(escape(p)).append("\n");
  s.append("\n").append(escape(message)).append("\n\nKhông chạy build hoặc kiểm tra tương thích API. Merge sạch chỉ xác nhận phép merge Git.\n");
  return s.toString();
 }
 public String html(boolean stale,boolean snapshotAvailable){
  StringBuilder out=new StringBuilder("<!doctype html><html lang=\"vi\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>PeerCode · Lượt ").append(generation).append("</title>")
   .append("<style>body{font:16px/1.6 system-ui,sans-serif;max-width:1100px;margin:36px auto;padding:0 24px;color:#17212b}h1,h2{line-height:1.25}section{margin:24px 0;padding:18px;border:1px solid #d9e1e8;border-radius:12px}dl{display:grid;grid-template-columns:180px 1fr;gap:8px;margin:0}dt{font-weight:650}dd{margin:0;overflow-wrap:anywhere}table{width:100%;border-collapse:collapse}th,td{text-align:left;padding:9px;border-bottom:1px solid #d9e1e8;vertical-align:top;overflow-wrap:anywhere}code{font-size:.9em;overflow-wrap:anywhere}.notice{background:#fff7df;padding:12px;border-radius:8px}@media print{body{margin:0 auto}section{break-inside:avoid}}</style></head><body>")
   .append("<h1>PeerCode · Tích hợp nhánh</h1><section><h2>Tóm tắt lượt #").append(generation).append("</h2><dl>")
   .append("<dt>Trạng thái</dt><dd>").append(escapeHtml(statusLabel(status))).append(" ( ").append(escapeHtml(status)).append(" )").append(stale?" · Có checkpoint mới đang chờ":"").append("</dd>")
   .append("<dt>Thời gian</dt><dd>").append(java.time.Instant.ofEpochMilli(created).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss z"))).append("</dd>")
   .append("<dt>Nguồn đã ghép</dt><dd>").append(completed).append(" / ").append(inputs.size()).append("</dd><dt>Mốc chung</dt><dd><code>").append(escapeHtml(target)).append("</code></dd>")
   .append("<dt>Commit kết quả</dt><dd><code>").append(escapeHtml(commit)).append("</code></dd><dt>Mã lượt</dt><dd><code>").append(escapeHtml(id)).append("</code></dd>")
   .append("<dt>Snapshot</dt><dd>").append(snapshotAvailable?"Còn trong cache":"Đã được dọn; metadata lịch sử vẫn còn").append("</dd></dl></section>")
   .append("<section><h2>Nguồn</h2><table><thead><tr><th>Peer</th><th>Nhánh</th><th>HEAD</th><th>Checkpoint</th><th>Phạm vi</th><th>Kết quả</th></tr></thead><tbody>");
  for(int i=0;i<inputs.size();i++){var checkpoint=inputs.get(i);String result=i<completed?"Đã ghép":i==completed&&status.equals("CONFLICT")?"Cần xử lý conflict":"Chưa ghép";
   out.append("<tr><td>").append(escapeHtml(checkpoint.name())).append("</td><td>").append(escapeHtml(checkpoint.branch())).append("</td><td><code>").append(escapeHtml(checkpoint.head().substring(0,12))).append("</code></td><td><code>").append(escapeHtml(checkpoint.tip().substring(0,12))).append("</code></td><td>").append(escapeHtml(checkpoint.coverage())).append("</td><td>").append(result).append("</td></tr>");}
  out.append("</tbody></table></section><section><h2>File conflict (").append(conflicts.size()).append(")</h2>");
  if(conflicts.isEmpty())out.append("<p>Không có file conflict được lưu trong lượt này.</p>");else{out.append("<ul>");for(String path:conflicts)out.append("<li><code>").append(escapeHtml(path)).append("</code></li>");out.append("</ul>");}
  out.append("</section>");
  if(!pairwise.isEmpty()){out.append("<section><h2>Đối chiếu từng cặp nguồn</h2><ul>");for(String item:pairwise)out.append("<li>").append(escapeHtml(item)).append("</li>");out.append("</ul></section>");}
  out.append("<section><h2>Thông điệp</h2><p>").append(escapeHtml(message)).append("</p><p class=\"notice\">Báo cáo xác nhận kết quả merge Git; không chạy build hoặc kiểm tra tương thích API. Không tự commit hay push vào repository làm việc.</p></section></body></html>");
  return out.toString();
 }
 private static String statusLabel(String value){return switch(value){case "CLEAN"->"Sạch";case "CONFLICT"->"Có conflict";case "BLOCKED"->"Chưa hoàn tất";case "WAITING_ARTIFACT"->"Đang chờ peer";case "INTERRUPTED"->"Bị gián đoạn";default->"Đang chạy";};}
 private static String escapeHtml(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
 private static String escape(String s){return s.replace("|","\\|").replace("\r"," ").replace("\n"," ");}
}
