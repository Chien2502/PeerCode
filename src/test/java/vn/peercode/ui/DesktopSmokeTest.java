package vn.peercode.ui;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.stage.*;
import vn.peercode.PeerCodeApplication;

class DesktopSmokeTest {
    @TempDir Path dir;
    private static <T> T fx(Callable<T> action) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> { try { result.complete(action.call()); } catch (Throwable e) { result.completeExceptionally(e); } });
        return result.get(10, TimeUnit.SECONDS);
    }
    private static void await(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(100);
        assertTrue(condition.getAsBoolean(), "Desktop state did not settle");
    }
    private static boolean visible(Node node) {
        for (Node n = node; n != null; n = n.getParent()) if (!n.isVisible()) return false;
        return true;
    }
    private static Stage helpWindow() {
        return (Stage) Window.getWindows().stream().filter(w -> w instanceof Stage s && s.isShowing()
            && s.getTitle().equals("Hướng dẫn sử dụng PeerCode")).findFirst().orElseThrow();
    }
    private static void capture(Scene scene, String filename) throws Exception {
        scene.getRoot().applyCss(); scene.getRoot().layout();
        var pixels = scene.snapshot(null);
        var image = new BufferedImage((int) pixels.getWidth(), (int) pixels.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) image.setRGB(x, y, pixels.getPixelReader().getArgb(x, y));
        Files.createDirectories(Path.of("target/qa")); ImageIO.write(image, "png", Path.of("target/qa", filename).toFile());
    }
    @Test void twoPageDesktopSupportsCancelConnectRealIntegrationAndBothModes() throws Exception {
        Platform.startup(() -> {}); Platform.setImplicitExit(false);
        var application = new PeerCodeApplication(); Stage stage = fx(() -> { var window = new Stage(); application.start(window); return window; });
        Path source = dir.resolve("source"); String url = "https://github.com/test/ui-" + dir.getFileName() + ".git";
        try {
            fx(() -> {
                var tabs = (TabPane) stage.getScene().lookup("#mainTabs"); assertEquals(2, tabs.getTabs().size());
                assertEquals(java.util.List.of("Phiên làm việc", "Kết quả"), tabs.getTabs().stream().map(Tab::getText).toList());
                @SuppressWarnings("unchecked") var mode = (ComboBox<String>) stage.getScene().lookup("#sessionMode");
                mode.setValue("Đồng bộ workspace"); assertEquals(2, tabs.getTabs().size());
                mode.setValue("Tích hợp các nhánh"); stage.getScene().getRoot().applyCss(); stage.getScene().getRoot().layout();
                assertNotNull(stage.getScene().getAccelerators().get(new KeyCodeCombination(KeyCode.F1)));
                ((Hyperlink) stage.getScene().lookup("#openHelp")).fire();
                Stage help = helpWindow(); capture(help.getScene(), "help-start.png");
                TextField search = (TextField) help.getScene().lookup("#helpSearch");
                @SuppressWarnings("unchecked") var helpTopics = (ListView<UserGuide.Topic>) help.getScene().lookup("#helpTopics");
                search.setText("mat ket noi");
                assertTrue(helpTopics.getItems().stream().anyMatch(t -> t.id().equals("troubleshooting")));
                search.setText("zzzz-no-such-topic-987"); assertTrue(helpTopics.getItems().isEmpty());
                assertTrue(help.getScene().lookup("#helpArticle").lookupAll(".label").stream()
                    .anyMatch(n -> n instanceof Label l && l.getText().equals("Chưa tìm thấy nội dung")));
                search.clear(); helpTopics.getSelectionModel().select(UserGuide.topic("conflicts"));
                capture(help.getScene(), "help-conflicts.png");
                ((Button) help.getScene().lookup("#helpNavigate")).fire();
                assertEquals(1, tabs.getSelectionModel().getSelectedIndex());
                assertEquals("Mở phiên", ((Button) stage.getScene().lookup("#mainAction")).getText(), "Reading help must never open a session");
                stage.getScene().getAccelerators().get(new KeyCodeCombination(KeyCode.F1)).run();
                assertSame(help, helpWindow(), "F1 must reuse the help window");
                assertTrue(((ScrollPane) help.getScene().lookup("#helpArticleScroll")).isFitToWidth());
                ((Button) ((DialogPane) help.getScene().getRoot()).lookupButton(ButtonType.CLOSE)).fire();
                tabs.getSelectionModel().selectFirst();
                long count = stage.getScene().getRoot().lookupAll(".button").stream().filter(DesktopSmokeTest::visible).count(); assertEquals(3, count, "Only browse, open and LAN buttons should be visible before connection");
                ((Button) stage.getScene().lookup("#mainAction")).fire(); assertTrue(stage.getScene().getRoot().lookupAll(".notice").stream().anyMatch(n -> n instanceof Label l && l.getText().contains("Chọn thư mục")));
                capture(stage.getScene(), "desktop.png");
                stage.setWidth(820); stage.setHeight(600);
                ((Button) stage.getScene().lookup("#lanSessions")).fire();
                var lan = Window.getWindows().stream().filter(w -> w instanceof Stage s && s.getTitle().equals("Phiên trong LAN")).findFirst().orElseThrow();
                assertTrue(((Button) lan.getScene().lookup("#joinInvitation")).isDisabled()); capture(lan.getScene(), "invitations.png"); ((Stage) lan).hide(); return null;
            });
            Thread.sleep(200);
            fx(() -> {
                ((Hyperlink) stage.getScene().lookup("#openHelp")).fire();
                helpWindow().setWidth(720); helpWindow().setHeight(520); return null;
            });
            Thread.sleep(200);
            fx(() -> {
                Stage help=helpWindow(); capture(help.getScene(), "help-small.png");
                assertTrue(help.getScene().getWidth()<=720, "Help must actually resize before checking layout");
                assertFalse(help.getScene().lookup("#helpTopics").lookupAll(".scroll-bar").stream()
                    .anyMatch(n -> n instanceof ScrollBar bar && bar.getOrientation()==javafx.geometry.Orientation.HORIZONTAL && bar.isVisible()),
                    "Help topic names must wrap instead of requiring horizontal scrolling");
                var article=(ScrollPane)help.getScene().lookup("#helpArticleScroll"); article.setVvalue(1);
                capture(help.getScene(),"help-small-scrolled.png");
                var action=help.getScene().lookup("#helpNavigate");
                assertNotNull(action); assertFalse(action.isDisabled());
                ((Button)((DialogPane)help.getScene().getRoot()).lookupButton(ButtonType.CLOSE)).fire(); return null;
            });
            fx(() -> {
                capture(stage.getScene(), "desktop-small.png"); assertTrue(stage.getScene().getWidth()<=820, "Resize must have reached the actual scene");
                var open=stage.getScene().lookup("#mainAction");assertTrue(open.localToScene(open.getBoundsInLocal()).getMaxX()<=stage.getScene().getWidth());
                var browse=(Button)stage.getScene().lookup("#chooseFolder");assertTrue(browse.getWidth()>=browse.prefWidth(-1), "Folder button must not clip its label");
                var scroll=(ScrollPane)stage.getScene().lookup("#sessionScroll");assertTrue(scroll.getContent().getBoundsInLocal().getHeight()>scroll.getViewportBounds().getHeight(), "Small window must retain a scrollable peer list");
                scroll.setVvalue(1);capture(stage.getScene(), "desktop-small-scrolled.png");scroll.setVvalue(0);
                stage.setWidth(1080); stage.setHeight(760); return null;
            });
            try (var git = Git.init().setDirectory(source.toFile()).call()) {
                Files.writeString(source.resolve(".gitattributes"), "* -text\n"); Files.writeString(source.resolve("hello.txt"), "base\n");
                git.add().addFilepattern(".").call(); git.commit().setMessage("base").setAuthor("Test", "test@example.com").setCommitter("Test", "test@example.com").call();
                var config = git.getRepository().getConfig(); config.setString("remote", "origin", "url", url); config.save();
            }
            byte[] originalIndex = Files.readAllBytes(source.resolve(".git/index"));
            fx(() -> { ((TextField) stage.getScene().lookup("#projectFolder")).setText(source.toString()); ((TextField) stage.getScene().lookup("#githubUrl")).setText(url); ((Button) stage.getScene().lookup("#mainAction")).fire(); return null; });
            await(() -> { try { return fx(() -> ((Button) stage.getScene().lookup("#mainAction")).getText().equals("Hủy kết nối")); } catch (Exception e) { throw new RuntimeException(e); } });
            fx(() -> { ((Button) stage.getScene().lookup("#mainAction")).fire(); return null; });
            await(() -> { try { return fx(() -> ((Button) stage.getScene().lookup("#mainAction")).getText().equals("Mở phiên")); } catch (Exception e) { throw new RuntimeException(e); } });
            assertArrayEquals(originalIndex, Files.readAllBytes(source.resolve(".git/index")));
            fx(() -> { ((Button) stage.getScene().lookup("#mainAction")).fire(); return null; });
            await(() -> { try { return fx(() -> ((Button) stage.getScene().lookup("#mainAction")).getText().equals("Rời phiên")); } catch (Exception e) { throw new RuntimeException(e); } });
            await(() -> { try { return fx(() -> stage.getScene().getRoot().lookupAll(".result-title").stream().anyMatch(n -> n instanceof Label l && l.getText().equals("Các nguồn đã được tích hợp"))); } catch (Exception e) { throw new RuntimeException(e); } });
            fx(() -> {
                assertTrue(stage.getScene().lookup("#projectFolder").isDisabled());
                ((TabPane) stage.getScene().lookup("#mainTabs")).getSelectionModel().select(1); capture(stage.getScene(), "integration-modern.png");
                assertTrue(((Button) stage.getScene().lookup("#resolveConflict")).isDisabled());
                var menu = (MenuButton) stage.getScene().lookup("#moreMenu");
                assertTrue(menu.getItems().stream().anyMatch(i -> i.getText() != null && i.getText().equals("Mở bản tích hợp") && !i.isDisable()));
                assertTrue(menu.getItems().stream().filter(i -> i.getText() != null && i.getText().equals("Quyền thành viên và module…")).noneMatch(MenuItem::isVisible));
                var openIntegration=(Button)stage.getScene().lookup("#openIntegration");
                var exportBranch=(Button)stage.getScene().lookup("#exportCleanBranch");
                assertTrue(visible(openIntegration)); assertFalse(openIntegration.isDisabled());
                assertTrue(visible(exportBranch)); assertFalse(exportBranch.isDisabled());
                ((Hyperlink)stage.getScene().lookup("#resultHelp")).fire();
                @SuppressWarnings("unchecked") var topics=(ListView<UserGuide.Topic>)helpWindow().getScene().lookup("#helpTopics");
                assertEquals("results",topics.getSelectionModel().getSelectedItem().id());
                ((Button)((DialogPane)helpWindow().getScene().getRoot()).lookupButton(ButtonType.CLOSE)).fire();
                ((TabPane) stage.getScene().lookup("#mainTabs")).getSelectionModel().selectFirst(); capture(stage.getScene(), "session-modern.png");
                ((Button) stage.getScene().lookup("#mainAction")).fire(); return null;
            });
            await(() -> { try { return fx(() -> ((Button) stage.getScene().lookup("#mainAction")).getText().equals("Mở phiên")); } catch (Exception e) { throw new RuntimeException(e); } });
            assertArrayEquals(originalIndex, Files.readAllBytes(source.resolve(".git/index")));
        } finally { fx(() -> { application.stop(); stage.close(); return null; }); Platform.exit(); }
    }
}
