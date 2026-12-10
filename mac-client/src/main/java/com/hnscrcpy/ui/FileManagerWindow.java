package com.hnscrcpy.ui;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.files.AdbFileBackend;
import com.hnscrcpy.files.HarmonyFileBackend;
import com.hnscrcpy.files.RemoteFileBackend;
import com.hnscrcpy.files.RemoteFileEntry;
import com.hnscrcpy.util.AppConfig;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * UniLink 跨平台无线文件管理窗口（支持 Android /sdcard 全读写 + 鸿蒙 UniLink 伴侣双向互传）。
 * 支持 Finder 拖拽上传、多选下载、双击快速预览、新建文件夹、重命名与删除。
 */
public final class FileManagerWindow {

    private static final Logger log = LoggerFactory.getLogger(FileManagerWindow.class);

    private static final String CSS = """
            .fm-root {
                -fx-background-color: #0b0e14;
                -fx-font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "SF Pro Text", "PingFang SC", "Segoe UI", "Microsoft YaHei UI", sans-serif;
            }
            .fm-root .label { -fx-text-fill: #cbd5e1; }
            .fm-sidebar {
                -fx-background-color: #10141f;
                -fx-border-color: #1c2233;
                -fx-border-width: 0 1 0 0;
            }
            .fm-side-title {
                -fx-text-fill: #52607a;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
            }
            .fm-bookmark {
                -fx-background-color: transparent;
                -fx-text-fill: #94a3b8;
                -fx-alignment: CENTER_LEFT;
                -fx-background-radius: 9;
                -fx-padding: 7 10 7 10;
                -fx-cursor: hand;
                -fx-font-size: 12.5px;
            }
            .fm-bookmark:hover {
                -fx-background-color: rgba(255,255,255,0.05);
                -fx-text-fill: #e2e8f0;
            }
            .fm-bookmark-active {
                -fx-background-color: rgba(99,102,241,0.22);
                -fx-text-fill: #f8fafc;
                -fx-font-weight: bold;
            }
            .fm-bookmark-active:hover {
                -fx-background-color: rgba(99,102,241,0.28);
            }
            .fm-toolbar {
                -fx-background-color: #121723;
                -fx-border-color: #1e2638;
                -fx-border-width: 0 0 1 0;
            }
            .fm-btn {
                -fx-background-color: #181e2d;
                -fx-text-fill: #cbd5e1;
                -fx-border-color: #28324a;
                -fx-border-radius: 8;
                -fx-background-radius: 8;
                -fx-padding: 5 11 5 11;
                -fx-cursor: hand;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
            }
            .fm-btn:hover { -fx-background-color: #222a3e; -fx-border-color: #3d4c70; -fx-text-fill: #f8fafc; }
            .fm-btn-primary {
                -fx-background-color: linear-gradient(to bottom, #6366f1, #4f46e5);
                -fx-text-fill: #ffffff;
                -fx-border-color: transparent;
                -fx-background-radius: 8;
                -fx-padding: 5 13 5 13;
                -fx-cursor: hand;
                -fx-font-size: 12px;
                -fx-font-weight: bold;
            }
            .fm-btn-primary:hover { -fx-background-color: #4f46e5; }
            .fm-btn-danger {
                -fx-background-color: rgba(239,68,68,0.16);
                -fx-text-fill: #fca5a5;
                -fx-border-color: rgba(248,113,113,0.30);
                -fx-border-radius: 8;
                -fx-background-radius: 8;
                -fx-padding: 5 11 5 11;
                -fx-cursor: hand;
                -fx-font-size: 12px;
                -fx-font-weight: bold;
            }
            .fm-btn-danger:hover { -fx-background-color: rgba(239,68,68,0.28); }
            .fm-path-field {
                -fx-background-color: #0b0e14;
                -fx-text-fill: #f1f5f9;
                -fx-border-color: #232c42;
                -fx-border-radius: 8;
                -fx-background-radius: 8;
                -fx-padding: 6 10 6 10;
                -fx-font-size: 12px;
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
            }
            .fm-table {
                -fx-background-color: #0d111a;
                -fx-control-inner-background: #0d111a;
                -fx-table-cell-border-color: #182032;
                -fx-border-color: transparent;
            }
            .fm-table .column-header-background {
                -fx-background-color: #121723;
            }
            .fm-table .column-header, .fm-table .filler {
                -fx-background-color: #121723;
                -fx-border-color: transparent #1e2638 #1e2638 transparent;
            }
            .fm-table .column-header .label {
                -fx-text-fill: #8896ab;
                -fx-font-size: 11.5px;
                -fx-font-weight: bold;
            }
            .fm-table .table-row-cell {
                -fx-cell-size: 34px;
                -fx-background-color: #0d111a;
                -fx-text-fill: #e2e8f0;
            }
            .fm-table .table-row-cell:odd {
                -fx-background-color: #101521;
            }
            .fm-table .table-row-cell:filled:selected {
                -fx-background-color: rgba(99,102,241,0.25);
            }
            .fm-table .table-cell {
                -fx-text-fill: #e2e8f0;
                -fx-font-size: 12.5px;
            }
            .fm-status {
                -fx-background-color: #0b0e14;
                -fx-border-color: #1c2233;
                -fx-border-width: 1 0 0 0;
            }
            .fm-companion-card {
                -fx-background-color: #141926;
                -fx-background-radius: 11;
                -fx-border-color: #222b40;
                -fx-border-radius: 11;
                -fx-padding: 10;
            }
            """;

