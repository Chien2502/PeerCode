package vn.peercode.storage;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecentProjectsStoreTest {
    @TempDir Path dir;
    @Test void storesRecentProjectsAcrossRestartsAndMovesReopenedFolderToFront()throws Exception {
        Path file=dir.resolve("preferences.bin");var store=new RecentProjectsStore(file);
        for(int i=0;i<10;i++)store.remember(dir.resolve("project-"+i),"https://github.com/test/"+i,"Peer "+i);
        store.remember(dir.resolve("project-4"),"https://github.com/test/updated","My machine");
        var reopened=new RecentProjectsStore(file);var projects=reopened.load();
        assertEquals(RecentProjectsStore.LIMIT,projects.size());assertEquals(dir.resolve("project-4").toAbsolutePath().normalize().toString(),projects.getFirst().folder());
        assertEquals("https://github.com/test/updated",projects.getFirst().repositoryUrl());assertFalse(projects.stream().anyMatch(p->p.folder().endsWith("project-0")));
    }
}
