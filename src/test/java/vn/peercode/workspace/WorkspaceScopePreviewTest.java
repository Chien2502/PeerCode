package vn.peercode.workspace;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceScopePreviewTest {
    @TempDir Path root;
    @Test void previewUsesSharingPolicyWithoutCreatingAnyState() throws Exception {
        Files.createDirectories(root.resolve("src"));Files.writeString(root.resolve("src/App.java"),"class App {}");
        Files.createDirectories(root.resolve("node_modules"));Files.writeString(root.resolve("node_modules/generated.js"),"generated");
        Files.writeString(root.resolve(".env"),"local");Files.writeString(root.resolve("ignored.txt"),"excluded");Files.writeString(root.resolve(".peercodeignore"),"ignored.txt\n");
        List<String> before;try(var files=Files.walk(root)){before=files.map(Path::toString).sorted().toList();}
        var preview=new WorkspaceScopePreview().inspect(root);
        assertEquals(List.of("src/App.java"),preview.stream().map(WorkspaceScopePreview.Entry::path).toList());
        assertFalse(Files.exists(root.resolve(".peercode")));
        try(var files=Files.walk(root)){assertEquals(before,files.map(Path::toString).sorted().toList());}
    }
}