    private final Stage stage = new Stage();
    private final DeviceInfo device;
    private final RemoteFileBackend backend;
    private final ExecutorService worker;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final ObservableList<RemoteFileEntry> items = FXCollections.observableArrayList();
    private final TableView<RemoteFileEntry> table = new TableView<>(items);
    private final TextField pathField = new TextField();
    private final Label statusLabel = new Label("就绪");
    private final Label companionLabel = new Label();
    private final ProgressBar progressBar = new ProgressBar(0);
    private final List<Button> bookmarkButtons = new java.util.ArrayList<>();

    private volatile String currentPath;
    private Runnable onClosed = () -> { };

    public FileManagerWindow(DeviceInfo device, HdcClient hdc, AdbClient adb, AppConfig config) {
        this.device = device;
        this.backend = device.isAndroid()
                ? new AdbFileBackend(adb, device.serial())
                : new HarmonyFileBackend(hdc, device.serial(), config);
        this.currentPath = backend.defaultPath();
        this.worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "file-manager-" + device.serial());
            t.setDaemon(true);
            return t;
        });
    }

    public void setOnClosed(Runnable onClosed) {
        this.onClosed = onClosed != null ? onClosed : () -> { };
    }

    public void open() {
        BorderPane root = new BorderPane();
        root.getStyleClass().add("fm-root");
        root.getStylesheets().add(UiStyles.dataUrl(CSS));

        root.setLeft(buildSidebar());
        root.setTop(buildToolbar());
        root.setCenter(buildTable());
        root.setBottom(buildStatusBar());

        if (backend.supportsCompanionLaunch()) {
            backend.setCompanionEventListener(
                    msg -> Platform.runLater(() -> {
                        companionLabel.setText(msg);
                        statusLabel.setText(msg);
                        if (HarmonyFileBackend.PATH_COMPANION_INBOX.equals(currentPath)) {
                            loadDirectory(currentPath);
                        }
                    }),
                    file -> Platform.runLater(() -> {
                        statusLabel.setText("📥 已收到手机文件: " + file.getFileName()
                                + "（已保存至 ~/Downloads/UniLink）");
                        if (HarmonyFileBackend.PATH_MAC_DOWNLOADS.equals(currentPath)) {
                            loadDirectory(currentPath);
                        }
                    }));
        }

        Scene scene = new Scene(root, 860, 580);
        stage.setTitle("UniLink 文件管理 — [" + device.platform().label() + "] " + device.displayName());
        stage.getIcons().add(new javafx.scene.image.Image(getClass().getResourceAsStream("/icon.png")));
        stage.setMinWidth(680);
        stage.setMinHeight(440);
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> close());
        stage.setOnHidden(e -> close());
        stage.show();

        loadDirectory(currentPath);
    }

    public void requestFocus() {
        if (stage.isIconified()) {
            stage.setIconified(false);
        }
        stage.toFront();
        stage.requestFocus();
    }

    private VBox buildSidebar() {
        VBox side = new VBox(6);
        side.getStyleClass().add("fm-sidebar");
        side.setPadding(new Insets(14, 12, 14, 12));
        side.setPrefWidth(198);
        side.setMinWidth(180);

        Label title = new Label("快捷位置");
        title.getStyleClass().add("fm-side-title");
        side.getChildren().add(title);

        for (RemoteFileBackend.Bookmark bm : backend.bookmarks()) {
            Button btn = new Button(bm.label());
            btn.getStyleClass().add("fm-bookmark");
            btn.setMaxWidth(Double.MAX_VALUE);
            btn.setUserData(bm.path());
            btn.setOnAction(e -> loadDirectory(bm.path()));
            bookmarkButtons.add(btn);
            side.getChildren().add(btn);
        }

        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);
        side.getChildren().add(spacer);

        if (backend.supportsCompanionLaunch()) {
            VBox card = new VBox(8);
            card.getStyleClass().add("fm-companion-card");
            Label cardTitle = new Label("UniLink 伴侣互传");
            cardTitle.setStyle("-fx-font-weight: bold; -fx-font-size: 12px; -fx-text-fill: #1f2937;");
            companionLabel.setText("⚪ 打开手机「UniLink 伴侣」即可收发相册/文件");
            companionLabel.setWrapText(true);
            companionLabel.setStyle("-fx-font-size: 11px; -fx-text-fill: #6b7280;");

            Button wakeBtn = new Button("📲 唤醒手机伴侣");
            wakeBtn.getStyleClass().add("fm-btn-primary");
            wakeBtn.setMaxWidth(Double.MAX_VALUE);
            wakeBtn.setOnAction(e -> {
                backend.launchCompanion();
                statusLabel.setText("正在手机上拉起「UniLink 伴侣」…");
            });
            card.getChildren().addAll(cardTitle, companionLabel, wakeBtn);
            side.getChildren().add(card);
        }

        Button openDownloads = new Button("📂 打开 Mac 接收目录");
        openDownloads.getStyleClass().add("fm-btn");
        openDownloads.setMaxWidth(Double.MAX_VALUE);
        openDownloads.setOnAction(e -> openMacDownloadsDir());
        side.getChildren().add(openDownloads);

        return side;
    }

    private VBox buildToolbar() {
        Button upBtn = new Button("⬆ 上级");
        upBtn.getStyleClass().add("fm-btn");
        upBtn.setOnAction(e -> {
            if (backend.canNavigateUp(currentPath)) {
                loadDirectory(backend.parentPath(currentPath));
            }
        });

        Button refreshBtn = new Button("↻ 刷新");
        refreshBtn.getStyleClass().add("fm-btn");
        refreshBtn.setOnAction(e -> loadDirectory(currentPath));

        pathField.getStyleClass().add("fm-path-field");
        HBox.setHgrow(pathField, Priority.ALWAYS);
        pathField.setOnAction(e -> {
            String typed = pathField.getText().trim();
            if (!typed.isEmpty()) {
                loadDirectory(typed);
            }
        });

        Button uploadBtn = new Button("⬆ 上传到手机");
        uploadBtn.getStyleClass().add("fm-btn-primary");
        uploadBtn.setTooltip(new Tooltip("也可直接从访达拖拽文件到下方列表"));
        uploadBtn.setOnAction(e -> onUploadFiles());

        Button downloadBtn = new Button("⬇ 下载到 Mac");
        downloadBtn.getStyleClass().add("fm-btn");
        downloadBtn.setOnAction(e -> onDownloadSelected());

        Button mkdirBtn = new Button("📁 新建目录");
        mkdirBtn.getStyleClass().add("fm-btn");
        mkdirBtn.setOnAction(e -> onMkdir());

        Button renameBtn = new Button("重命名");
        renameBtn.getStyleClass().add("fm-btn");
        renameBtn.setOnAction(e -> onRenameSelected());

        Button deleteBtn = new Button("删除");
        deleteBtn.getStyleClass().add("fm-btn-danger");
        deleteBtn.setOnAction(e -> onDeleteSelected());

        HBox row1 = new HBox(8, upBtn, refreshBtn, pathField);
        row1.setAlignment(Pos.CENTER_LEFT);

        HBox row2 = new HBox(8, uploadBtn, downloadBtn, mkdirBtn, renameBtn, deleteBtn);
        row2.setAlignment(Pos.CENTER_LEFT);

        VBox bar = new VBox(8, row1, row2);
        bar.getStyleClass().add("fm-toolbar");
        bar.setPadding(new Insets(10, 14, 10, 14));
        return bar;
    }

    private TableView<RemoteFileEntry> buildTable() {
        table.getStyleClass().add("fm-table");
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("目录为空（可直接从访达拖拽文件到此处上传到手机）"));

        TableColumn<RemoteFileEntry, String> nameCol = new TableColumn<>("名称");
        nameCol.setPrefWidth(360);
        nameCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().iconGlyph() + "  " + c.getValue().name()));

        TableColumn<RemoteFileEntry, String> sizeCol = new TableColumn<>("大小");
        sizeCol.setPrefWidth(110);
        sizeCol.setStyle("-fx-alignment: CENTER-RIGHT;");
        sizeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().formattedSize()));

        TableColumn<RemoteFileEntry, String> timeCol = new TableColumn<>("修改时间");
        timeCol.setPrefWidth(160);
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().modifiedDisplay()));

        table.getColumns().setAll(nameCol, sizeCol, timeCol);

        table.setRowFactory(tv -> {
            TableRow<RemoteFileEntry> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    RemoteFileEntry item = row.getItem();
                    if (item.directory()) {
                        loadDirectory(item.path());
                    } else {
                        previewFile(item);
                    }
                }
            });
            return row;
        });

        // Finder 拖拽上传
        table.setOnDragOver(e -> {
            if (e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
            }
            e.consume();
        });
        table.setOnDragDropped(e -> {
            List<File> files = e.getDragboard().getFiles();
            boolean ok = files != null && !files.isEmpty();
            if (ok) {
                uploadFiles(files);
            }
            e.setDropCompleted(ok);
            e.consume();
        });

        return table;
    }

    private HBox buildStatusBar() {
        statusLabel.setStyle("-fx-text-fill: #4b5563; -fx-font-size: 12px;");
        progressBar.setPrefWidth(150);
        progressBar.setVisible(false);

        Label hint = new Label(backend.backendSummary());
        hint.setStyle("-fx-text-fill: #9ca3af; -fx-font-size: 11px;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox bar = new HBox(12, statusLabel, spacer, progressBar, hint);
        bar.getStyleClass().add("fm-status");
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(8, 14, 8, 14));
        return bar;
    }

    private void highlightActiveBookmark(String path) {
        for (Button b : bookmarkButtons) {
            b.getStyleClass().remove("fm-bookmark-active");
            if (path.equals(b.getUserData())) {
                b.getStyleClass().add("fm-bookmark-active");
            }
        }
    }

    private void loadDirectory(String path) {
        this.currentPath = path;
        pathField.setText(path);
        highlightActiveBookmark(path);
        setBusy(true, "正在读取 " + path + " …");
        worker.execute(() -> {
            try {
                List<RemoteFileEntry> list = backend.list(path);
                Platform.runLater(() -> {
                    items.setAll(list);
                    if (HarmonyFileBackend.PATH_COMPANION_INBOX.equals(path) && !backend.isCompanionConnected()) {
                        table.setPlaceholder(new Label(
                                "请点击左侧「唤醒手机伴侣」打开手机端 UniLink 伴侣，\n即可双向收发照片与文件（拖拽文件到此处也可直接发送）"));
                    } else {
                        table.setPlaceholder(new Label("目录为空（可直接从访达拖拽文件到此处上传）"));
                    }
                    setBusy(false, "共 " + list.size() + " 项  ·  " + path);
                });
            } catch (Exception ex) {
                log.warn("list dir {} failed: {}", path, ex.toString());
                Platform.runLater(() -> setBusy(false, "读取失败: " + ex.getMessage()));
            }
        });
    }

    private void onUploadFiles() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择要上传到手机的文件");
        List<File> files = chooser.showOpenMultipleDialog(stage);
        if (files != null && !files.isEmpty()) {
            uploadFiles(files);
        }
    }

    private void uploadFiles(List<File> files) {
        String targetDir = currentPath;
        setBusy(true, "正在上传 " + files.size() + " 个文件到 " + targetDir + " …");
        worker.execute(() -> {
            int ok = 0;
            String lastErr = null;
            for (File f : files) {
                if (f.isDirectory()) {
                    continue;
                }
                int idx = ok + 1;
                Platform.runLater(() -> statusLabel.setText(
                        "⬆ 正在上传 (" + idx + "/" + files.size() + "): " + f.getName()));
                try {
                    backend.upload(f.toPath(), targetDir);
                    ok++;
                } catch (Exception ex) {
                    lastErr = ex.getMessage();
                    log.warn("upload {} failed: {}", f.getName(), ex.toString());
                }
            }
            int finalOk = ok;
            String err = lastErr;
            Platform.runLater(() -> {
                if (err != null) {
                    setBusy(false, "已上传 " + finalOk + " 个，部分失败: " + err);
                } else {
                    setBusy(false, "✅ 已成功上传 " + finalOk + " 个文件");
                }
                loadDirectory(currentPath);
            });
        });
    }

    private void onDownloadSelected() {
        List<RemoteFileEntry> selected = List.copyOf(table.getSelectionModel().getSelectedItems());
        if (selected.isEmpty()) {
            statusLabel.setText("请先选中要下载的文件");
            return;
        }
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("选择下载保存目录");
        Path defaultDir = Path.of(System.getProperty("user.home"), "Downloads", "UniLink");
        try {
            Files.createDirectories(defaultDir);
            chooser.setInitialDirectory(defaultDir.toFile());
        } catch (Exception ignored) {
        }
        File destDir = chooser.showDialog(stage);
        if (destDir == null) {
            return;
        }
        setBusy(true, "正在下载 " + selected.size() + " 项…");
        worker.execute(() -> {
            int ok = 0;
            String lastErr = null;
            for (RemoteFileEntry entry : selected) {
                int idx = ok + 1;
                Platform.runLater(() -> statusLabel.setText(
                        "⬇ 正在下载 (" + idx + "/" + selected.size() + "): " + entry.name()));
                try {
                    Path out = destDir.toPath().resolve(entry.name());
                    backend.download(entry, out);
                    ok++;
                } catch (Exception ex) {
                    lastErr = ex.getMessage();
                }
            }
            int finalOk = ok;
            String err = lastErr;
            Platform.runLater(() -> setBusy(false, err != null
                    ? ("已下载 " + finalOk + " 项，部分失败: " + err)
                    : ("✅ 已下载 " + finalOk + " 项至 " + destDir.getAbsolutePath())));
        });
    }

    private void previewFile(RemoteFileEntry entry) {
        setBusy(true, "正在拉取预览: " + entry.name() + " …");
        worker.execute(() -> {
            try {
                Path target;
                if (Files.isRegularFile(Path.of(entry.path()))) {
                    target = Path.of(entry.path());
                } else {
                    Path tmpDir = Path.of(System.getProperty("java.io.tmpdir"), "unilink-preview");
                    Files.createDirectories(tmpDir);
                    target = tmpDir.resolve(entry.name());
                    backend.download(entry, target);
                }
                String cmd = com.hnscrcpy.util.Platform.isMac() ? "open"
                        : (com.hnscrcpy.util.Platform.isWindows() ? "explorer" : "xdg-open");
                new ProcessBuilder(cmd, target.toString()).start();
                Platform.runLater(() -> setBusy(false, "已打开预览: " + entry.name()));
            } catch (Exception ex) {
                Platform.runLater(() -> setBusy(false, "预览失败: " + ex.getMessage()));
            }
        });
    }

    private void onMkdir() {
        TextInputDialog dialog = new TextInputDialog();
        dialog.initOwner(stage);
        dialog.setTitle("新建文件夹");
        dialog.setHeaderText("在 " + currentPath + " 下创建新目录");
        dialog.setContentText("目录名称:");
        Optional<String> res = dialog.showAndWait();
        if (res.isEmpty() || res.get().isBlank()) {
            return;
        }
        String name = res.get().trim();
        setBusy(true, "正在创建目录 " + name + " …");
        worker.execute(() -> {
            try {
                backend.mkdir(currentPath, name);
                Platform.runLater(() -> {
                    setBusy(false, "✅ 已创建目录: " + name);
                    loadDirectory(currentPath);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> setBusy(false, ex.getMessage()));
            }
        });
    }

    private void onRenameSelected() {
        RemoteFileEntry sel = table.getSelectionModel().getSelectedItem();
        if (sel == null) {
            statusLabel.setText("请先选中一个项目");
            return;
        }
        TextInputDialog dialog = new TextInputDialog(sel.name());
        dialog.initOwner(stage);
        dialog.setTitle("重命名");
        dialog.setHeaderText("重命名 " + sel.name());
        dialog.setContentText("新名称:");
        Optional<String> res = dialog.showAndWait();
        if (res.isEmpty() || res.get().isBlank() || res.get().trim().equals(sel.name())) {
            return;
        }
        String newName = res.get().trim();
        setBusy(true, "正在重命名…");
        worker.execute(() -> {
            try {
                backend.rename(sel, newName);
                Platform.runLater(() -> {
                    setBusy(false, "✅ 已重命名为: " + newName);
                    loadDirectory(currentPath);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> setBusy(false, ex.getMessage()));
            }
        });
    }

    private void onDeleteSelected() {
        List<RemoteFileEntry> selected = List.copyOf(table.getSelectionModel().getSelectedItems());
        if (selected.isEmpty()) {
            statusLabel.setText("请先选中要删除的项目");
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "确定永久删除选中的 " + selected.size() + " 个项目吗？此操作无法撤销。",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(stage);
        confirm.setTitle("确认删除");
        confirm.setHeaderText(null);
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        setBusy(true, "正在删除 " + selected.size() + " 项…");
        worker.execute(() -> {
            String err = null;
            for (RemoteFileEntry entry : selected) {
                try {
                    backend.delete(entry);
                } catch (Exception ex) {
                    err = ex.getMessage();
                }
            }
            String finalErr = err;
            Platform.runLater(() -> {
                setBusy(false, finalErr != null ? ("部分删除失败: " + finalErr) : "✅ 删除完成");
                loadDirectory(currentPath);
            });
        });
    }

    private void openMacDownloadsDir() {
        try {
            Path dir = Path.of(System.getProperty("user.home"), "Downloads", "UniLink");
            Files.createDirectories(dir);
            String cmd = com.hnscrcpy.util.Platform.isMac() ? "open"
                    : (com.hnscrcpy.util.Platform.isWindows() ? "explorer" : "xdg-open");
            new ProcessBuilder(cmd, dir.toString()).start();
        } catch (Exception ex) {
            statusLabel.setText("打开目录失败: " + ex.getMessage());
        }
    }

    private void setBusy(boolean busy, String msg) {
        statusLabel.setText(msg);
        progressBar.setVisible(busy);
        progressBar.setProgress(busy ? ProgressBar.INDETERMINATE_PROGRESS : 0);
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        worker.shutdownNow();
        Thread cleaner = new Thread(backend::close, "file-manager-close");
        cleaner.setDaemon(true);
        cleaner.start();
        Runnable cb = onClosed;
        onClosed = () -> { };
        cb.run();
    }
}
