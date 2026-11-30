package vn.peercode.branch;
import java.io.IOException;
import java.util.*;
import org.eclipse.jgit.lib.ObjectId;
import vn.peercode.domain.model.ContentHash;
import vn.peercode.session.MetadataWire;

public record BranchCheckpoint(String id, String owner, String workspace, String name, String branch,
        String head, String tip, String hash, long size, long generation, long captured, String coverage) {
 public BranchCheckpoint {
  new ContentHash(id); new ContentHash(owner); new ContentHash(workspace); new ContentHash(hash);
  ObjectId.fromString(head); ObjectId.fromString(tip);
  if(name==null||name.length()>80||branch==null||branch.isBlank()||branch.length()>256||coverage.length()>512||
     size<0||size>vn.peercode.bootstrap.GitBundleService.MAX_BUNDLE||generation<1||captured<0)
   throw new IllegalArgumentException("Invalid checkpoint");
 }
 public String sourceKey(){return BranchWorkspaceInspector.hash(owner+workspace);}
 public Map<String,String> fields(){
  return Map.ofEntries(Map.entry("id",id),Map.entry("owner",owner),Map.entry("workspace",workspace),
   Map.entry("name",name),Map.entry("branch",branch),Map.entry("head",head),Map.entry("tip",tip),
   Map.entry("hash",hash),Map.entry("size",Long.toString(size)),Map.entry("generation",Long.toString(generation)),
   Map.entry("captured",Long.toString(captured)),Map.entry("coverage",coverage));
 }
 public static BranchCheckpoint from(Map<String,String> m)throws IOException {
  try{return new BranchCheckpoint(m.get("id"),m.get("owner"),m.get("workspace"),m.get("name"),m.get("branch"),
   m.get("head"),m.get("tip"),m.get("hash"),Long.parseLong(m.get("size")),Long.parseLong(m.get("generation")),
   Long.parseLong(m.get("captured")),m.get("coverage"));}
  catch(RuntimeException e){throw new IOException("Invalid checkpoint metadata",e);}
 }
 public byte[] encode()throws IOException{return MetadataWire.encode(fields());}
}

