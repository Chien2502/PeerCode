package vn.peercode.ui;

import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.*;

/** Searchable offline guide; opening help never starts a session or changes code. */
public final class HelpCenter {
    private final Dialog<ButtonType> dialog = new Dialog<>();
    private final TextField search = new TextField();
    private final ListView<UserGuide.Topic> topics = new ListView<>();
    private final VBox article = new VBox(14);
    private final ScrollPane scroll = new ScrollPane(article);
    private final Consumer<UserGuide.Destination> navigate;

    public HelpCenter(Window owner, Consumer<UserGuide.Destination> navigate) {
        this.navigate = navigate;
        dialog.initOwner(owner);
        dialog.initModality(Modality.NONE);
        dialog.setTitle("Hướng dẫn sử dụng PeerCode");
        dialog.setResizable(true);
        dialog.getDialogPane().setId("helpCenter");
        var css = getClass().getResource("/vn/peercode/ui/desktop.css");
        if (css != null) dialog.getDialogPane().getStylesheets().add(css.toExternalForm());
        search.setId("helpSearch");
        search.setPromptText("Tìm: bắt đầu, conflict, xuất nhánh, mất kết nối…");
        search.setAccessibleText("Tìm trong hướng dẫn sử dụng; có thể gõ không dấu");
        Button clear = new Button("Xóa tìm kiếm");
        clear.getStyleClass().add("secondary");
        clear.disableProperty().bind(search.textProperty().isEmpty());
        clear.setOnAction(e -> { search.clear(); search.requestFocus(); });
        HBox searchBar = new HBox(8, search, clear);
        HBox.setHgrow(search, Priority.ALWAYS);
        topics.setId("helpTopics");
        topics.setPrefWidth(215);
        topics.setMinWidth(185);
        topics.setMaxWidth(240);
        topics.setPlaceholder(label("Không có mục phù hợp. Thử từ khóa ngắn hơn hoặc xóa tìm kiếm.", "muted"));
        topics.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(UserGuide.Topic topic, boolean empty) {
                super.updateItem(topic, empty);
                setText(null);
                if (empty || topic == null) setGraphic(null);
                else {
                    Label title = label(topic.title(), "row-title");
                    // Leave room for cell padding, borders and the vertical scrollbar.
                    title.prefWidthProperty().bind(view.widthProperty().subtract(60));
                    setGraphic(title);
                }
            }
        });
        article.setId("helpArticle");
        article.getStyleClass().add("help-article");
        article.setPadding(new Insets(6, 14, 16, 14));
        scroll.setId("helpArticleScroll");
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        HBox body = new HBox(12, topics, scroll);
        HBox.setHgrow(scroll, Priority.ALWAYS);
        VBox.setVgrow(body, Priority.ALWAYS);
        VBox content = new VBox(14, label("Hướng dẫn sử dụng", "result-title"),
            label("Đọc theo việc cần làm. Hướng dẫn luôn có sẵn, kể cả khi chưa kết nối mạng.", "muted"), searchBar, body);
        content.setPrefSize(850, 535);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        ((Button) dialog.getDialogPane().lookupButton(ButtonType.CLOSE)).setText("Đóng hướng dẫn");
        search.textProperty().addListener((o, before, after) -> filter());
        topics.getSelectionModel().selectedItemProperty().addListener((o, before, after) -> showArticle(after));
    }

    public void show(String topicId) {
        search.clear();
        topics.getItems().setAll(UserGuide.topics());
        topics.getSelectionModel().select(UserGuide.topic(topicId));
        if (!dialog.isShowing()) dialog.show();
        Window window = dialog.getDialogPane().getScene().getWindow();
        Window owner = dialog.getOwner();
        var bounds = Screen.getScreensForRectangle(owner.getX(), owner.getY(), owner.getWidth(), owner.getHeight())
            .stream().findFirst().orElse(Screen.getPrimary()).getVisualBounds();
        window.setWidth(Math.min(930, bounds.getWidth() - 32));
        window.setHeight(Math.min(670, bounds.getHeight() - 32));
        window.setX(bounds.getMinX() + (bounds.getWidth() - window.getWidth()) / 2);
        window.setY(bounds.getMinY() + (bounds.getHeight() - window.getHeight()) / 2);
        window.requestFocus();
        topics.scrollTo(topics.getSelectionModel().getSelectedIndex());
    }

    private void filter() {
        UserGuide.Topic selected = topics.getSelectionModel().getSelectedItem();
        topics.getItems().setAll(UserGuide.search(search.getText()));
        if (selected != null && topics.getItems().contains(selected)) topics.getSelectionModel().select(selected);
        else if (!topics.getItems().isEmpty()) topics.getSelectionModel().selectFirst();
        else showArticle(null);
    }

    private void showArticle(UserGuide.Topic topic) {
        article.getChildren().clear();
        scroll.setVvalue(0);
        if (topic == null) {
            article.getChildren().addAll(label("Chưa tìm thấy nội dung", "section-title"),
                label("Thử một từ khóa như LAN, nháp hoặc CLEAN. Có thể tìm bằng tiếng Việt không dấu.", "muted"));
            return;
        }
        article.getChildren().addAll(label(topic.title(), "section-title"), label(topic.summary(), "muted"));
        for (var section : topic.sections()) {
            VBox step = new VBox(5, label(section.title(), "row-title"), label(section.text(), "help-body"));
            article.getChildren().add(step);
        }
        if (navigate == null) return;
        Button action = new Button(topic.actionLabel());
        action.setId("helpNavigate");
        action.getStyleClass().add("secondary");
        action.setWrapText(true);
        action.setOnAction(e -> { dialog.close(); navigate.accept(topic.destination()); });
        article.getChildren().add(action);
    }
    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMaxWidth(Double.MAX_VALUE);
        label.getStyleClass().add(style);
        return label;
    }
    public void close() { dialog.close(); }
}
