package vn.peercode.conflict;
import java.io.*;
import java.util.*;
import vn.peercode.domain.model.*;
import vn.peercode.sync.*;
public final class ConflictService {
    public record Preview(RelativeProjectPath path,FileHead remoteHead,ContentHash localHash,byte[] base,byte[] local,byte[] remote,ThreeWayMerge.Result result,byte[] retainedCandidate){}
    private final WorkspaceEngine workspace;
    public ConflictService(WorkspaceEngine workspace){this.workspace=workspace;}
    public Preview preview(RelativeProjectPath path)throws IOException{
        var state=workspace.state(path);ContentHash actual=workspace.working(path);
        byte[] base=state.applied().exists()?workspace.read(state.applied().contentHash()):null;
        byte[] local=actual==null?null:workspace.read(actual);
        byte[] remote=state.known().head().exists()?workspace.read(state.known().head().contentHash()):null;
        var result=new ThreeWayMerge().merge(base,local,remote);
        var previous=workspace.conflict(path);
        byte[] retained=previous.containsKey("candidate")?workspace.read(new ContentHash(previous.get("candidate"))):null;
        if(!result.clean()){
            Map<String,String> record=new LinkedHashMap<>(previous);
            record.putAll(Map.of("kind",result.kind().name(),"base",state.applied().exists()?state.applied().contentHash().value():"",
            "local",actual==null?"":actual.value(),"remote",state.known().head().exists()?state.known().head().contentHash().value():"",
            "revision",Long.toString(state.known().head().revision().value())));
            workspace.recordConflict(path,record);
        }
        return new Preview(path,state.known().head(),actual,base,local,remote,result,retained);
    }
    public void resolve(Preview preview,byte[] chosenBytes)throws IOException{
        workspace.resolve(preview.path(),chosenBytes,preview.localHash(),preview.remoteHead());
    }
}
