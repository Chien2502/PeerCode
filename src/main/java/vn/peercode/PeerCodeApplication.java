package vn.peercode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.*;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.layout.*;
import javafx.stage.*;
import vn.peercode.branch.*;
import vn.peercode.bootstrap.*;
import vn.peercode.conflict.*;
import vn.peercode.domain.model.*;
import vn.peercode.integration.IntegrationRun;
import vn.peercode.network.*;
import vn.peercode.runtime.*;
import vn.peercode.session.*;
import vn.peercode.storage.RecentProjectsStore;
import vn.peercode.ui.*;

/** Two-page desktop. Connections and file operations run outside the FX thread. */
public final class PeerCodeApplication extends Application {
    private record Session(PeerRuntime workspace, BranchIntegrationRuntime branches) implements AutoCloseable {
        boolean branchMode() { return branches != null; }
        Path root() { return branchMode() ? branches.root() : workspace.workspace().root(); }
        String endpoint() { return branchMode() ? branches.endpoint() : workspace.endpoint(); }
        String pin() { return branchMode() ? branches.pin() : workspace.coordinatorPin(); }
        List<String> activity(String query) { return branchMode() ? branches.activity(query) : workspace.activity(query); }
        public void close() throws IOException { if (branchMode()) branches.close(); else workspace.close(); }
    }
    private record FileRow(String path, String state, boolean ready, boolean incoming, boolean conflict) {}
    private static final String BRANCHES = "Tích hợp các nhánh", WORKSPACE = "Đồng bộ workspace";
    private final ExecutorService io = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService refresh = Executors.newSingleThreadScheduledExecutor();
    private final SessionLifecycle<Session> lifecycle = new SessionLifecycle<>(value -> later(() -> renderLifecycle(value)));
    private final AtomicBoolean actionBusy = new AtomicBoolean(), refreshBusy = new AtomicBoolean();
    private final TextField project = new TextField(), github = new TextField();
    private final ComboBox<RecentProjectsStore.Project> recentProjects=new ComboBox<>();
    private final ComboBox<String> sessionMode = new ComboBox<>();
    private final Label branchInfo = label("Chọn thư mục Git đang code để bắt đầu", "muted");
    private final Label modeHint = label("", "muted"), nextStep = label("", "muted");
    private final Label status = label("Sẵn sàng", "status-pill"), notice = label("", "notice");
    private final Label peopleTitle = label("Các thành viên", "section-title"), peopleHint = label("Mở phiên để thấy các máy cùng dự án trong LAN.", "muted");
    private final Label resultTitle = label("Chưa có kết quả", "result-title"), resultHint = label("Kết quả sẽ xuất hiện khi phiên bắt đầu.", "muted");
    private final Label resultMeta = label("", "muted"), conflictHeading = label("File cần xử lý", "section-title");
    private final Label peersCount = label("0 thành viên", "count-badge");
    private final ListView<BranchIntegrationStore.Source> sources = new ListView<>();
    private final ListView<PeerRuntime.Member> members = new ListView<>();
    private final ListView<String> branchConflicts = new ListView<>();
    private final TextField branchConflictSearch=new TextField();
    private final Label branchConflictCount=label("0 file", "muted");
    private List<String> currentConflictPaths=List.of();
    private final ListView<FileRow> reviewFiles = new ListView<>();
    private final TextField fileSearch = new TextField();
    private final CheckBox pendingOnly = new CheckBox("Chỉ file cần xử lý");
    private final TextArea pairwise = readOnlyText("");
    private final TextField peerName = new TextField(System.getenv().getOrDefault("COMPUTERNAME", "Peer"));
    private final TextField bind = new TextField("0.0.0.0"), control = new TextField("45455"), data = new TextField("0");
    private final TextField host = new TextField(), pin = new TextField();
    private final Set<String> notified = new HashSet<>();
    private final ListView<SessionAdvertisement> invitations = new ListView<>();
    private List<FileRow> fileRows = List.of();
    private volatile boolean stopped;
    private volatile long inspectionGeneration;
    private String autoUrl = "";
    private String networkNotice = "";
    private volatile String connectionEndpoint = "", connectionPin = "";
    private Stage stage, lanWindow;
    private AppDiscoveryService discovery;
    private RecentProjectsStore recentStore;
    private Button mainAction, browse, lanAction, reviewAction, resolveAction;
    private Button openResultAction, exportBranchAction;
    private Hyperlink resultHelp;
    private HBox cleanActions;
    private HelpCenter helpCenter;
    private MenuItem rerun, preview, reportItem, export, exportBranch, history, handoffMenu, activity, permissions, pause, resume, backups, archive;
    private volatile boolean branchCanHandoff;
    private ProgressIndicator progress;
    private TabPane tabs;
    private VBox branchResult, workspaceResult;
    private HBox conflictBar;
    private TitledPane preflight;

