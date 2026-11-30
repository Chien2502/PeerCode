package vn.peercode.workspace;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import vn.peercode.domain.model.RelativeProjectPath;

/** An advisory list without creating metadata, blobs, a database or a workspace lock. */
public final class WorkspaceScopePreview {
    public record Entry(String path, long size) {}
    public List<Entry> inspect(Path selected) throws IOException {
        Path root=selected.toRealPath();var policy=ProjectFilePolicy.load(root);var entries=new ArrayList<Entry>();
        Files.walkFileTree(root,new SimpleFileVisitor<>() {
            public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attributes)throws IOException {
                if(!dir.equals(root)) {
                    var path=relative(dir);
                    if(!policy.includesDirectory(path)||attributes.isSymbolicLink()||attributes.isOther()||!dir.toRealPath().equals(dir.toAbsolutePath().normalize()))return FileVisitResult.SKIP_SUBTREE;
                    if(Files.exists(dir.resolve(".git")))throw new IOException("Nested Git repository: "+path.value());
                }
                return FileVisitResult.CONTINUE;
            }
            public FileVisitResult visitFile(Path file,BasicFileAttributes attributes)throws IOException {
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Đã hủy xem phạm vi");
                if(attributes.isRegularFile()&&policy.includes(relative(file))) {
                    if(entries.size()>=10000)throw new IOException("Phạm vi vượt 10000 files");
                    entries.add(new Entry(relative(file).value(),attributes.size()));
                }
                return FileVisitResult.CONTINUE;
            }
            private RelativeProjectPath relative(Path file) { return new RelativeProjectPath(root.relativize(file).toString().replace('\\','/')); }
        });
        return entries.stream().sorted(Comparator.comparing(Entry::path)).toList();
    }
}
