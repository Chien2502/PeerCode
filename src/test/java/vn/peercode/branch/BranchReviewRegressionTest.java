package vn.peercode.branch;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.integration.*;
import vn.peercode.runtime.*;
import vn.peercode.session.SessionAdvertisement;
import vn.peercode.session.MetadataWire;

class BranchReviewRegressionTest {
    @TempDir Path dir;
    private Path init(String name) throws Exception {
        Path root=dir.resolve(name);
        try(var git=Git.init().setDirectory(root.toFile()).call()) {
            Files.writeString(root.resolve(".gitattributes"),"* -text\n");Files.writeString(root.resolve("hello.txt"),"base\n");BranchInspectionTest.commit(git,"base");
        }
        return root;
    }
    @Test void frozenInputsAreImmutableAndOrderIndependentAndRejectCorruptProgress() throws Exception {
        Path root=init("source");var capture=new CheckpointCaptureService(root,dir.resolve("cache"),BranchWorkspaceInspector.hash("A"),"A");var first=capture.capture();
        Files.writeString(root.resolve("hello.txt"),"draft\n");var draft=capture.capture();
        var second=new BranchCheckpoint(draft.id(),BranchWorkspaceInspector.hash("B"),draft.workspace(),"B",draft.branch(),draft.head(),draft.tip(),draft.hash(),draft.size(),draft.generation(),draft.captured(),draft.coverage());
        assertEquals(RepositoryIntegrationEngine.inputKey(List.of(first,second)),RepositoryIntegrationEngine.inputKey(List.of(second,first)));
        var inputs=new ArrayList<>(List.of(first));
        var run=new IntegrationRun(UUID.randomUUID().toString(),1,RepositoryIntegrationEngine.inputKey(inputs),"RUNNING","","",dir.resolve("runs/repository"),inputs,0,new ArrayList<>(),new ArrayList<>(),"fixture",1);
        inputs.clear();assertEquals(List.of(first),run.inputs());assertThrows(UnsupportedOperationException.class,()->run.inputs().clear());
        var fields=new LinkedHashMap<>(run.fields());fields.put("completed","99");assertThrows(java.io.IOException.class,()->IntegrationRun.from(fields));
        fields.put("completed","0");fields.put("inputKey",BranchWorkspaceInspector.hash("different"));assertThrows(java.io.IOException.class,()->IntegrationRun.from(fields));
    }
    @Test void wideConflictsFitWireBudgetAndRetainAllUnresolvedPathsInGitIndex() throws Exception {
        Path base=init("base");String prefix=String.join("/",Collections.nCopies(5,"directory-"+"x".repeat(100)))+"/";
        try(var git=Git.open(base.toFile())) {
            Files.createDirectories(base.resolve(prefix));
            for(int i=0;i<350;i++)Files.writeString(base.resolve(prefix+"file-"+i+"-"+"y".repeat(90)+".txt"),"base\n");
            BranchInspectionTest.commit(git,"wide base");
        }
        Path a=dir.resolve("a"),b=dir.resolve("b");
        for(Path root:List.of(a,b))try(var git=Git.cloneRepository().setURI(base.toString()).setDirectory(root.toFile()).call()) {
            for(int i=0;i<350;i++)Files.writeString(root.resolve(prefix+"file-"+i+"-"+"y".repeat(90)+".txt"),root.getFileName()+"\n");
            BranchInspectionTest.commit(git,"change "+root.getFileName());
        }
        var ac=new CheckpointCaptureService(a,dir.resolve("ac"),BranchWorkspaceInspector.hash("A"),"A");var bc=new CheckpointCaptureService(b,dir.resolve("bc"),BranchWorkspaceInspector.hash("B"),"B");
        var ca=ac.capture();var cb=bc.capture();var engine=new RepositoryIntegrationEngine();
        var run=engine.integrate(dir.resolve("runs"),List.of(ca,cb),c->c.id().equals(ca.id())?ac.artifact(c):bc.artifact(c),"https://github.com/test/demo.git",1);
        assertEquals("CONFLICT",run.status(),run.message());assertFalse(run.conflicts().isEmpty());assertTrue(run.conflicts().size()<256);
        assertEquals(run,IntegrationRun.from(MetadataWire.decode(MetadataWire.encode(run.fields()))));
        try(var git=Git.open(run.repository().toFile())){assertEquals(350,git.status().call().getConflicting().size());}
        var next=engine.resolve(run,run.conflicts().getFirst(),"resolved\n".getBytes());assertEquals("CONFLICT",next.status());
        try(var git=Git.open(next.repository().toFile())){assertEquals(349,git.status().call().getConflicting().size());}
    }
    @Test void previewPublicationFailureRetriesAutomaticallyAfterCacheRepair() throws Exception {
        Path root=init("source");String url="https://github.com/test/retry-"+dir.getFileName()+".git";
        var state=new BranchWorkspaceInspector().inspect(root);
        Path cache=Path.of(System.getenv().getOrDefault("LOCALAPPDATA",System.getProperty("user.home")),"PeerCode","branches",state.workspaceId());Files.createDirectories(cache);
        Path blocked=cache.resolve("previews");Files.writeString(blocked,"injected filesystem fault");
        try(var head=BranchIntegrationRuntime.create(root,url,"Head")) {
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while(head.activity().stream().noneMatch(s->s.contains("sẽ thử lại"))&&System.nanoTime()<end)Thread.sleep(100);
            assertTrue(head.activity().stream().anyMatch(s->s.contains("sẽ thử lại")),head.activity().toString());
            assertFalse(head.integrationIssue().isBlank());assertTrue(head.report().contains("Lỗi nền"));
            assertNotNull(head.latest());long previous=head.latest().generation();Files.delete(blocked);
            end=System.nanoTime()+TimeUnit.SECONDS.toNanos(23);
            while((head.latest().generation()<=previous||head.busy())&&System.nanoTime()<end){head.tick();Thread.sleep(150);}
            assertTrue(head.latest().generation()>previous,head.activity().toString());assertEquals("CLEAN",head.latest().status());
            assertTrue(Files.isRegularFile(cache.resolve("previews").resolve(head.latest().id()+".bundle")));
            assertEquals("",head.integrationIssue());
        }
    }
    @Test void corruptLegacyBindingDoesNotRetainWorkspaceLock() throws Exception {
        Path root=init("legacy");Files.createDirectories(root.resolve(".peercode"));Files.writeString(root.resolve(".peercode/binding.bin"),"corrupt");
        assertThrows(java.io.IOException.class,()->PeerRuntime.create(root,"Head","127.0.0.1",0,0,0));
        Files.delete(root.resolve(".peercode/binding.bin"));
        try(var head=PeerRuntime.create(root,"Head","127.0.0.1",0,0,0)){assertNotNull(head.id());}
    }

