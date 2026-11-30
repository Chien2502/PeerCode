package vn.peercode.conflict;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import org.eclipse.jgit.diff.*;
import org.eclipse.jgit.merge.*;

/** Raw UTF-8 snapshots; null means absence, never an empty file. */
public final class ThreeWayMerge {
    public enum Kind { CLEAN, TEXT_CONFLICT, ADD_ADD, DELETE_MODIFY, BINARY, LARGE_TEXT }
    public record Result(Kind kind,byte[] candidate) {
        public boolean clean(){return kind==Kind.CLEAN;}
    }
    public Result merge(byte[] base,byte[] local,byte[] remote)throws IOException{
        if(Arrays.equals(local,remote))return new Result(Kind.CLEAN,local);
        if(Arrays.equals(base,local))return new Result(Kind.CLEAN,remote);
        if(Arrays.equals(base,remote))return new Result(Kind.CLEAN,local);
        if(local==null||remote==null)return new Result(Kind.DELETE_MODIFY,null);
        if(!text(local)||!text(remote)||(base!=null&&!text(base)))return new Result(Kind.BINARY,null);
        if(local.length>1024*1024||remote.length>1024*1024||(base!=null&&base.length>1024*1024))return new Result(Kind.LARGE_TEXT,null);
        var merged=new MergeAlgorithm().merge(RawTextComparator.DEFAULT,new RawText(base==null?new byte[0]:base),new RawText(local),new RawText(remote));
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        new MergeFormatter().formatMergeDiff3(output,merged,List.of("BASE","LOCAL","REMOTE"),StandardCharsets.UTF_8);
        Kind kind=base==null?Kind.ADD_ADD:merged.containsConflicts()?Kind.TEXT_CONFLICT:Kind.CLEAN;
        return new Result(kind,output.toByteArray());
    }
    private static boolean text(byte[] bytes){
        for(byte b:bytes)if(b==0)return false;
        try{StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes));return true;}
        catch(CharacterCodingException e){return false;}
    }
}
