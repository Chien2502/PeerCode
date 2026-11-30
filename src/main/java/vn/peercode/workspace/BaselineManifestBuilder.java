package vn.peercode.workspace;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import vn.peercode.domain.model.ContentHash;
import vn.peercode.domain.model.RelativeProjectPath;
import vn.peercode.storage.BlobStore;
import vn.peercode.storage.StoredBlob;

/** Builds a baseline from regular local files and preserves each included snapshot in the blob store. */
public final class BaselineManifestBuilder {
    private final BlobStore blobStore;

    public BaselineManifestBuilder(BlobStore blobStore) {
        this.blobStore = blobStore;
    }

    public BaselineManifest build(Path projectRoot, ProjectFilePolicy policy) throws IOException {
        Path normalizedRoot = projectRoot.toRealPath();
        List<ManifestEntry> entries = new ArrayList<>();
        java.util.Set<String> casePaths = new java.util.HashSet<>();
        Files.walkFileTree(normalizedRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                if (!directory.equals(normalizedRoot)) {
                    if(!directory.toRealPath().equals(directory.toAbsolutePath().normalize()))return FileVisitResult.SKIP_SUBTREE;
                    if (Files.isSymbolicLink(directory)
                            || attributes.isOther()
                            || !policy.includesDirectory(toProtocolPath(normalizedRoot.relativize(directory)))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if (Files.exists(directory.resolve(".git"))) throw new IOException("Nested Git repository unsupported: "+normalizedRoot.relativize(directory));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (!attributes.isRegularFile() || Files.isSymbolicLink(file)) {
                    return FileVisitResult.CONTINUE;
                }
                RelativeProjectPath relativePath = toProtocolPath(normalizedRoot.relativize(file));
                if (!policy.includes(relativePath)) {
                    return FileVisitResult.CONTINUE;
                }
                StoredBlob blob = blobStore.store(file);
                BasicFileAttributes after = Files.readAttributes(file, BasicFileAttributes.class, java.nio.file.LinkOption.NOFOLLOW_LINKS);
                if (attributes.size()!=after.size() || !attributes.lastModifiedTime().equals(after.lastModifiedTime())
                    || !java.util.Objects.equals(attributes.fileKey(), after.fileKey())) throw new IOException("Baseline file changed during snapshot");
                if (blob.size()<1024) {
                    try (var input=blobStore.open(blob.hash())) {
                        String prefix=new String(input.readNBytes(150),java.nio.charset.StandardCharsets.UTF_8);
                        if(prefix.startsWith("version https://git-lfs.github.com/spec/v1"))throw new IOException("Unmaterialized LFS pointer: "+relativePath.value());
                    }
                }
                if (entries.size() >= 10000) throw new IOException("Project exceeds 10000 files.");
                if (!casePaths.add(relativePath.value().toLowerCase(java.util.Locale.ROOT))) throw new IOException("Case collision.");
                entries.add(new ManifestEntry(relativePath, blob.size(), blob.hash()));
                return FileVisitResult.CONTINUE;
            }
        });
        return BaselineManifest.fromUnsorted(entries);
    }

    private static RelativeProjectPath toProtocolPath(Path relativePath) {
        String portable = relativePath.toString().replace('\\', '/');
        return new RelativeProjectPath(portable);
    }
}