    @Test void conflictReviewPinsRunWhilePeerPublishesAndThenStartsLatestInputs() throws Exception {
        Path base=init("review-base"),hostRoot=dir.resolve("review-host"),guestRoot=dir.resolve("review-guest");
        String url="https://github.com/test/review-"+dir.getFileName()+".git";
        try(var original=Git.open(base.toFile())) {
            var config=original.getRepository().getConfig();config.setString("remote","origin","url",url);config.save();
        }
        try(var git=Git.cloneRepository().setURI(base.toString()).setDirectory(hostRoot.toFile()).call()) {
            var config=git.getRepository().getConfig();config.setString("remote","origin","url",url);config.save();
            Files.writeString(hostRoot.resolve("hello.txt"),"host version\n");BranchInspectionTest.commit(git,"host change");
        }
        try(var git=Git.cloneRepository().setURI(base.toString()).setDirectory(guestRoot.toFile()).call()) {
            var config=git.getRepository().getConfig();config.setString("remote","origin","url",url);config.save();
            Files.writeString(guestRoot.resolve("hello.txt"),"guest version\n");BranchInspectionTest.commit(git,"guest change");
        }
        try(var head=BranchIntegrationRuntime.create(hostRoot,url,"Head")) {
            var ad=head.advertisement();var loop=new SessionAdvertisement(ad.session(),ad.name(),ad.head(),ad.repositoryKey(),ad.pin(),List.of("127.0.0.1"),ad.controlPort(),ad.dataPort(),ad.bootstrapPort(),ad.joinMode(),ad.generation(),ad.seen());
            try(var guest=BranchIntegrationRuntime.join(guestRoot,loop,"Guest")) {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);
                while(System.nanoTime()<deadline) {
                    head.tick();guest.tick();
                    if(head.latest()!=null&&"CONFLICT".equals(head.latest().status())&&!head.busy())break;
                    Thread.sleep(100);
                }
                assertNotNull(head.latest());assertEquals("CONFLICT",head.latest().status(),head.report());
                var old=head.latest();String path=old.conflicts().getFirst();
                var review=head.beginConflictReview(old.id(),path);var view=head.conflictPreview(review);
                assertTrue(old.inputs().stream().anyMatch(c->c.name().equals(view.incomingSource())&&c.branch().equals(view.incomingBranch())));
                Files.writeString(guestRoot.resolve("hello.txt"),"guest newer saved code\n");guest.tick();head.tick();
                assertTrue(head.stale());assertEquals(old.id(),head.latest().id(),"The open conflict must stay on its frozen run");
                head.resolve(review,"resolved for pinned run\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));review.close();
                deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);
                while(System.nanoTime()<deadline&&(head.latest().id().equals(old.id())||head.busy())){head.tick();Thread.sleep(100);}
                assertNotEquals(old.id(),head.latest().id(),"Closing the review should integrate the newer checkpoint");
                assertEquals(2,head.latest().inputs().size());
                assertFalse(head.stale(),head.report());
            }
        }
    }
}