    @Override public void start(Stage window) {
        stage = window; stage.setTitle("PeerCode");
        project.setId("projectFolder"); project.setPromptText("Thư mục dự án đang code");
        github.setId("githubUrl"); github.setPromptText("https://github.com/owner/project");
        recentProjects.setPromptText("Dự án gần đây");recentProjects.setMaxWidth(Double.MAX_VALUE);
        recentProjects.setCellFactory(view->new ListCell<>(){@Override protected void updateItem(RecentProjectsStore.Project item,boolean empty){super.updateItem(item,empty);setText(empty||item==null?null:recentLabel(item));}});
        recentProjects.setButtonCell(new ListCell<>(){@Override protected void updateItem(RecentProjectsStore.Project item,boolean empty){super.updateItem(item,empty);setText(empty||item==null?"Dự án gần đây":recentLabel(item));}});
        recentProjects.setOnAction(event->{var item=recentProjects.getValue();if(item!=null){project.setText(item.folder());github.setText(item.repositoryUrl());if(!item.peerName().isBlank())peerName.setText(item.peerName());}});
        sessionMode.setId("sessionMode"); sessionMode.getItems().addAll(BRANCHES, WORKSPACE); sessionMode.setValue(BRANCHES);
        project.textProperty().addListener((observable, before, after) -> inspectFolder());
        sessionMode.valueProperty().addListener((observable, before, after) -> renderMode());
        configureLists();
        try{recentStore=RecentProjectsStore.local();recentProjects.getItems().setAll(recentStore.load().stream().filter(item->{try{return Files.isDirectory(Path.of(item.folder()));}catch(RuntimeException e){return false;}}).toList());recentProjects.setDisable(recentProjects.getItems().isEmpty());}catch(IOException ignored){}
        mainAction = button("Mở phiên", this::primaryAction, "primary"); mainAction.setId("mainAction");
        lanAction = button("Phiên trong LAN", this::showLan, "secondary"); lanAction.setId("lanSessions");
        browse = button("Chọn thư mục", this::chooseProject, "secondary"); browse.setId("chooseFolder");
        progress = new ProgressIndicator(); progress.setPrefSize(18, 18); visible(progress, false);
        MenuButton more = menu(); more.setId("moreMenu");
        var brand = new VBox(1, label("PeerCode", "brand"), label("Cộng tác code trong mạng LAN", "muted"));
        Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        Hyperlink help = helpLink("Trợ giúp · F1", "start"); help.setId("openHelp");
        HBox header = new HBox(14, brand, spacer, progress, status, help, more); header.setAlignment(Pos.CENTER_LEFT); header.getStyleClass().add("app-header");
        tabs = new TabPane(); tabs.setId("mainTabs"); tabs.getStyleClass().add("main-tabs");
        tabs.getTabs().addAll(tab("Phiên làm việc", sessionPage()), tab("Kết quả", resultPage()));
        VBox shell = new VBox(0, header, tabs, notice); VBox.setVgrow(tabs, Priority.ALWAYS);
        notice.setWrapText(true); visible(notice, false); shell.getStyleClass().add("app-shell");
        Scene scene = new Scene(shell, 1080, 760); style(scene);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F1), this::guide);
        stage.setScene(scene); stage.setMinWidth(820); stage.setMinHeight(600); stage.show();
        setupLanWindow();
        try { discovery = new AppDiscoveryService(); }
        catch (IOException failure) { message("Chưa bật được tìm phiên LAN: " + failure.getMessage()); }
        refresh.scheduleWithFixedDelay(() -> later(this::refreshInvitations), 1, 2, TimeUnit.SECONDS);
        refresh.scheduleWithFixedDelay(this::refreshView, 1, 2, TimeUnit.SECONDS);
        renderMode(); renderLifecycle(lifecycle.snapshot());
    }

    private Node sessionPage() {
        GridPane form = new GridPane(); form.setHgap(12); form.setVgap(10);
        var labelColumn = new ColumnConstraints(85); var inputColumn = new ColumnConstraints(); inputColumn.setHgrow(Priority.ALWAYS);
        form.getColumnConstraints().addAll(labelColumn, inputColumn, new ColumnConstraints(135),new ColumnConstraints(165));
        form.add(label("Thư mục", "field-label"), 0, 0); form.add(project, 1, 0); form.add(browse, 2, 0);form.add(recentProjects,3,0);
        form.add(label("GitHub", "field-label"), 0, 1); form.add(github, 1, 1, 2, 1);
        form.add(label("Chế độ", "field-label"), 0, 2); form.add(sessionMode, 1, 2, 2, 1);
        HBox actions = new HBox(10, mainAction, lanAction); actions.setAlignment(Pos.CENTER_LEFT);
        mainAction.setTooltip(new Tooltip("Tự mở hoặc tham gia phiên của cùng dự án trong LAN."));
        browse.setTooltip(new Tooltip("Chọn thư mục Git hiện có; ứng dụng tự đọc nhánh và origin."));
        lanAction.setTooltip(new Tooltip("Chọn phiên do thành viên khác đang mở; không cần nhập IP hoặc cổng."));
        VBox projectCard = card(label("Dự án của bạn", "section-title"), form, modeHint, branchInfo, actions, nextStep);
        Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox peopleHeader = new HBox(12, peopleTitle, spacer, peersCount); peopleHeader.setAlignment(Pos.CENTER_LEFT);
        StackPane people = new StackPane(sources, members); VBox.setVgrow(people, Priority.ALWAYS);
        VBox team = card(peopleHeader, peopleHint, people); VBox.setVgrow(team, Priority.ALWAYS);
        VBox page = new VBox(16, projectCard, team); page.getStyleClass().add("page"); return pageScroll(page, "sessionScroll");
    }
    private Node resultPage() {
        openResultAction = button("Mở bản tích hợp", () -> withSession(s -> openFolder(s.branches().previewFolder())), "primary");
        openResultAction.setId("openIntegration");
        exportBranchAction = button("Xuất nhánh sạch…", this::exportCleanBranch, "secondary");
        exportBranchAction.setId("exportCleanBranch");
        openResultAction.setTooltip(new Tooltip("Mở repository kết quả riêng; giữ nguyên source đang code của bạn."));
        exportBranchAction.setTooltip(new Tooltip("Tạo một branch Git mới; không tự checkout hoặc push."));
        cleanActions = new HBox(10, openResultAction, exportBranchAction); visible(cleanActions, false);
        resultHelp = helpLink("Cách đọc và sử dụng kết quả →", "branches"); resultHelp.setId("resultHelp");
        var summary = card(resultTitle, resultHint, resultMeta, cleanActions, resultHelp);
        branchConflicts.setId("branchConflicts"); branchConflicts.setPrefHeight(180);branchConflictSearch.setPromptText("Tìm đường dẫn conflict…");branchConflictSearch.textProperty().addListener((o,a,b)->filterBranchConflicts());
        resolveAction = button("Giải quyết file", this::resolveSelected, "primary"); resolveAction.setId("resolveConflict");
        resolveAction.setDisable(true); branchConflicts.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateActions());
        branchConflicts.setOnMouseClicked(event -> { if (event.getClickCount() == 2 && !resolveAction.isDisabled()) resolveSelected(); });
        branchConflicts.setOnKeyPressed(event -> { if (event.getCode() == KeyCode.ENTER && !resolveAction.isDisabled()) { resolveSelected(); event.consume(); } });
        conflictBar = new HBox(resolveAction);
        pairwise.getStyleClass().add("mono"); pairwise.setPrefRowCount(5);
        preflight = new TitledPane("Đối chiếu các cặp nhánh", pairwise); preflight.setExpanded(false);
        branchResult = card(conflictHeading, new HBox(10,branchConflictSearch,branchConflictCount), branchConflicts, conflictBar, preflight);HBox.setHgrow(branchConflictSearch,Priority.ALWAYS);
        VBox.setVgrow(branchResult, Priority.ALWAYS); VBox.setVgrow(branchConflicts, Priority.ALWAYS);
        fileSearch.setPromptText("Tìm file…"); fileSearch.setId("fileSearch"); HBox.setHgrow(fileSearch, Priority.ALWAYS);
        pendingOnly.setSelected(true); pendingOnly.selectedProperty().addListener((o, a, b) -> filterFiles()); fileSearch.textProperty().addListener((o, a, b) -> filterFiles());
        reviewAction = button("Xem và xử lý", this::reviewSelected, "primary"); reviewAction.setId("reviewFile");
        reviewFiles.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateActions());
        workspaceResult = card(new HBox(12, fileSearch, pendingOnly), reviewFiles, new HBox(reviewAction));
        VBox.setVgrow(workspaceResult, Priority.ALWAYS); VBox.setVgrow(reviewFiles, Priority.ALWAYS);
        VBox page = new VBox(16, summary, branchResult, workspaceResult); page.getStyleClass().add("page"); return pageScroll(page, "resultScroll");
    }
    private void configureLists() {
        sources.setPlaceholder(placeholder("Chưa có nguồn code", "Mở phiên hoặc tham gia phiên được tìm thấy trong LAN."));
        sources.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(BranchIntegrationStore.Source source, boolean empty) {
                super.updateItem(source, empty); setText(null); setGraphic(null); if (empty || source == null) return;
                CheckBox include = new CheckBox(); include.setSelected(source.selected()); include.setAccessibleText("Đưa nguồn " + source.checkpoint().name() + " vào lượt tích hợp");
                Session current = current(); include.setDisable(current == null || !current.branchMode() || !current.branches().isHead() || actionBusy.get());
                include.setOnAction(event -> { boolean chosen = include.isSelected(); withSession(s -> s.branches().select(source.key(), chosen)); });
                var checkpoint = source.checkpoint();
                VBox description = new VBox(3, label(checkpoint.name() + "  ·  " + checkpoint.branch(), "row-title"), label(checkpoint.head().substring(0, 8) + "  ·  " + coverage(checkpoint.coverage()), "muted")); HBox.setHgrow(description, Priority.ALWAYS);
                HBox row = new HBox(12, include, description, label(source.active() ? "Đang kết nối" : "Ngoại tuyến", source.active() ? "online" : "muted")); row.setAlignment(Pos.CENTER_LEFT); setGraphic(row);
            }
        });
        members.setPlaceholder(placeholder("Chưa có thành viên", "Các peer xuất hiện ở đây sau khi kết nối."));
        members.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(PeerRuntime.Member member, boolean empty) {
                super.updateItem(member, empty); setText(null); setGraphic(null); if (empty || member == null) return;
                var description = new VBox(3, label(member.name(), "row-title"), label(roleName(member.role()) + (member.ready() ? " · Đã đồng bộ" : ""), "muted")); HBox.setHgrow(description, Priority.ALWAYS);
                boolean online = member.active() && "ACTIVE".equals(member.presence());
                HBox row = new HBox(12, description, label(!member.active() ? "Chờ duyệt / thu hồi" : online ? "Đang kết nối" : "Ngoại tuyến", online ? "online" : "muted")); row.setAlignment(Pos.CENTER_LEFT); setGraphic(row);
            }
        });
        reviewFiles.setPlaceholder(placeholder("Không có file cần xử lý", "Code đã Save được theo dõi tự động. Bỏ bộ lọc để xem tất cả file."));
        reviewFiles.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(FileRow row, boolean empty) {
                super.updateItem(row, empty); setText(null); setGraphic(null); if (empty || row == null) return;
                setGraphic(new VBox(3, label(row.path(), "row-title"), label(row.state() + (row.ready() ? "" : " · Đang tải nội dung"), "muted")));
            }
        });
        branchConflicts.setPlaceholder(placeholder("Không có conflict", "Code được tích hợp trong vùng riêng của ứng dụng."));
    }
    private MenuButton menu() {
        MenuButton more = new MenuButton("Tùy chọn"); more.getStyleClass().add("secondary");
        preview = item("Mở bản tích hợp", () -> withSession(s -> openFolder(s.branches().previewFolder())));
        rerun = item("Tích hợp lại", () -> withSession(s -> s.branches().requestIntegration()));
        reportItem = item("Xem báo cáo", this::showCurrentRunReport);
        export = item("Xuất báo cáo…", this::exportReport);exportBranch=item("Xuất nhánh tích hợp sạch…",this::exportCleanBranch);history = item("Lịch sử tích hợp…", this::showHistory);
        handoffMenu = item("Chuyển quyền điều phối…", this::handoffHead);
        activity = item("Nhật ký phiên…", this::showActivityLog);
        permissions = item("Quyền thành viên và module…", this::showPermissions);
        pause = item("Tạm dừng đồng bộ", () -> withSession(s -> s.workspace().pause())); resume = item("Tiếp tục đồng bộ", () -> withSession(s -> s.workspace().resume()));
        backups = item("Mở bản sao lưu", () -> withSession(s -> { Path folder = s.root().resolve(".peercode/backups"); Files.createDirectories(folder); openFolder(folder); }));
        archive = item("Lưu phiên cũ để mở phiên mới…", this::archiveSession);
        more.getItems().addAll(preview, rerun, reportItem, export, exportBranch, history, handoffMenu, new SeparatorMenuItem(), permissions, pause, resume, backups, activity,
            new SeparatorMenuItem(), item("Mở thư mục dự án", () -> withSession(s -> openFolder(s.root()))), item("Phạm vi file chia sẻ…", this::scopePreview), item("Kết nối và cấu hình…", this::settings), archive, item("Hướng dẫn sử dụng…", this::guide)); return more;
    }
    private Session current() { return lifecycle.snapshot().session(); }
    private void primaryAction() {
        switch (lifecycle.snapshot().phase()) { case IDLE -> openAutomatic(); case CONNECTING, CONNECTED -> lifecycle.disconnect(); default -> { } }
    }
    private void chooseProject() {
        var chooser = new DirectoryChooser(); chooser.setTitle("Chọn thư mục dự án");
        try { if (!project.getText().isBlank() && Files.isDirectory(Path.of(project.getText()))) chooser.setInitialDirectory(Path.of(project.getText()).toFile()); } catch (RuntimeException ignored) { }
        var chosen = chooser.showDialog(stage); if (chosen != null) project.setText(chosen.getAbsolutePath());
    }
    private Path selectedFolder() throws IOException {
        if (project.getText().isBlank()) throw new IOException("Chọn thư mục dự án trước");
        try { return Path.of(project.getText()).toAbsolutePath().normalize(); } catch (RuntimeException error) { throw new IOException("Đường dẫn thư mục không hợp lệ", error); }
    }
    private void openAutomatic() {
        try {
            Path folder = selectedFolder(); String url = RepositorySetupService.canonicalUrl(github.getText()); String key = RepositorySetupService.repositoryKey(url), name = peerName.getText().trim(); boolean branches = BRANCHES.equals(sessionMode.getValue());
            if (name.isBlank() || name.length() > 80) throw new IOException("Tên máy cần từ 1 đến 80 ký tự; sửa trong Tùy chọn → Kết nối và cấu hình");
            begin(() -> {
                if (discovery != null) discovery.query(); Thread.sleep(1500);
                var found = discovery == null ? List.<SessionAdvertisement>of() : discovery.sessions().stream().filter(s -> key.equals(s.repositoryKey()) && branches == BranchIntegrationRuntime.MODE.equals(s.joinMode())).toList();
                if (found.size() > 1) throw new IOException("Có nhiều phiên của dự án này; chọn một phiên trong cửa sổ LAN");
                if (branches) return new Session(null, found.isEmpty() ? BranchIntegrationRuntime.create(folder, url, name) : BranchIntegrationRuntime.join(folder, found.getFirst(), name));
                return new Session(found.isEmpty() ? PeerRuntime.createAutomatic(folder, url, name, this::connectionProgress) : PeerRuntime.joinAutomatic(folder, found.getFirst(), name, this::connectionProgress), null);
            });
        } catch (Exception error) { error(error); }
    }
    private void begin(Callable<Session> connect) { message(""); lifecycle.start(connect); }
    private void connectionProgress(String text) { later(() -> { if (lifecycle.snapshot().phase() == SessionLifecycle.Phase.CONNECTING) message(text); }); }
    private void inspectFolder() {
        long version = ++inspectionGeneration; String selected = project.getText(); if (selected.isBlank()) { branchInfo.setText("Chọn thư mục Git đang code để bắt đầu"); return; }
        io.submit(() -> {
            try {
                var state = new BranchWorkspaceInspector().inspect(Path.of(selected));
                later(() -> {
                    if (version != inspectionGeneration) return; branchInfo.setText(state.description());
                    if ((github.getText().isBlank() || github.getText().equals(autoUrl)) && !state.origin().isEmpty()) try { autoUrl = RepositorySetupService.canonicalUrl(state.origin()); github.setText(autoUrl); } catch (IOException ignored) { }
                });
            } catch (Exception failure) { later(() -> { if (version == inspectionGeneration) branchInfo.setText(WORKSPACE.equals(sessionMode.getValue()) ? "Có thể dùng thư mục trống để nhận dự án từ head" : failure.getMessage()); }); }
        });
    }
    private void renderLifecycle(SessionLifecycle.Snapshot<Session> value) {
        if (lifecycle.snapshot() != value) return;
        boolean idle = value.phase() == SessionLifecycle.Phase.IDLE, connected = value.phase() == SessionLifecycle.Phase.CONNECTED;
        project.setDisable(!idle); github.setDisable(!idle); sessionMode.setDisable(!idle); browse.setDisable(!idle); lanAction.setDisable(!idle);
        recentProjects.setDisable(!idle||recentProjects.getItems().isEmpty());
        visible(browse, idle); visible(lanAction, idle);
        mainAction.setText(switch (value.phase()) { case IDLE -> "Mở phiên"; case CONNECTING -> "Hủy kết nối"; case CONNECTED -> "Rời phiên"; default -> "Đang đóng…"; });
        mainAction.setDisable(value.phase() == SessionLifecycle.Phase.CLOSING || value.phase() == SessionLifecycle.Phase.CLOSED);
        visible(progress, value.phase() == SessionLifecycle.Phase.CONNECTING || value.phase() == SessionLifecycle.Phase.CLOSING);
        status.setText(switch (value.phase()) { case IDLE -> "Sẵn sàng"; case CONNECTING -> "Đang chuẩn bị"; case CONNECTED -> "Đã kết nối"; default -> "Đang đóng phiên"; });
        if (idle) {
            connectionEndpoint = ""; connectionPin = ""; branchCanHandoff = false;
            sources.getItems().clear(); members.getItems().clear(); branchConflicts.getItems().clear();currentConflictPaths=List.of();branchConflictSearch.clear();filterBranchConflicts(); fileRows = List.of(); filterFiles(); peersCount.setText("0 thành viên");
            resultTitle.setText("Chưa có kết quả"); resultHint.setText("Mở phiên để theo dõi code và nhận kết quả tự động."); resultMeta.setText(""); pairwise.clear(); message(value.error());
        }
        if (connected) { lanWindow.hide(); message("");Session active=value.session();if(recentStore!=null&&active!=null)try{String url=github.getText().trim();if(!url.isBlank())try{url=RepositorySetupService.canonicalUrl(url);}catch(IOException invalid){url="";}recentStore.remember(active.root(),url,peerName.getText().trim());recentProjects.getItems().setAll(recentStore.load().stream().filter(item->{try{return Files.isDirectory(Path.of(item.folder()));}catch(RuntimeException e){return false;}}).toList());recentProjects.setDisable(!idle||recentProjects.getItems().isEmpty());}catch(IOException ignored){} io.submit(this::refreshView); }
        nextStep.setText(switch (value.phase()) {
            case IDLE -> "Bắt đầu: chọn thư mục → kiểm tra GitHub → Mở phiên. Đã có người mở? Chọn Phiên trong LAN.";
            case CONNECTING -> "Đang tự thiết lập mạng và chuẩn bị code. Có thể Hủy kết nối nếu chọn nhầm dự án.";
            case CONNECTED -> "Tiếp tục code và Save trong IDE. Mở Kết quả để xem trạng thái và các file cần xử lý.";
            default -> "Đang đóng kết nối. Đợi ứng dụng thu hồi tài nguyên trước khi mở phiên khác.";
        });
        renderMode(); updateActions();
    }
    private void renderMode() {
        if (branchResult == null) return; boolean branches = BRANCHES.equals(sessionMode.getValue());
        visible(sources, branches); visible(members, !branches); visible(branchResult, branches && current()!=null && current().branchMode() && current().branches().latest()!=null); visible(workspaceResult, !branches);
        peopleTitle.setText(branches ? "Nhánh đang hoạt động" : "Thành viên trong phiên");
        modeHint.setText(branches ? "Khuyên dùng: mỗi người code trên nhánh riêng; kết quả được ghép trong vùng riêng, không ghi đè source đang làm."
            : "Chế độ dùng chung baseline: file nhận về chỉ được ghi vào thư mục đang code sau khi bạn xem và xác nhận. Muốn đổi nhánh cần kết thúc phiên.");
        if (current() == null && resultHelp != null) configureResultHelp(branches ? "branches" : "workspace", "Cách đọc và sử dụng kết quả →");
        peopleHint.setText(branches ? "Mỗi máy giữ nhánh riêng. Máy điều phối chọn nguồn bằng ô đánh dấu; code đã Save được tích hợp tự động." : "Các máy cùng baseline chia sẻ thay đổi. Xem và duyệt file ở Kết quả trước khi áp dụng vào thư mục đang code."); updateActions();
    }
    private void updateActions() {
        if (mainAction == null || preview == null) return; Session s = current(); boolean branch = BRANCHES.equals(sessionMode.getValue()), active = s != null;
        boolean blocked = actionBusy.get(), working = active && s.branchMode() && s.branches().busy();
        for (MenuItem item : List.of(preview, rerun, reportItem, export, exportBranch, history, handoffMenu)) { item.setVisible(branch&&active); item.setDisable(!active || blocked); }
        preview.setDisable(!active || !s.branchMode() || s.branches().latest() == null || !"CLEAN".equals(s.branches().latest().status()) || working || blocked); rerun.setDisable(!active || blocked || working);
        handoffMenu.setDisable(!active || !s.branchMode() || !s.branches().isHead() || !branchCanHandoff || working || blocked);
        for (MenuItem item : List.of(permissions, pause, resume, backups)) { item.setVisible(!branch&&active); item.setDisable(!active || blocked); }
        activity.setVisible(active); activity.setDisable(!active); archive.setVisible(!branch&&!active); archive.setDisable(lifecycle.snapshot().phase() != SessionLifecycle.Phase.IDLE || blocked);
        export.setDisable(!active||!s.branchMode()||s.branches().latest()==null||blocked);
        exportBranch.setVisible(active&&s.branchMode()&&s.branches().isHead());exportBranch.setDisable(!active||!s.branchMode()||!s.branches().isHead()||s.branches().latest()==null||!"CLEAN".equals(s.branches().latest().status())||s.branches().stale()||working||blocked);
        if (openResultAction != null) {
            boolean clean = active && s.branchMode() && s.branches().latest() != null && "CLEAN".equals(s.branches().latest().status());
            visible(cleanActions, clean); visible(exportBranchAction, clean && s.branches().isHead());
            openResultAction.setDisable(preview.isDisable()); exportBranchAction.setDisable(exportBranch.isDisable());
        }
        if (resolveAction != null) resolveAction.setDisable(!active || !s.branchMode() || !s.branches().isHead() || working || blocked || s.branches().stale() || branchConflicts.getSelectionModel().getSelectedItem() == null);
        if (reviewAction != null) { FileRow row = reviewFiles.getSelectionModel().getSelectedItem(); reviewAction.setDisable(!active || s.branchMode() || row == null || !row.ready() || blocked); }
    }
    private void refreshView() {
        Session s = current(); if (s == null || stopped || !refreshBusy.compareAndSet(false, true)) return;
        try {
            connectionEndpoint = s.endpoint(); connectionPin = s.pin();
            if (s.branchMode()) {
                var branch = s.branches(); var peers = branch.sources(); var latest = branch.latest(); String network = branch.network(), issue = branch.integrationIssue(); boolean busy = branch.busy(), stale = branch.stale(); var checkpoint = branch.local();
                long currentTerm = branch.term();
                branchCanHandoff = branch.isHead() && !branch.handoffCandidates().isEmpty();
                later(() -> {
                    if (current() != s) return; setItems(sources, peers); peersCount.setText(peers.stream().filter(BranchIntegrationStore.Source::active).count() + " đang kết nối / " + peers.size() + " nguồn");
                    status.setText("ELECTING_HEAD".equals(network) ? "Đang bầu điều phối mới…"
                        : "ACTIVE".equals(network) ? (branch.isHead() ? (currentTerm > 1 ? "Máy điều phối · kỳ #" + currentTerm : "Máy điều phối")
                        : (currentTerm > 1 ? "Đang kết nối · kỳ #" + currentTerm : "Đang kết nối")) : "Đang chờ kết nối");
                    if (checkpoint != null) branchInfo.setText(checkpoint.branch() + " · " + checkpoint.head().substring(0, 8) + " · " + coverage(checkpoint.coverage())); renderRun(latest, busy, stale);
                    var offline=peers.stream().filter(BranchIntegrationStore.Source::selected).filter(source->!source.active()).toList();
                    if(!offline.isEmpty())resultHint.setText(offline.size()+" nguồn đã chọn đang ngoại tuyến ("+offline.stream().map(source->source.checkpoint().name()).collect(java.util.stream.Collectors.joining(", "))+"). Giữ nguyên checkpoint cuối; không tự loại nguồn khỏi lượt tích hợp.");
                    if(!issue.isBlank())resultHint.setText("Chưa chuẩn bị xong kết quả; sẽ tự thử lại: "+issue); updateActions(); updateNetworkNotice(network);
                });
            } else {
                var runtime = s.workspace(); var states = runtime.workspace().states(); var people = runtime.members(); String network = runtime.network(); var rows = new ArrayList<FileRow>();
                for (var state : states) {
                    boolean retained = !runtime.workspace().conflict(state.known().path()).isEmpty(); boolean ready = !state.known().head().exists() || runtime.workspace().blobs().find(state.known().head().contentHash()).isPresent();
                    rows.add(new FileRow(state.known().path().value(), state.status().displayName(), ready, state.status() == WorkspaceSyncStatus.INCOMING_CHANGE, state.status() == WorkspaceSyncStatus.DIVERGED || retained));
                }
                later(() -> {
                    if (current() != s) return; setItems(members, people); peersCount.setText(people.size() + " thành viên"); status.setText("ACTIVE".equals(network) ? "Đang đồng bộ" : network.startsWith("PAUSED") ? "Đã tạm dừng" : "Đang chờ kết nối"); fileRows = List.copyOf(rows); filterFiles();
                    long pending = rows.stream().filter(r -> r.incoming() || r.conflict()).count(); resultTitle.setText(pending == 0 ? "Không có file chờ xử lý" : pending + " file cần xem lại"); resultHint.setText("Thay đổi đã Save được trao đổi tự động. Chỉ áp dụng sau khi bạn xem và xác nhận."); resultMeta.setText(rows.size() + " file được theo dõi"); updateActions(); updateNetworkNotice(network);
                    configureResultHelp("workspace", "Cách xem và nhận file trong workspace →");
                });
            }
        } catch (Exception failure) { later(() -> { if (current() == s) message("Chưa cập nhật được trạng thái: " + failure.getMessage()); }); } finally { refreshBusy.set(false); }
    }
    private void renderRun(IntegrationRun run, boolean busy, boolean stale) {
        String state = run == null ? "PENDING" : run.status();
        resultTitle.setText(busy ? "Đang tích hợp code…" : switch (state) { case "CLEAN" -> "Các nguồn đã được tích hợp"; case "CONFLICT" -> "Có conflict cần xử lý"; case "BLOCKED" -> "Lượt tích hợp chưa hoàn tất"; case "WAITING_ARTIFACT" -> "Đang chờ code từ peer"; case "INTERRUPTED" -> "Lượt trước đã bị gián đoạn"; default -> "Đang chờ checkpoint đầu tiên"; });
        resultHint.setText(run == null ? "Code được tích hợp tự động sau khi các peer công bố checkpoint." : stale ? (current()!=null&&current().branchMode()&&current().branches().conflictReviewOpen()?"Có code mới đang chờ. PeerCode giữ nguyên lượt conflict đang mở; lượt mới chạy sau khi đóng cửa sổ này.":"Có code mới. Kết quả này thuộc checkpoint cũ; đợi lượt tiếp theo trước khi xử lý conflict.") : "CLEAN".equals(state) ? "Mở bản tích hợp để kiểm tra code đã ghép. Nhánh đang làm được giữ nguyên; CLEAN chưa xác nhận build hoặc chạy đúng." : "CONFLICT".equals(state) ? (current()!=null&&current().branchMode()&&current().branches().isHead()?"Chọn file bên dưới → Giải quyết file. Xử lý hết các vùng conflict rồi Hoàn tất file; có thể lưu nháp nếu chưa quyết định.":"Máy điều phối xử lý các file bên dưới. Bạn tiếp tục code và Save; kết quả sẽ được cập nhật sau.") : run.message());
        configureResultHelp("CONFLICT".equals(state) ? "conflicts" : "CLEAN".equals(state) ? "results" : "branches",
            "CONFLICT".equals(state) ? "Hướng dẫn xử lý conflict từng bước →" : "CLEAN".equals(state) ? "Cách dùng kết quả và xuất nhánh →" : "Giải thích trạng thái và bước tiếp theo →");
        resultMeta.setText(run == null ? "" : "Lượt " + run.generation() + " · Đã ghép " + run.completed() + "/" + run.inputs().size() + " nguồn" + (run.target().isBlank() ? "" : " · Mốc chung " + run.target().substring(0, 8)));
        currentConflictPaths=run==null?List.of():run.conflicts();filterBranchConflicts();boolean conflict = run != null && "CONFLICT".equals(state);
        conflictHeading.setText("File cần xử lý · "+currentConflictPaths.size()+" đường dẫn đã lưu"+(currentConflictPaths.size()>=1000?" (đạt giới hạn danh sách)":""));
        visible(conflictHeading, conflict); visible(branchConflictSearch, conflict);visible(branchConflictCount,conflict);visible(branchConflicts, conflict); visible(conflictBar, conflict); visible(preflight, run != null && !run.pairwise().isEmpty()); String comparisons = run == null ? "" : String.join("\n", run.pairwise()); if (!pairwise.getText().equals(comparisons)) pairwise.setText(comparisons);
        visible(branchResult, conflict || (run!=null&&!run.pairwise().isEmpty()));
        VBox.setVgrow(branchResult, conflict?Priority.ALWAYS:Priority.NEVER);
    }
    private void filterFiles() {
        String query = fileSearch.getText().trim().toLowerCase(Locale.ROOT); boolean pending = pendingOnly.isSelected(); setItems(reviewFiles, fileRows.stream().filter(r -> (!pending || r.incoming() || r.conflict()) && r.path().toLowerCase(Locale.ROOT).contains(query)).toList());
    }
    private void filterBranchConflicts(){String query=branchConflictSearch.getText().strip().toLowerCase(Locale.ROOT);var filtered=currentConflictPaths.stream().filter(path->path.toLowerCase(Locale.ROOT).contains(query)).toList();setItems(branchConflicts,filtered);branchConflictCount.setText(filtered.size()+" / "+currentConflictPaths.size()+" file");}
    private static <T> void setItems(ListView<T> view, List<T> values) {
        if (view.getItems().equals(values)) return; T selected = view.getSelectionModel().getSelectedItem(); view.getItems().setAll(values);
        if (selected != null) values.stream().filter(value -> listKey(value).equals(listKey(selected))).findFirst().ifPresent(value -> view.getSelectionModel().select(value));
    }
    private static String listKey(Object value) { return switch(value) { case BranchIntegrationStore.Source s -> s.key(); case PeerRuntime.Member m -> m.id(); case FileRow row -> row.path(); default -> Objects.toString(value); }; }
    private static String coverage(String value) { return value.replaceFirst("^saved (\\d+)", "$1 thay đổi đã Save").replace("PARTIAL:", "Chia sẻ một phần:").replace("tracked paths ngoài scope", "file ngoài phạm vi"); }
    private void updateNetworkNotice(String network) {
        if("ACTIVE".equals(network)||network.startsWith("PAUSED")) { if(!networkNotice.isBlank()&&notice.getText().equals(networkNotice))message(""); networkNotice=""; }
        else { networkNotice=network.replaceFirst("^WAITING: ", "Đang chờ kết nối: "); message(networkNotice); }
    }
    @FunctionalInterface private interface SessionAction { void run(Session session) throws Exception; }
    private boolean withSession(SessionAction action) {
        Session s = current(); if (s == null) { message("Mở phiên trước khi dùng thao tác này"); return false; }
        if (!actionBusy.compareAndSet(false, true)) return false; updateActions();
        io.submit(() -> {
            try { if (current() != s) return; action.run(s); }
            catch (Exception failure) { later(() -> { if (current() == s) error(failure); }); }
            finally { actionBusy.set(false); later(this::updateActions); refreshView(); }
        });
        return true;
    }
    private void resolveSelected() {
        Session s = current(); String path = branchConflicts.getSelectionModel().getSelectedItem(); if (s == null || !s.branchMode() || s.branches().latest() == null || path == null) return;
        String run = s.branches().latest().id(); withSession(value -> {
            var review = value.branches().beginConflictReview(run, path);
            try {
                var preview = value.branches().conflictPreview(review);
                String draft = value.branches().conflictDraft(review, preview).orElse(null);
                later(() -> { if (current() == s) branchResolution(s, review, preview, draft); else review.close(); });
            } catch (Exception failure) { review.close(); throw failure; }
        });
    }
    private void branchResolution(Session s, BranchIntegrationRuntime.ConflictReview review,
                                  BranchIntegrationRuntime.ConflictPreview preview, String draft) {
        byte[] initial = preview.working() != null ? preview.working() : preview.ours();
        Dialog<ButtonType> dialog = dialog("Giải quyết conflict · " + preview.path());
        ButtonType saveDraft = new ButtonType("Lưu nháp và đóng", ButtonBar.ButtonData.CANCEL_CLOSE),
            save = new ButtonType("Hoàn tất file", ButtonBar.ButtonData.OK_DONE),
            cancel = new ButtonType("Đóng", ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().addAll(saveDraft, save, cancel);
        TextArea left = previewText(preview.ours()), right = previewText(preview.theirs());
        left.setWrapText(false); right.setWrapText(false); left.setPrefRowCount(14); right.setPrefRowCount(14);
        String leftTitle=preview.ours()==null?"ĐÃ GHÉP · File không tồn tại (đã xóa)":"ĐÃ GHÉP · "+String.join(", ",preview.alreadyMerged());
        String rightTitle=preview.theirs()==null?"NGUỒN MỚI ĐÃ XÓA FILE · "+preview.incomingSource()+" / "+preview.incomingBranch():"ĐANG THÊM · "+preview.incomingSource()+" / "+preview.incomingBranch();
        HBox sides = new HBox(10, card(label(leftTitle, "row-title"), left),card(label(rightTitle, "row-title"), right));
        HBox.setHgrow(sides.getChildren().get(0), Priority.ALWAYS); HBox.setHgrow(sides.getChildren().get(1), Priority.ALWAYS);
        VBox.setVgrow(left, Priority.ALWAYS); VBox.setVgrow(right, Priority.ALWAYS);
        TextArea editor = previewText(initial); editor.setEditable(PreviewText.editable(initial)); editor.setWrapText(false); editor.setPrefRowCount(12);
        if (draft != null && editor.isEditable()) editor.setText(draft);
        String[] resolutionMode={"EDIT"};
        Label validation = label("Chỉnh kết quả hoặc chọn đoạn theo từng conflict.", "muted");
        MenuButton wholeFile=new MenuButton("Chọn cả file");
        MenuItem useMergedFile=new MenuItem("Dùng toàn bộ kết quả đã ghép"),useIncomingFile=new MenuItem("Dùng toàn bộ nguồn mới"),deleteFile=new MenuItem("Xóa file trong kết quả");
        wholeFile.getItems().addAll(useMergedFile,useIncomingFile,deleteFile);
        Label hunkStatus=label("Không còn vùng conflict tự nhận diện", "muted");int[] selectedHunk={0};
        Button previousHunk=new Button("Vùng trước"),nextHunk=new Button("Vùng tiếp theo"),keepMergedHunk=new Button("Dùng đoạn đã ghép"),keepIncomingHunk=new Button("Dùng đoạn nguồn mới");
        Runnable updateHunks=()->{
            var hunks=ConflictHunks.find(editor.getText());
            if(hunks.isEmpty()){selectedHunk[0]=0;hunkStatus.setText("Không còn vùng conflict tự nhận diện");previousHunk.setDisable(true);nextHunk.setDisable(true);keepMergedHunk.setDisable(true);keepIncomingHunk.setDisable(true);return;}
            selectedHunk[0]=Math.floorMod(selectedHunk[0],hunks.size());
            hunkStatus.setText("Vùng "+(selectedHunk[0]+1)+" / "+hunks.size());
            previousHunk.setDisable(hunks.size()<2);nextHunk.setDisable(hunks.size()<2);keepMergedHunk.setDisable(!editor.isEditable());keepIncomingHunk.setDisable(!editor.isEditable());
        };
        previousHunk.setOnAction(event->{var hunks=ConflictHunks.find(editor.getText());if(!hunks.isEmpty()){selectedHunk[0]=Math.floorMod(selectedHunk[0]-1,hunks.size());editor.selectRange(hunks.get(selectedHunk[0]).start(),hunks.get(selectedHunk[0]).end());updateHunks.run();}});
        nextHunk.setOnAction(event->{var hunks=ConflictHunks.find(editor.getText());if(!hunks.isEmpty()){selectedHunk[0]=(selectedHunk[0]+1)%hunks.size();editor.selectRange(hunks.get(selectedHunk[0]).start(),hunks.get(selectedHunk[0]).end());updateHunks.run();}});
        keepMergedHunk.setOnAction(event->{try{editor.setText(ConflictHunks.choose(editor.getText(),selectedHunk[0],false));updateHunks.run();}catch(RuntimeException failure){error(failure);}});
        keepIncomingHunk.setOnAction(event->{try{editor.setText(ConflictHunks.choose(editor.getText(),selectedHunk[0],true));updateHunks.run();}catch(RuntimeException failure){error(failure);}});
        HBox hunkActions=new HBox(8,previousHunk,nextHunk,hunkStatus,keepMergedHunk,keepIncomingHunk);hunkActions.setAlignment(Pos.CENTER_LEFT);
        Runnable updateValidation=()->{
            if(resolutionMode[0].equals("OURS"))validation.setText("Sẽ giữ toàn bộ bản đã ghép.");
            else if(resolutionMode[0].equals("THEIRS"))validation.setText("Sẽ giữ toàn bộ phiên bản của nguồn mới.");
            else if(resolutionMode[0].equals("DELETE"))validation.setText("File sẽ bị xóa khỏi kết quả tích hợp.");
            else validation.setText(PreviewText.unresolved(editor.getText())?"Còn dấu conflict chưa xử lý. Dùng nút theo vùng hoặc sửa nội dung trước khi hoàn tất.":"Kết quả đang chỉnh · bản nháp gắn với lượt này.");
        };
        editor.textProperty().addListener((o, before, after) -> {resolutionMode[0]="EDIT";updateValidation.run();updateHunks.run();});
        updateHunks.run();
        TitledPane basePane = new TitledPane("Mốc chung của file", previewText(preview.base())); basePane.setExpanded(false);
        VBox content = new VBox(10,
            label("Lượt #" + preview.runId().substring(0, 8) + " · Đã ghép " + preview.alreadyMerged().size() + " nguồn trước đó", "muted"),
            helpLink("Cách đọc hai phía và xử lý từng vùng conflict →", "conflicts", dialog), sides, basePane, wholeFile, label("KẾT QUẢ", "row-title"), hunkActions, editor, validation);
        VBox.setVgrow(sides, Priority.ALWAYS); VBox.setVgrow(editor, Priority.ALWAYS);
        dialog.getDialogPane().setContent(content); dialog.getDialogPane().setPrefSize(1050, 710);
        Node saveButton = dialog.getDialogPane().lookupButton(save); saveButton.setDisable(!editor.isEditable());
        Node draftButton=dialog.getDialogPane().lookupButton(saveDraft);draftButton.setDisable(!editor.isEditable());
        java.util.function.BiConsumer<String,byte[]> chooseWhole=(mode,bytes)->{
            resolutionMode[0]=mode;
            if(editor.isEditable()&&(bytes==null||PreviewText.editable(bytes)))editor.setText(bytes==null?"":new String(bytes,StandardCharsets.UTF_8));
            resolutionMode[0]=mode;updateValidation.run();saveButton.setDisable(false);
        };
        useMergedFile.setOnAction(event->chooseWhole.accept("OURS",preview.ours()));
        useIncomingFile.setOnAction(event->chooseWhole.accept("THEIRS",preview.theirs()));
        deleteFile.setOnAction(event->chooseWhole.accept("DELETE",null));
        Runnable persistDraft = () -> {
            if(!editor.isEditable()||!resolutionMode[0].equals("EDIT"))return;
            try { s.branches().saveConflictDraft(review, preview, editor.getText()); }
            catch (Exception error) { throw new IllegalStateException(error); }
        };
        draftButton.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try { persistDraft.run(); }
            catch (Exception error) { validation.setText("Chưa lưu được bản nháp: " + error.getMessage()); event.consume(); }
        });
        dialog.getDialogPane().lookupButton(cancel).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try { persistDraft.run(); } catch (Exception ignored) { }
        });
        Node completeButton = dialog.getDialogPane().lookupButton(save);
        completeButton.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (resolutionMode[0].equals("EDIT")&&PreviewText.unresolved(editor.getText())) { validation.setText("Còn dấu conflict chưa xử lý. Bản nháp vẫn được giữ."); event.consume(); }
        });
        dialog.setOnCloseRequest(event -> {
            try { persistDraft.run(); } catch (Exception ignored) { }
        });
        var choice = dialog.showAndWait();
        if (current() != s) { review.close(); return; }
        if (choice.isEmpty() || choice.get() == saveDraft || choice.get() == cancel) { review.close(); return; }
        byte[] bytes=switch(resolutionMode[0]){case "OURS"->preview.ours();case "THEIRS"->preview.theirs();case "DELETE"->null;default->PreviewText.encodeEdited(editor.getText(),initial);};
        if (!withSession(value -> { try { value.branches().resolve(review, bytes); } finally { review.close(); } })) {
            try { persistDraft.run(); } finally { review.close(); }
        }
    }
    private void reviewSelected() {
        FileRow row = reviewFiles.getSelectionModel().getSelectedItem(); Session s = current(); if (row == null || s == null || !row.ready()) return;
        withSession(value -> { var preview = value.workspace().preview(new RelativeProjectPath(row.path())); later(() -> { if (current() == s) workspaceResolution(s, row, preview); }); });
    }
    private void workspaceResolution(Session s, FileRow row, ConflictService.Preview preview) {
        Dialog<ButtonType> dialog = dialog("Xem file · " + row.path());
        ButtonType local = new ButtonType("Giữ bản của tôi"), remote = new ButtonType("Nhận bản mới"), save = new ButtonType("Lưu kết quả", ButtonBar.ButtonData.OK_DONE), both = new ButtonType("Giữ cả hai"), delete = new ButtonType("Xóa file");
        if (!row.conflict() && row.incoming()) dialog.getDialogPane().getButtonTypes().addAll(remote, ButtonType.CANCEL); else dialog.getDialogPane().getButtonTypes().addAll(local, remote, save, both, delete, ButtonType.CANCEL);
        byte[] initial = preview.result().candidate(); TextArea editor = previewText(initial); editor.setEditable(PreviewText.editable(initial));
        TabPane comparison = new TabPane(tab("Bản mới", previewText(preview.remote())), tab("Của tôi", previewText(preview.local())), tab("Kết quả", editor), tab("Mốc chung", previewText(preview.base())));
        if (preview.retainedCandidate() != null) comparison.getTabs().add(tab("Kết quả giữ lại", previewText(preview.retainedCandidate()))); comparison.setPrefSize(760, 430);
        dialog.getDialogPane().setContent(new VBox(10, label("Lưu buffer IDE trước khi áp dụng. Ứng dụng tạo backup và kiểm lại bytes.", "muted"), comparison));
        Node saveButton = dialog.getDialogPane().lookupButton(save);
        if (saveButton != null) {
            saveButton.setDisable(!PreviewText.editable(initial));
            saveButton.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
                if (PreviewText.unresolved(editor.getText())) {
                    message("Xóa các dấu conflict trước khi lưu kết quả");
                    event.consume();
                }
            });
        }
        dialog.showAndWait().ifPresent(choice -> {
            if (choice == ButtonType.CANCEL || current() != s) return;
            if (choice == save && PreviewText.unresolved(editor.getText())) { message("Xóa các dấu conflict trước khi lưu kết quả"); return; }
            if (choice == both) { withSession(value -> value.workspace().keepBoth(preview)); return; }
            byte[] bytes = choice == local ? preview.local() : choice == remote ? preview.remote() : choice == delete ? null : PreviewText.encodeEdited(editor.getText(), initial);
            withSession(value -> { if (row.incoming() && !row.conflict() && choice == remote) value.workspace().apply(preview.path()); else value.workspace().resolve(preview, bytes); });
        });
    }
    private void setupLanWindow() {
        lanWindow = new Stage(); lanWindow.initOwner(stage); lanWindow.setTitle("Phiên trong LAN");
        invitations.setPlaceholder(placeholder("Chưa tìm thấy phiên", "Giữ ứng dụng mở trên cùng mạng LAN. Phiên mới tự xuất hiện ở đây."));
        invitations.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(SessionAdvertisement offer, boolean empty) {
                super.updateItem(offer, empty); setText(null); setGraphic(null);
                if (!empty && offer != null) setGraphic(new VBox(4, label(offer.name(), "row-title"), label(offer.head() + " · " + (BranchIntegrationRuntime.MODE.equals(offer.joinMode()) ? BRANCHES : WORKSPACE), "muted")));
            }
        });
        Button join = button("Tham gia", this::acceptInvitation, "primary"); join.setId("joinInvitation"); join.setDisable(true);
        invitations.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> join.setDisable(b == null || lifecycle.snapshot().phase() != SessionLifecycle.Phase.IDLE));
        VBox root = new VBox(16, label("Cộng tác cùng một dự án", "section-title"), label("Chọn phiên, sau đó chọn thư mục làm việc. Mạng được thiết lập tự động.", "muted"), invitations, join); root.getStyleClass().add("page"); VBox.setVgrow(invitations, Priority.ALWAYS);
        Scene scene = new Scene(root, 620, 420); style(scene); lanWindow.setScene(scene);
    }
    private void showLan() { if (discovery != null) discovery.query(); refreshInvitations(); lanWindow.show(); lanWindow.toFront(); }
    private void refreshInvitations() {
        if (discovery == null || stopped) return; Session own = current(); var found = discovery.sessions().stream().filter(s -> own == null || !s.pin().equals(connectionPin)).toList();
        var selected = invitations.getSelectionModel().getSelectedItem(); invitations.getItems().setAll(found);
        if (selected != null) found.stream().filter(s -> s.session().equals(selected.session()) && s.pin().equals(selected.pin())).findFirst().ifPresent(s -> invitations.getSelectionModel().select(s));
        boolean fresh = false; for (var offer : found) if (notified.add(offer.session() + ":" + offer.pin())) fresh = true;
        if (fresh && lifecycle.snapshot().phase() == SessionLifecycle.Phase.IDLE && !stage.isIconified()) lanWindow.show();
    }
    private void acceptInvitation() {
        var offer = invitations.getSelectionModel().getSelectedItem(); if (offer == null || lifecycle.snapshot().phase() != SessionLifecycle.Phase.IDLE) return;
        var chooser = new DirectoryChooser(); boolean branches = BranchIntegrationRuntime.MODE.equals(offer.joinMode()); chooser.setTitle(branches ? "Chọn thư mục Git đang code" : "Chọn thư mục trống hoặc clone đúng baseline");
        var chosen = chooser.showDialog(lanWindow); if (chosen == null) return; String name = peerName.getText().trim(); project.setText(chosen.getAbsolutePath()); sessionMode.setValue(branches ? BRANCHES : WORKSPACE); lanWindow.hide();
        begin(() -> branches ? new Session(null, BranchIntegrationRuntime.join(chosen.toPath(), offer, name)) : new Session(PeerRuntime.joinAutomatic(chosen.toPath(), offer, name, this::connectionProgress), null));
    }
    private void showHistory() {
        Session s = current(); if (s == null || !s.branchMode()) return;
        withSession(value -> { var runs = value.branches().history(); later(() -> {
            if (current() != s) return; var list = new ListView<BranchIntegrationRuntime.RunSummary>();list.setPrefSize(760,330);list.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
            TextField filter=new TextField();filter.setPromptText("Tìm theo peer, nhánh, trạng thái hoặc mã lượt");
            TextArea details=readOnlyText("Chọn một lượt để xem nguồn và trạng thái.");details.setPrefRowCount(4);
            Runnable reload=()->{var selected=List.copyOf(list.getSelectionModel().getSelectedItems());String q=filter.getText().strip().toLowerCase(Locale.ROOT);
                list.getItems().setAll(runs.stream().filter(r->q.isEmpty()||(r.id()+" "+r.status()+" "+r.sources()+" "+r.paths()+" "+r.message()).toLowerCase(Locale.ROOT).contains(q)).toList());
                for(var item:selected)if(list.getItems().contains(item))list.getSelectionModel().select(item);
                if(list.getSelectionModel().getSelectedItem()==null&&!list.getItems().isEmpty())list.getSelectionModel().selectFirst();};
            list.getSelectionModel().selectedItemProperty().addListener((o,a,b)->details.setText(b==null?"Chọn một lượt để xem nguồn và trạng thái.":b.toString()+"\nNguồn: "+b.sources()+"\nĐã ghép: "+b.completed()+" · Conflict: "+b.conflicts()+"\nFile conflict: "+(b.paths().isBlank()?"không có":b.paths())+"\n"+b.message()+"\nSnapshot: "+(b.snapshotAvailable()?"còn trong cache":"đã dọn; chỉ còn tóm tắt")));
            filter.textProperty().addListener((o,a,b)->reload.run());list.setPlaceholder(placeholder("Chưa có lượt tích hợp", "Các lượt sẽ được lưu riêng với cache code."));
            var dialog=dialog("Lịch sử tích hợp");ButtonType view=new ButtonType("Chi tiết lượt",ButtonBar.ButtonData.OK_DONE),compare=new ButtonType("So sánh 2 lượt",ButtonBar.ButtonData.OTHER);dialog.getDialogPane().getButtonTypes().addAll(view,compare,ButtonType.CLOSE);
            Node viewButton=dialog.getDialogPane().lookupButton(view),compareButton=dialog.getDialogPane().lookupButton(compare);
            Runnable updateSelection=()->{var selected=list.getSelectionModel().getSelectedItems();viewButton.setDisable(selected.size()!=1);compareButton.setDisable(selected.size()!=2||!s.branches().isHead()||selected.stream().anyMatch(r->!r.snapshotAvailable()||!"CLEAN".equals(r.status())));};
            list.getSelectionModel().getSelectedItems().addListener((javafx.collections.ListChangeListener<BranchIntegrationRuntime.RunSummary>)change->updateSelection.run());updateSelection.run();
            VBox content=new VBox(10,label("Lượt gần đây", "section-title"),filter,list,label("Tóm tắt", "section-title"),details);content.setPadding(new Insets(14));content.setPrefWidth(790);dialog.getDialogPane().setContent(content);reload.run();
            var choice=dialog.showAndWait();
            if(choice.orElse(null)==view){var selected=list.getSelectionModel().getSelectedItem();if(selected!=null&&current()==s)withSession(active->{String report=active.branches().report(selected.id());later(()->{if(current()==s)showRunDetails(selected,report);});});}
            else if(choice.orElse(null)==compare&&current()==s){var selected=list.getSelectionModel().getSelectedItems().stream().sorted(java.util.Comparator.comparingLong(BranchIntegrationRuntime.RunSummary::generation)).toList();if(selected.size()==2)withSession(active->{var result=active.branches().compareRuns(selected.get(0).id(),selected.get(1).id());String body="#"+selected.get(0).generation()+" → #"+selected.get(1).generation()+"\n"+result.total()+" file thay đổi"+(result.truncated()?" (chỉ hiện 500 file đầu)":"")+"\n\n"+result.changes().stream().map(change->{String path=switch(change.type()){case "ADD"->change.newPath();case "DELETE"->change.oldPath();default->change.oldPath().equals(change.newPath())?change.newPath():change.oldPath()+" → "+change.newPath();};return change.type()+"  "+path;}).collect(java.util.stream.Collectors.joining("\n"));later(()->{if(current()==s)showText("So sánh hai lượt",body);});});}
        }); });
    }
    private void showRunDetails(BranchIntegrationRuntime.RunSummary summary,String markdown){
        var dialog=dialog("Lượt #"+summary.generation()+" · "+summary.status());dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        VBox overview=new VBox(8,label(summary.toString(),"result-title"),label("Nguồn: "+summary.sources(),"muted"),
            label("Đã ghép "+summary.completed()+" nguồn · "+summary.conflicts()+" file conflict · "+(summary.snapshotAvailable()?"snapshot còn khả dụng":"snapshot đã được dọn"),"muted"),
            label(summary.message(),"muted"));
        TextArea report=readOnlyText(markdown);report.setPrefSize(760,320);report.getStyleClass().add("mono");
        TitledPane technical=new TitledPane("Báo cáo đầy đủ",report);technical.setExpanded(false);
        VBox content=new VBox(14,overview,technical);content.setPadding(new Insets(16));content.setPrefWidth(800);dialog.getDialogPane().setContent(content);dialog.show();
    }
    private void showCurrentRunReport(){
        Session s=current();if(s==null||!s.branchMode())return;IntegrationRun run=s.branches().latest();if(run==null)return;
        withSession(active->{String report=active.branches().report(run.id());var summary=active.branches().history().stream().filter(item->item.id().equals(run.id())).findFirst().orElseThrow(()->new IOException("Lượt chưa được lưu vào lịch sử"));later(()->{if(current()==s)showRunDetails(summary,report);});});
    }
    private void exportReport() {
        Session s = current(); if (s == null || !s.branchMode() || s.branches().latest() == null) return;
        var chooser = new FileChooser(); chooser.setTitle("Xuất báo cáo"); chooser.setInitialFileName("PeerCode-" + s.branches().latest().id() + ".html");
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("HTML mở offline", "*.html"),new FileChooser.ExtensionFilter("Markdown", "*.md")); var file = chooser.showSaveDialog(stage); if (file == null) return;
        boolean html=chooser.getSelectedExtensionFilter()!=null&&chooser.getSelectedExtensionFilter().getExtensions().contains("*.html");
        String runId=s.branches().latest().id(); withSession(value -> { String content=html?value.branches().htmlReport(runId):value.branches().report(runId);Files.writeString(file.toPath(), content); later(() -> { if (current() == s) message("Đã lưu báo cáo: " + file.getName()); }); });
    }
    private void handoffHead(){
        Session s=current();if(s==null||!s.branchMode()||!s.branches().isHead())return;
        withSession(active->{
            var candidates=active.branches().handoffCandidates();
            if(candidates.isEmpty())throw new IOException("Chưa có thành viên đang kết nối để nhận quyền điều phối");
            later(()->{
                if(current()!=s)return;
                var dialog=new javafx.scene.control.ChoiceDialog<>(candidates.getFirst(),candidates);
                dialog.initOwner(stage);dialog.setTitle("Chuyển quyền điều phối");
                dialog.setHeaderText("Chọn thành viên nhận vai trò Máy điều phối (kỳ #"+(active.branches().term()+1)+")");
                dialog.setContentText("Thành viên:");
                var chosen=dialog.showAndWait();
                if(chosen.isPresent())withSession(target->{target.branches().handoff(chosen.get().checkpoint().owner());later(()->{if(current()==s)message("Đã chuyển quyền điều phối sang "+chosen.get().checkpoint().name());});});
            });
        });
    }
    private void exportCleanBranch(){
        Session s=current();if(s==null||!s.branchMode()||!s.branches().isHead())return;
        IntegrationRun run=s.branches().latest();if(run==null||!"CLEAN".equals(run.status()))return;
        javafx.scene.control.TextInputDialog input=new javafx.scene.control.TextInputDialog("peercode/integration/run-"+run.generation());input.initOwner(stage);input.setTitle("Xuất nhánh tích hợp");input.setHeaderText("Tạo nhánh mới từ lượt sạch #"+run.generation());input.setContentText("Tên nhánh Git:");
        var chosen=input.showAndWait();if(chosen.isEmpty())return;String branch=chosen.get().trim();
        Alert confirm=new Alert(Alert.AlertType.CONFIRMATION,"Sẽ tạo refs/heads/"+branch+" trong repository đang chọn. App không checkout, commit hoặc push; working tree và index hiện tại được giữ nguyên. Snapshot có thể gồm code đã Save chưa commit.",ButtonType.OK,ButtonType.CANCEL);confirm.initOwner(stage);confirm.setTitle("Xác nhận xuất nhánh");
        if(confirm.showAndWait().orElse(ButtonType.CANCEL)!=ButtonType.OK)return;
        withSession(active->{String commit=active.branches().exportCleanRun(run.id(),branch);later(()->{if(current()==s)message("Đã tạo nhánh "+branch+" tại "+commit.substring(0,12)+". Có thể review hoặc merge bằng Git.");});});
    }
    private void showPermissions() {
        Session s = current(); if (s == null || s.branchMode()) return;
        withSession(value -> { var peers = value.workspace().members(); var policy = value.workspace().policies(); later(() -> {
            if (current() != s) return; ListView<PeerRuntime.Member> list = new ListView<>(); list.getItems().setAll(peers); list.setPrefHeight(160);
            list.setCellFactory(v -> new ListCell<>() { @Override protected void updateItem(PeerRuntime.Member m, boolean empty) { super.updateItem(m, empty); setText(empty || m == null ? null : m.name() + " · " + roleName(m.role()) + (m.active() ? "" : " · Chờ duyệt / thu hồi")); } });
            ComboBox<String> role = new ComboBox<>(); role.getItems().addAll("DEVELOPER", "OBSERVER", "ADMIN"); role.setValue("DEVELOPER");
            TextField prefix = new TextField(); prefix.setPromptText("Module, ví dụ frontend; trống = cả dự án"); CheckBox shared = new CheckBox("Cho phép ghi chung"); TextArea rules = readOnlyText(formatPolicy(policy, peers)); rules.setPrefRowCount(5);
            boolean admin = peers.stream().anyMatch(m -> m.id().equals(s.workspace().id()) && m.active() && "ADMIN".equals(m.role()));
            HBox actions = new HBox(8, role, button("Duyệt", () -> { var m = list.getSelectionModel().getSelectedItem(); String chosen = role.getValue(); if (m != null) withSession(active -> active.workspace().approve(m.id(), chosen)); }, "secondary"), button("Thu hồi", () -> { var m = list.getSelectionModel().getSelectedItem(); if (m != null) withSession(active -> active.workspace().revoke(m.id())); }, "secondary")); actions.setDisable(!admin);
            Button save = button("Lưu quyền module", () -> { var m = list.getSelectionModel().getSelectedItem(); String module = prefix.getText().trim(); boolean all = shared.isSelected(); if (!all && m == null) { message("Chọn thành viên sở hữu module"); return; } withSession(active -> active.workspace().setPolicy(module, m == null ? "" : m.id(), all)); }, "primary"); save.setDisable(!admin);
            var dialog = dialog("Quyền thành viên và module"); dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE); dialog.getDialogPane().setContent(new VBox(12, list, actions, prefix, shared, save, rules)); dialog.show();
        }); });
    }
    private static String formatPolicy(Map<String, String> policy, List<PeerRuntime.Member> peers) {
        StringBuilder result = new StringBuilder("Quyền ghi hiện tại\n");
        for (int i = 0; i < Integer.parseInt(policy.getOrDefault("count", "0")); i++) {
            String prefix = "p" + i + "."; String module = policy.get(prefix + "prefix"), owners = policy.getOrDefault(prefix + "owners", ""); String names = peers.stream().filter(m -> Arrays.asList(owners.split(",")).contains(m.id())).map(PeerRuntime.Member::name).collect(java.util.stream.Collectors.joining(", "));
            result.append(module.isEmpty() ? "Cả dự án" : module).append(" → ").append("1".equals(policy.get(prefix + "shared")) ? "Ghi chung" : names).append('\n');
        } return result.toString();
    }
    private void settings() {
        Session s = current(); var dialog = dialog("Kết nối và cấu hình"); dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        TextField endpoint = new TextField(s == null ? "Chưa mở phiên" : connectionEndpoint); endpoint.setEditable(false); TextField fingerprint = new TextField(s == null ? "" : connectionPin); fingerprint.setEditable(false); peerName.setDisable(lifecycle.snapshot().phase() != SessionLifecycle.Phase.IDLE);
        VBox body = new VBox(12, label("Tên máy", "field-label"), peerName, label("Địa chỉ kết nối", "field-label"), endpoint, label("Fingerprint", "field-label"), fingerprint,
            button("Kiểm tra kết nối LAN", () -> io.submit(() -> { try { String text = NetworkDiagnosticsService.report(s == null ? "" : s.endpoint(), discovery == null ? "Chưa bật discovery" : discovery.diagnostic()); later(() -> showText("Kết nối LAN", text)); } catch (Exception e) { later(() -> error(e)); } }), "secondary"),
            button("Thiết lập LAN trên Windows", () -> io.submit(() -> { try { if (NetworkDiagnosticsService.setupWindowsLan().waitFor() != 0) throw new IOException("Windows chưa hoàn tất thiết lập LAN"); later(() -> message("Đã chạy thiết lập LAN; thử kết nối từ máy khác")); } catch (Exception e) { later(() -> error(e)); } }), "secondary"));
        if (s != null && !s.branchMode()) body.getChildren().add(button("Tiếp tục ở chế độ xem và duyệt", () -> withSession(active -> active.workspace().continueInReview()), "secondary"));
        HBox ports = new HBox(6, bind, control, data); host.setPromptText("IP máy điều phối"); pin.setPromptText("Fingerprint máy điều phối");
        VBox manual = new VBox(10, label("Workspace cũ: địa chỉ bind / cổng điều phối / cổng dữ liệu", "muted"), ports, host, pin, new HBox(8, button("Tạo thủ công", () -> manualConnect(true), "secondary"), button("Tham gia thủ công", () -> manualConnect(false), "secondary")));
        manual.setDisable(lifecycle.snapshot().phase() != SessionLifecycle.Phase.IDLE); TitledPane advanced = new TitledPane("Kết nối thủ công", manual); advanced.setExpanded(false); body.getChildren().add(advanced);
        ScrollPane scroll = new ScrollPane(body); scroll.setFitToWidth(true); scroll.setPrefViewportWidth(610); scroll.setPrefViewportHeight(480); dialog.getDialogPane().setContent(scroll); dialog.show();
    }
    private void manualConnect(boolean create) {
        if (lifecycle.snapshot().phase() != SessionLifecycle.Phase.IDLE) { message("Đóng phiên hiện tại trước"); return; }
        try { Path folder = selectedFolder(); int cp = Integer.parseInt(control.getText().trim()), dp = Integer.parseInt(data.getText().trim()); String n = peerName.getText(), address = bind.getText(), remote = host.getText(), fingerprint = pin.getText().trim(); sessionMode.setValue(WORKSPACE); begin(() -> new Session(create ? PeerRuntime.create(folder, n, address, cp, dp, 45454) : PeerRuntime.join(folder, n, remote, cp, fingerprint, address, dp), null)); } catch (Exception failure) { error(failure); }
    }
    private void archiveSession() {
        try { Path folder = selectedFolder(); var confirmation = new Alert(Alert.AlertType.CONFIRMATION, "Lưu metadata, snapshots và backups phiên cũ vào archives để mở phiên mới? Git và code được giữ lại.", ButtonType.OK, ButtonType.CANCEL); confirmation.initOwner(stage);
            if (confirmation.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) io.submit(() -> { try { SessionArchive.archive(folder); later(() -> message("Đã lưu phiên cũ; có thể mở phiên mới")); } catch (Exception e) { later(() -> error(e)); } });
        } catch (Exception failure) { error(failure); }
    }
    private void guide() {
        openGuide("start");
    }
    private void openGuide(String topic) {
        if (helpCenter == null) helpCenter = new HelpCenter(stage, this::navigateHelp);
        helpCenter.show(topic);
    }
    private void navigateHelp(UserGuide.Destination destination) {
        stage.toFront();
        switch (destination) {
            case SESSION -> tabs.getSelectionModel().select(0);
            case RESULTS -> tabs.getSelectionModel().select(1);
            case LAN -> { if (lifecycle.snapshot().phase() == SessionLifecycle.Phase.IDLE) showLan(); else tabs.getSelectionModel().select(0); }
            case SETTINGS -> settings();
        }
    }
    private Hyperlink helpLink(String title, String topic) {
        Hyperlink link = new Hyperlink(title); link.setWrapText(true); link.getStyleClass().add("help-link");
        link.setOnAction(event -> openGuide(topic)); return link;
    }
    private Hyperlink helpLink(String title, String topic, Dialog<?> owner) {
        Hyperlink link = new Hyperlink(title); link.setWrapText(true); link.getStyleClass().add("help-link");
        HelpCenter[] contextual = {null};
        // Own the guide from the modal resolver so it remains usable above that dialog.
        link.setOnAction(event -> {
            if (contextual[0] == null) contextual[0] = new HelpCenter(owner.getDialogPane().getScene().getWindow(), null);
            contextual[0].show(topic);
        });
        owner.setOnHidden(hidden -> { if (contextual[0] != null) contextual[0].close(); });
        return link;
    }
    private void configureResultHelp(String topic, String title) {
        if (resultHelp == null) return;
        resultHelp.setText(title); resultHelp.setOnAction(event -> openGuide(topic));
    }
    private void scopePreview() {
        try {
            Path root=current()==null?selectedFolder():current().root();
            io.submit(()->{try{
                var entries=new vn.peercode.workspace.WorkspaceScopePreview().inspect(root);
                String text="Phạm vi file hiện có: "+entries.size()+" files\nĐây là danh sách xem trước, không phải checkpoint. Trong tích hợp nhánh, bộ lọc này áp dụng cho draft; lịch sử commit Git vẫn đi theo bundle.\n\n"+
                    entries.stream().map(e->e.path()+" · "+e.size()+" bytes"+(e.size()>10L*1024*1024?" · Vượt giới hạn snapshot":"")).collect(java.util.stream.Collectors.joining("\n"));
                later(()->showText("Phạm vi chia sẻ",text));
            }catch(Exception failure){later(()->error(failure));}});
        }catch(Exception failure){error(failure);}
    }
    private void showText(String title, String content) { var dialog = dialog(title); TextArea text = readOnlyText(content); text.setPrefSize(740, 470); text.getStyleClass().add("mono"); dialog.getDialogPane().setContent(text); dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE); dialog.show(); }
    private void showActivityLog() {
        Session session=current();if(session==null)return;
        Dialog<ButtonType> dialog=dialog("Nhật ký phiên");
        TextField search=new TextField();search.setPromptText("Tìm theo peer, file, sự kiện hoặc lỗi");
        ListView<String> entries=new ListView<>();entries.setPrefSize(760,330);
        TextArea detail=readOnlyText("Chọn một sự kiện để xem đầy đủ.");detail.setPrefRowCount(4);detail.getStyleClass().add("mono");
        Runnable reload=()->{
            String selected=entries.getSelectionModel().getSelectedItem();
            entries.getItems().setAll(session.activity(search.getText()));
            if(selected!=null&&entries.getItems().contains(selected))entries.getSelectionModel().select(selected);
            if(entries.getSelectionModel().getSelectedItem()==null&&!entries.getItems().isEmpty())entries.getSelectionModel().selectFirst();
        };
        search.textProperty().addListener((observable,oldValue,newValue)->reload.run());
        entries.getSelectionModel().selectedItemProperty().addListener((observable,oldValue,newValue)->detail.setText(newValue==null?"Chọn một sự kiện để xem đầy đủ.":newValue));
        entries.setPlaceholder(placeholder("Chưa có sự kiện", "Sự kiện mạng và tích hợp sẽ xuất hiện tại đây."));
        Button exportLog=button("Xuất nhật ký…",()->{
            var chooser=new FileChooser();chooser.setTitle("Xuất gói chẩn đoán");chooser.setInitialFileName("PeerCode-diagnostic-"+java.time.LocalDate.now()+".txt");chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Text","*.txt"));var target=chooser.showSaveDialog(dialog.getOwner());if(target==null)return;
            try{String version=Objects.toString(PeerCodeApplication.class.getPackage().getImplementationVersion(),"development");String content="PeerCode diagnostic\nVersion: "+version+"\nMode: "+(session.branchMode()?"branch-integration":"workspace")+"\nNetwork: "+(session.branchMode()?session.branches().network():session.workspace().network())+"\n\n"+String.join("\n",session.activity(search.getText()));Files.writeString(target.toPath(),content);message("Đã lưu nhật ký: "+target.getName());}catch(IOException failure){error(failure);}
        },"secondary");
        VBox content=new VBox(10,label("Sự kiện gần đây", "section-title"),search,entries,label("Chi tiết", "section-title"),detail,exportLog);
        content.setPadding(new Insets(14));content.setPrefWidth(790);dialog.getDialogPane().setContent(content);dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        reload.run();dialog.show();
    }
    private Dialog<ButtonType> dialog(String title) { var dialog = new Dialog<ButtonType>(); dialog.initOwner(stage); dialog.setTitle(title); dialog.setResizable(true); var css = getClass().getResource("/vn/peercode/ui/desktop.css"); if (css != null) dialog.getDialogPane().getStylesheets().add(css.toExternalForm()); return dialog; }
    private static void openFolder(Path path) throws IOException { java.awt.Desktop.getDesktop().open(path.toFile()); }
    private static Label label(String text, String style) { Label label = new Label(text); label.getStyleClass().add(style); label.setWrapText(true); label.setMaxWidth(Double.MAX_VALUE); return label; }
    private static String recentLabel(RecentProjectsStore.Project item){try{Path folder=Path.of(item.folder());Path name=folder.getFileName();return (name==null?item.folder():name.toString())+" · "+folder;}catch(RuntimeException e){return item.folder();}}
    private static TextArea readOnlyText(String content) { TextArea text = new TextArea(content); text.setEditable(false); text.setWrapText(true); return text; }
    private static TextArea previewText(byte[] bytes) { String value = bytes == null ? "[File không tồn tại]" : PreviewText.editable(bytes) ? new String(bytes, StandardCharsets.UTF_8) : "[File nhị phân, encoding khác UTF-8 hoặc quá lớn. Chọn giữ một phiên bản để bảo toàn bytes.]"; TextArea text = readOnlyText(value); text.getStyleClass().add("mono"); return text; }
    private static VBox placeholder(String title, String hint) { VBox box = new VBox(8, label(title, "empty-title"), label(hint, "muted")); box.setAlignment(Pos.CENTER); box.setPadding(new Insets(28)); return box; }
    private static VBox card(Node... nodes) { VBox box = new VBox(12, nodes); box.getStyleClass().add("card"); return box; }
    private static ScrollPane pageScroll(VBox page,String id) { page.setMinHeight(560); ScrollPane scroll=new ScrollPane(page);scroll.setId(id);scroll.setFitToWidth(true);scroll.setFitToHeight(true);scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);return scroll; }
    private static Tab tab(String title, Node content) { Tab tab = new Tab(title, content); tab.setClosable(false); return tab; }
    private static MenuItem item(String title, Runnable action) { MenuItem item = new MenuItem(title); item.setOnAction(event -> action.run()); return item; }
    private Button button(String title, Runnable action, String style) { Button button = new Button(title); button.getStyleClass().add(style); button.setOnAction(event -> { try { action.run(); } catch (Exception failure) { error(failure); } }); return button; }
    private static void visible(Node node, boolean value) { node.setVisible(value); node.setManaged(value); }
    private static String roleName(String role) { return switch (role) { case "ADMIN" -> "Điều phối"; case "OBSERVER" -> "Chỉ xem"; default -> "Thành viên"; }; }
    private void style(Scene scene) { var css = getClass().getResource("/vn/peercode/ui/desktop.css"); if (css != null) scene.getStylesheets().add(css.toExternalForm()); }
    private void message(String text) { notice.setText(text == null ? "" : text); visible(notice, text != null && !text.isBlank()); }
    private void error(Exception failure) { message(failure.getMessage() == null ? "Thao tác chưa hoàn tất" : failure.getMessage()); }
    private void later(Runnable action) { if (!stopped) Platform.runLater(() -> { if (!stopped) action.run(); }); }
    @Override public void stop() { stopped = true; inspectionGeneration++; refresh.shutdownNow(); io.shutdownNow(); lifecycle.close(); if (helpCenter != null) helpCenter.close(); if (discovery != null) discovery.close(); if (lanWindow != null) lanWindow.hide(); }
    public static void main(String[] args) { launch(args); }
}
