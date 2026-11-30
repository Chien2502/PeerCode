package vn.peercode.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import vn.peercode.session.MetadataWire;

/** Bounded per-user project shortcuts; stores paths and public repository URLs only. */
public final class RecentProjectsStore {
    public static final int LIMIT = 8;
    public record Project(String folder,String repositoryUrl,String peerName) {
        public Project { Objects.requireNonNull(folder);repositoryUrl=Objects.toString(repositoryUrl,"");peerName=Objects.toString(peerName,""); }
    }
    private final Path file;
    public RecentProjectsStore(Path file)throws IOException {
        this.file=file.toAbsolutePath().normalize();Path parent=this.file.getParent();if(parent==null)throw new IOException("Preferences need a parent folder");
        Files.createDirectories(parent);Path real=parent.toRealPath();
        if(Files.isSymbolicLink(parent)||!real.equals(parent))throw new IOException("Preferences folder link blocked");
        if(Files.isSymbolicLink(this.file))throw new IOException("Preferences file link blocked");
    }
    public static RecentProjectsStore local()throws IOException {
        Path base=Path.of(System.getenv().getOrDefault("LOCALAPPDATA",System.getProperty("user.home")));
        return new RecentProjectsStore(base.resolve("PeerCode").resolve("recent-projects.bin"));
    }
    public synchronized List<Project> load()throws IOException {
        if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS))return List.of();
        if(Files.isSymbolicLink(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>MetadataWire.MAX_FRAME)throw new IOException("Invalid recent projects file");
        Map<String,String> values=MetadataWire.decode(Files.readAllBytes(file));
        int count;try{count=Integer.parseInt(values.getOrDefault("count","0"));}catch(NumberFormatException e){throw new IOException("Invalid recent project count",e);}
        if(count<0||count>LIMIT)throw new IOException("Invalid recent project count");
        List<Project> result=new ArrayList<>();
        for(int i=0;i<count;i++){String prefix="p"+i+".";String folder=values.get(prefix+"folder");if(folder==null||folder.length()>4096)continue;
            String url=values.getOrDefault(prefix+"url","");String name=values.getOrDefault(prefix+"name","");
            if(url.length()<=2048&&name.length()<=80)result.add(new Project(folder,url,name));
        }
        return List.copyOf(result);
    }
    public synchronized void remember(Path folder,String repositoryUrl,String peerName)throws IOException {
        String normalized=folder.toAbsolutePath().normalize().toString();if(normalized.length()>4096||repositoryUrl.length()>2048||peerName.length()>80)throw new IOException("Recent project data exceeds limit");
        String key=normalized.toLowerCase(Locale.ROOT);List<Project> next=new ArrayList<>();next.add(new Project(normalized,repositoryUrl,peerName));
        for(Project project:load())if(!project.folder().toLowerCase(Locale.ROOT).equals(key)&&next.size()<LIMIT)next.add(project);
        var values=new LinkedHashMap<String,String>();values.put("count",Integer.toString(next.size()));
        for(int i=0;i<next.size();i++){var project=next.get(i);String prefix="p"+i+".";values.put(prefix+"folder",project.folder());values.put(prefix+"url",project.repositoryUrl());values.put(prefix+"name",project.peerName());}
        byte[] bytes=MetadataWire.encode(values);Path temp=file.resolveSibling(file.getFileName()+"."+java.util.UUID.randomUUID()+".tmp");
        try{Files.write(temp,bytes,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
            try{Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(java.nio.file.AtomicMoveNotSupportedException e){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temp);}
    }
}
