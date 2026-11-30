package vn.peercode.integration;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.peercode.branch.BranchCheckpoint;
import vn.peercode.branch.BranchWorkspaceInspector;

class IntegrationRunHtmlReportTest {
    @Test void reportEscapesPeerSuppliedContentAndShowsStructuredRunDetails() {
        String hash=BranchWorkspaceInspector.hash("fixture");
        String commit="0123456789abcdef0123456789abcdef01234567";
        var checkpoint=new BranchCheckpoint(hash,hash,hash,"<img src=x onerror=alert(1)>","feature/report",
                commit,commit,hash,1,1,1,"src/<script>");
        var run=new IntegrationRun(UUID.randomUUID().toString(),1,RepositoryIntegrationEngine.inputKey(List.of(checkpoint)),
                "CONFLICT","main",commit,Path.of("run/repository"),List.of(checkpoint),0,
                List.of("src/<script>alert(1)</script>.java"),List.of("A < B & C"),"Review <this> & keep it safe",1);

        String html=run.html(false,true);

        assertTrue(html.contains("<table>"));
        assertTrue(html.contains("<h2>File conflict (1)</h2>"));
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;"));
        assertTrue(html.contains("src/&lt;script&gt;"));
        assertTrue(html.contains("src/&lt;script&gt;alert(1)&lt;/script&gt;.java"));
        assertTrue(html.contains("A &lt; B &amp; C"));
        assertTrue(html.contains("Review &lt;this&gt; &amp; keep it safe"));
        assertFalse(html.contains("<img src=x"));
        assertFalse(html.contains("<script>"));
    }
}
