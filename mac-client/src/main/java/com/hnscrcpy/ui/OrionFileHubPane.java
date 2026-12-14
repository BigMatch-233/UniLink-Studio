package com.hnscrcpy.ui;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.files.AdbFileBackend;
import com.hnscrcpy.files.BatchTransferManager;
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
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Orion 风格跨平台批量文件管理与 3 路并发传输中心：
 * 可直接嵌入主工作台「相册与文件」页，也可被独立 {@link FileManagerWindow} 窗口复用。
 * <p>
 * 特性：左侧快捷书签、实时目录搜索与类型筛选胶囊、复选框批量勾选 + 底部悬浮操作胶囊、
 * 文件/文件夹递归拖拽导入与批量导出、右侧 3 路并发传输队列抽屉（含实时速率曲线、冲突策略、取消与失败重试）。
 */
public final class OrionFileHubPane extends VBox implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OrionFileHubPane.class);

    private enum TypeFilter {
        ALL("全部"),
        DIR("文件夹"),
        IMAGE("图片"),
        VIDEO("视频"),
        DOC("文档"),
        PKG("APK");

        final String label;

        TypeFilter(String label) {
            this.label = label;
        }
    }

    private final DeviceInfo device;
    private final RemoteFileBackend backend;
    private final BatchTransferManager transferManager;
    private final ExecutorService dirWorker;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final VBox bookmarkBox = new VBox(4);
    private final List<Button> bookmarkButtons = new ArrayList<>();
    private final Label companionStatusLbl = new Label("打开手机「UniLink 伴侣」即可收发文件");

    private final TextField pathField = new TextField();
    private final TextField searchField = new TextField();
    private final List<Button> filterButtons = new ArrayList<>();
    private TypeFilter activeFilter = TypeFilter.ALL;

    private List<RemoteFileEntry> allEntries = List.of();
    private final ObservableList<RemoteFileEntry> visibleEntries = FXCollections.observableArrayList();
    private final Set<String> checkedPaths = new LinkedHashSet<>();
    private final CheckBox selectAllCheck = new CheckBox();
    private boolean updatingSelectAll;

    private final TableView<RemoteFileEntry> table = new TableView<>(visibleEntries);
    private final HBox floatActionBar = new HBox(10);
    private final Label floatCountLbl = new Label();
    private final Button floatRenameBtn = new Button("重命名");
    private final Label statusLine = new Label("就绪");

    // 右侧 Orion 批量传输队列抽屉
    private final VBox queueDrawer = new VBox(10);
    private final Label queueModePill = new Label();
    private final Label queueSpeedLbl = new Label("空闲就绪");
    private final Label queueProgressSub = new Label("已完成 0 / 0");
    private final Region queueOverallFill = new Region();
    private final StackPane queueOverallTrack = new StackPane();
    private final Canvas sparkCanvas = new Canvas(224, 52);
    private final Deque<Double> speedHistory = new ArrayDeque<>(32);
    private final VBox queueItemsBox = new VBox(8);
    private final Button retryBtn = new Button("重试失败");
    private final Button cancelBtn = new Button("取消");
    private final Button clearBtn = new Button("清空");
    private boolean queueDrawerVisible = true;

    private volatile String currentPath;

    public OrionFileHubPane(DeviceInfo device, HdcClient hdc, AdbClient adb, AppConfig config) {
        this.device = device;
        this.backend = device.isAndroid()
                ? new AdbFileBackend(adb, device.serial())
                : new HarmonyFileBackend(hdc, device.serial(), config);
        int concurrency = device.isAndroid() ? 3 : 1;
        this.transferManager = new BatchTransferManager(backend, concurrency);
        this.currentPath = backend.defaultPath();
        this.dirWorker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "orion-file-dir-" + device.serial());
            t.setDaemon(true);
            return t;
        });

        setSpacing(10);
        setMinSize(0, 0);

        HBox mainRow = new HBox(12, buildBookmarkRail(), buildCenterColumn(), buildQueueDrawer());
        mainRow.setMinSize(0, 0);
        VBox.setVgrow(mainRow, Priority.ALWAYS);

        statusLine.getStyleClass().add("wb-hint");
        Label backendDesc = new Label(backend.backendSummary());
        backendDesc.getStyleClass().add("wb-mono-sub");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox footer = new HBox(12, statusLine, sp, backendDesc);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.setPadding(new Insets(2, 4, 0, 4));

        getChildren().addAll(mainRow, footer);

        transferManager.setListener(snap -> Platform.runLater(() -> renderQueueSnapshot(snap)));
        transferManager.setOnBatchIdle(() -> Platform.runLater(() -> loadDirectory(currentPath)));

        if (backend.supportsCompanionLaunch()) {
            backend.setCompanionEventListener(
                    msg -> Platform.runLater(() -> {
                        companionStatusLbl.setText(msg);
                        statusLine.setText(msg);
                        if (HarmonyFileBackend.PATH_COMPANION_INBOX.equals(currentPath)) {
                            loadDirectory(currentPath);
                        }
                    }),
                    file -> Platform.runLater(() -> {
                        statusLine.setText("已收到手机文件: " + file.getFileName() + "（保存在 ~/Downloads/UniLink）");
                        if (HarmonyFileBackend.PATH_MAC_DOWNLOADS.equals(currentPath)) {
                            loadDirectory(currentPath);
                        }
                    }));
        }

        WorkbenchStyles.addThemeListener(dark -> Platform.runLater(this::redrawSparkline));
        redrawSparkline();
        loadDirectory(currentPath);
    }

    public DeviceInfo device() {
        return device;
    }

    private VBox buildBookmarkRail() {
        Label railTitle = new Label("快捷位置");
        railTitle.getStyleClass().add("wb-nav-section");
        railTitle.setPadding(new Insets(2, 0, 6, 8));

        bookmarkBox.getChildren().clear();
        bookmarkButtons.clear();
        for (RemoteFileBackend.Bookmark bm : backend.bookmarks()) {
            String cleanLabel = bm.label().replaceAll("^[\\p{So}\\p{Cn}\\uFE0F\\s]+", "").trim();
            if (cleanLabel.isEmpty()) {
                cleanLabel = bm.label();
            }
            Button btn = new Button(cleanLabel);
            btn.getStyleClass().add("wb-bookmark-btn");
            btn.setGraphic(bookmarkIcon(bm.path()));
            btn.setMaxWidth(Double.MAX_VALUE);
            btn.setUserData(bm.path());
            btn.setTooltip(new Tooltip(bm.path()));
            btn.setOnAction(e -> loadDirectory(bm.path()));
            bookmarkButtons.add(btn);
            bookmarkBox.getChildren().add(btn);
        }

        VBox rail = new VBox(6, railTitle, bookmarkBox);
        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);
        rail.getChildren().add(spacer);

        if (backend.supportsCompanionLaunch()) {
            Label cTitle = new Label("UniLink 伴侣互传");
            cTitle.getStyleClass().add("wb-card-title");
            companionStatusLbl.getStyleClass().add("wb-hint");
            companionStatusLbl.setWrapText(true);
            Button wakeBtn = new Button("唤醒手机伴侣");
            wakeBtn.getStyleClass().add("wb-btn-primary");
            wakeBtn.setMaxWidth(Double.MAX_VALUE);
            wakeBtn.setOnAction(e -> {
                backend.launchCompanion();
                statusLine.setText("正在手机上拉起「UniLink 伴侣」…");
            });
            VBox cCard = new VBox(7, cTitle, companionStatusLbl, wakeBtn);
            cCard.getStyleClass().add("wb-card-compact");
            rail.getChildren().add(cCard);
        }

        Button openLocal = new Button("电脑接收目录");
        openLocal.getStyleClass().add("wb-btn-secondary");
        openLocal.setGraphic(UiIcons.stroke(UiIcons.EXTERNAL, 12, "#8a94a6"));
        openLocal.setMaxWidth(Double.MAX_VALUE);
        openLocal.setOnAction(e -> openLocalDownloadsDir());
        rail.getChildren().add(openLocal);

        rail.getStyleClass().add("wb-file-rail");
        rail.setMinWidth(162);
        rail.setPrefWidth(174);
        rail.setMaxWidth(186);
        return rail;
    }

    private Node bookmarkIcon(String path) {
        String p = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (p.contains("dcim") || p.contains("camera")) {
            return UiIcons.stroke(UiIcons.CAMERA, 13, "#f472b6");
        }
        if (p.contains("screenshot") || p.contains("picture")) {
            return UiIcons.stroke(UiIcons.IMAGE, 13, "#fbbf24");
        }
        if (p.contains("download")) {
            return UiIcons.stroke(UiIcons.DOWNLOAD, 13, "#34d399");
        }
        if (p.contains("document")) {
            return UiIcons.stroke(UiIcons.FILE_TEXT, 13, "#38bdf8");
        }
        if (p.contains("companion")) {
            return UiIcons.stroke(UiIcons.PACKAGE, 13, "#818cf8");
        }
        return UiIcons.stroke(UiIcons.FOLDER, 13, "#60a5fa");
    }

    private VBox buildCenterColumn() {
        // Row 1: 上级 / 刷新 / 路径 / 目录搜索 / 切换队列抽屉
        Button upBtn = new Button();
        upBtn.getStyleClass().add("wb-btn-secondary");
        upBtn.setGraphic(UiIcons.stroke(UiIcons.BACK_ARROW, 13, "#94a3b8"));
        upBtn.setTooltip(new Tooltip("返回上级目录"));
        upBtn.setMinSize(34, 32);
        upBtn.setOnAction(e -> {
            if (backend.canNavigateUp(currentPath)) {
                loadDirectory(backend.parentPath(currentPath));
            }
        });

        Button refreshBtn = new Button();
        refreshBtn.getStyleClass().add("wb-btn-secondary");
        refreshBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 13, "#94a3b8"));
        refreshBtn.setTooltip(new Tooltip("刷新当前目录"));
        refreshBtn.setMinSize(34, 32);
        refreshBtn.setOnAction(e -> loadDirectory(currentPath));

        pathField.getStyleClass().add("wb-input");
        pathField.setPromptText("/sdcard");
        pathField.setMinWidth(120);
        HBox.setHgrow(pathField, Priority.ALWAYS);
        pathField.setOnAction(e -> {
            String typed = pathField.getText().trim();
            if (!typed.isEmpty()) {
                loadDirectory(typed);
            }
        });

        searchField.getStyleClass().add("wb-input");
        searchField.setPromptText("搜索当前目录…");
        searchField.setMinWidth(110);
        searchField.setPrefWidth(168);
        searchField.textProperty().addListener((o, ov, nv) -> applyFilter());

        Button toggleQueueBtn = new Button("队列");
        toggleQueueBtn.getStyleClass().add("wb-btn-secondary");
        toggleQueueBtn.setGraphic(UiIcons.stroke(UiIcons.ACTIVITY, 12.5, "#34d399"));
        toggleQueueBtn.setMinWidth(Region.USE_PREF_SIZE);
        toggleQueueBtn.setTooltip(new Tooltip("展开或收起右侧批量传输队列"));
        toggleQueueBtn.setOnAction(e -> {
            queueDrawerVisible = !queueDrawerVisible;
            queueDrawer.setVisible(queueDrawerVisible);
            queueDrawer.setManaged(queueDrawerVisible);
        });

        HBox pathRow = new HBox(7, upBtn, refreshBtn, pathField, searchField, toggleQueueBtn);
        pathRow.setAlignment(Pos.CENTER_LEFT);

        // Row 2: 类型筛选胶囊 + 批量导入/导入文件夹/新建目录（使用 FlowPane 自动换行，永不裁切遮挡！）
        HBox filterSeg = new HBox(2);
        filterSeg.getStyleClass().add("wb-seg-bar");
        filterButtons.clear();
        for (TypeFilter tf : TypeFilter.values()) {
            Button fb = new Button(tf.label);
            fb.getStyleClass().add("wb-seg-btn");
            fb.setMinWidth(Region.USE_PREF_SIZE);
            if (tf == TypeFilter.ALL) {
                fb.getStyleClass().add("wb-seg-btn-active");
            }
            fb.setOnAction(e -> {
                activeFilter = tf;
                for (Button b : filterButtons) {
                    b.getStyleClass().remove("wb-seg-btn-active");
                }
                fb.getStyleClass().add("wb-seg-btn-active");
                applyFilter();
            });
            filterButtons.add(fb);
            filterSeg.getChildren().add(fb);
        }

        Button uploadFilesBtn = new Button("+ 批量导入");
        uploadFilesBtn.getStyleClass().add("wb-btn-primary");
        uploadFilesBtn.setMinWidth(Region.USE_PREF_SIZE);
        uploadFilesBtn.setTooltip(new Tooltip("选择一个或多个文件上传，也支持直接拖拽文件/文件夹到列表"));
        uploadFilesBtn.setOnAction(e -> onPickAndUploadFiles());

        Button uploadFolderBtn = new Button("导入文件夹");
        uploadFolderBtn.getStyleClass().add("wb-btn-soft");
        uploadFolderBtn.setGraphic(UiIcons.stroke(UiIcons.UPLOAD, 12, "#a5b4fc"));
        uploadFolderBtn.setMinWidth(Region.USE_PREF_SIZE);
        uploadFolderBtn.setTooltip(new Tooltip("递归上传整个文件夹并保留原有子目录结构"));
        uploadFolderBtn.setOnAction(e -> onPickAndUploadFolder());

        Button mkdirBtn = new Button("新建目录");
        mkdirBtn.getStyleClass().add("wb-btn-secondary");
        mkdirBtn.setMinWidth(Region.USE_PREF_SIZE);
        mkdirBtn.setOnAction(e -> onMkdir());

        FlowPane actionStrip = new FlowPane(8, 8, filterSeg, uploadFilesBtn, uploadFolderBtn, mkdirBtn);
        actionStrip.setAlignment(Pos.CENTER_LEFT);
        actionStrip.setMinWidth(0);

        // 文件表格 + 底部悬浮批量操作条
        configureTable();
        buildFloatingActionBar();

        StackPane tableStack = new StackPane(table, floatActionBar);
        tableStack.setMinSize(0, 0);
        StackPane.setAlignment(floatActionBar, Pos.BOTTOM_CENTER);
        StackPane.setMargin(floatActionBar, new Insets(0, 12, 14, 12));
        VBox.setVgrow(tableStack, Priority.ALWAYS);

        VBox center = new VBox(10, pathRow, actionStrip, tableStack);
        center.setMinSize(0, 0);
        HBox.setHgrow(center, Priority.ALWAYS);
        return center;
    }

    private void configureTable() {
        table.getStyleClass().add("wb-orion-table");
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("目录为空 · 可直接从电脑拖入文件或整个文件夹批量上传"));
        table.setMinSize(0, 0);

        // 1. 复选框列
        selectAllCheck.setOnAction(e -> {
            if (updatingSelectAll) return;
            if (selectAllCheck.isSelected()) {
                for (RemoteFileEntry entry : visibleEntries) {
                    checkedPaths.add(entry.path());
                }
            } else {
                for (RemoteFileEntry entry : visibleEntries) {
                    checkedPaths.remove(entry.path());
                }
            }
            table.refresh();
            refreshFloatingSelectionBar();
        });

        TableColumn<RemoteFileEntry, Void> checkCol = new TableColumn<>();
        checkCol.setGraphic(selectAllCheck);
        checkCol.setMinWidth(40);
        checkCol.setPrefWidth(42);
        checkCol.setMaxWidth(44);
        checkCol.setSortable(false);
        checkCol.setCellFactory(col -> new TableCell<>() {
            private final CheckBox cb = new CheckBox();

            {
                setAlignment(Pos.CENTER);
                cb.setOnAction(e -> {
                    RemoteFileEntry item = getTableRow() != null ? getTableRow().getItem() : null;
                    if (item == null) return;
                    if (cb.isSelected()) {
                        checkedPaths.add(item.path());
                    } else {
                        checkedPaths.remove(item.path());
                    }
                    refreshFloatingSelectionBar();
                });
            }

            @Override
            protected void updateItem(Void unused, boolean empty) {
                super.updateItem(unused, empty);
                RemoteFileEntry item = getTableRow() != null ? getTableRow().getItem() : null;
                if (empty || item == null) {
                    setGraphic(null);
                } else {
                    cb.setSelected(checkedPaths.contains(item.path()));
                    setGraphic(cb);
                }
            }
        });

        // 2. 名称列（带色标矢量图标）
        TableColumn<RemoteFileEntry, RemoteFileEntry> nameCol = new TableColumn<>("名称");
        nameCol.setMinWidth(180);
        nameCol.setPrefWidth(320);
        nameCol.setCellValueFactory(c -> new javafx.beans.property.SimpleObjectProperty<>(c.getValue()));
        nameCol.setComparator((a, b) -> {
            if (a.directory() != b.directory()) return a.directory() ? -1 : 1;
            return a.name().compareToIgnoreCase(b.name());
        });
        nameCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(RemoteFileEntry entry, boolean empty) {
                super.updateItem(entry, empty);
                if (empty || entry == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                Node icon = entryIcon(entry);
                Label lbl = new Label(entry.name());
                lbl.setStyle(entry.directory() ? "-fx-font-weight: bold;" : "");
                HBox box = new HBox(9, icon, lbl);
                box.setAlignment(Pos.CENTER_LEFT);
                setText(null);
                setGraphic(box);
            }
        });

        // 3. 大小列
        TableColumn<RemoteFileEntry, String> sizeCol = new TableColumn<>("大小");
        sizeCol.setMinWidth(78);
        sizeCol.setPrefWidth(92);
        sizeCol.setMaxWidth(115);
        sizeCol.setStyle("-fx-alignment: CENTER-RIGHT;");
        sizeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().formattedSize()));

        // 4. 修改时间列
        TableColumn<RemoteFileEntry, String> timeCol = new TableColumn<>("修改时间");
        timeCol.setMinWidth(120);
        timeCol.setPrefWidth(144);
        timeCol.setMaxWidth(165);
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().modifiedDisplay()));

        table.getColumns().setAll(List.of(checkCol, nameCol, sizeCol, timeCol));

        table.setRowFactory(tv -> {
            TableRow<RemoteFileEntry> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (row.isEmpty() || row.getItem() == null) return;
                RemoteFileEntry item = row.getItem();
                if (e.getClickCount() == 2) {
                    if (item.directory()) {
                        loadDirectory(item.path());
                    } else {
                        previewFile(item);
                    }
                }
            });
            return row;
        });

        // 拖拽上传（同时支持文件 + 整个文件夹递归上传！）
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
                enqueueLocalPathsUpload(files.stream().map(File::toPath).toList());
            }
            e.setDropCompleted(ok);
            e.consume();
        });
    }

    private void buildFloatingActionBar() {
        floatCountLbl.getStyleClass().add("wb-row-title");
        floatCountLbl.setMinWidth(Region.USE_PREF_SIZE);

        Button exportBtn = new Button("批量导出到电脑");
        exportBtn.getStyleClass().add("wb-btn-primary");
        exportBtn.setGraphic(UiIcons.stroke(UiIcons.DOWNLOAD, 12, "#ffffff"));
        exportBtn.setMinWidth(Region.USE_PREF_SIZE);
        exportBtn.setOnAction(e -> onDownloadChecked());

        floatRenameBtn.getStyleClass().add("wb-btn-secondary");
        floatRenameBtn.setMinWidth(Region.USE_PREF_SIZE);
        floatRenameBtn.setOnAction(e -> onRenameChecked());

        Button delBtn = new Button("删除");
        delBtn.getStyleClass().add("wb-btn-danger");
        delBtn.setMinWidth(Region.USE_PREF_SIZE);
        delBtn.setOnAction(e -> onDeleteChecked());

        Button clearSelBtn = new Button("取消");
        clearSelBtn.getStyleClass().add("wb-btn-secondary");
        clearSelBtn.setMinWidth(Region.USE_PREF_SIZE);
        clearSelBtn.setOnAction(e -> {
            checkedPaths.clear();
            table.refresh();
            refreshFloatingSelectionBar();
        });

        floatActionBar.getChildren().setAll(floatCountLbl, exportBtn, floatRenameBtn, delBtn, clearSelBtn);
        floatActionBar.setAlignment(Pos.CENTER);
        floatActionBar.getStyleClass().add("wb-float-action-bar");
        floatActionBar.setMaxWidth(Region.USE_PREF_SIZE);
        floatActionBar.setMaxHeight(Region.USE_PREF_SIZE);
        floatActionBar.setVisible(false);
        floatActionBar.setManaged(false);
    }

    private VBox buildQueueDrawer() {
        Label qTitle = new Label("批量传输队列");
        qTitle.getStyleClass().add("wb-card-title");

        queueModePill.setText(transferManager.concurrency() > 1
                ? "● " + transferManager.concurrency() + "路并发" : "● 顺序传输");
        queueModePill.getStyleClass().add("wb-pill-live");
        queueModePill.setMinWidth(Region.USE_PREF_SIZE);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox head = new HBox(8, qTitle, sp, queueModePill);
        head.setAlignment(Pos.CENTER_LEFT);

        queueSpeedLbl.getStyleClass().add("wb-orion-kpi-value");
        queueSpeedLbl.setStyle("-fx-font-size: 22px;");
        queueProgressSub.getStyleClass().add("wb-orion-kpi-sub");

        queueOverallFill.setMinHeight(6);
        queueOverallFill.setPrefHeight(6);
        queueOverallFill.setMaxHeight(6);
        queueOverallFill.setMinWidth(0);
        queueOverallFill.setPrefWidth(0);
        queueOverallFill.setMaxWidth(0);
        queueOverallFill.setStyle("-fx-background-color: linear-gradient(to right, #6366f1, #f97316); -fx-background-radius: 99;");
        queueOverallTrack.getChildren().setAll(queueOverallFill);
        queueOverallTrack.setAlignment(Pos.CENTER_LEFT);
        queueOverallTrack.setMinSize(0, 6);
        queueOverallTrack.setPrefSize(0, 6);
        queueOverallTrack.setMaxSize(Double.MAX_VALUE, 6);
        queueOverallTrack.getStyleClass().add("wb-orion-core-track");

        // 冲突策略选择器
        Label policyLbl = new Label("冲突:");
        policyLbl.getStyleClass().add("wb-hint");
        ComboBox<BatchTransferManager.ConflictPolicy> policyCombo = new ComboBox<>();
        policyCombo.getItems().setAll(BatchTransferManager.ConflictPolicy.values());
        policyCombo.setValue(transferManager.conflictPolicy());
        policyCombo.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(BatchTransferManager.ConflictPolicy p) { return p == null ? "" : p.label(); }
            @Override public BatchTransferManager.ConflictPolicy fromString(String s) { return null; }
        });
        policyCombo.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(policyCombo, Priority.ALWAYS);
        policyCombo.setOnAction(e -> transferManager.setConflictPolicy(policyCombo.getValue()));
        HBox policyRow = new HBox(6, policyLbl, policyCombo);
        policyRow.setAlignment(Pos.CENTER_LEFT);

        cancelBtn.getStyleClass().add("wb-btn-secondary");
        cancelBtn.setMinWidth(Region.USE_PREF_SIZE);
        cancelBtn.setDisable(true);
        cancelBtn.setOnAction(e -> transferManager.cancelPending());

        retryBtn.getStyleClass().add("wb-btn-soft");
        retryBtn.setMinWidth(Region.USE_PREF_SIZE);
        retryBtn.setDisable(true);
        retryBtn.setOnAction(e -> transferManager.retryFailed());

        clearBtn.getStyleClass().add("wb-btn-secondary");
        clearBtn.setMinWidth(Region.USE_PREF_SIZE);
        clearBtn.setDisable(true);
        clearBtn.setOnAction(e -> transferManager.clearFinished());

        FlowPane ctrlRow = new FlowPane(6, 6, cancelBtn, retryBtn, clearBtn);

        VBox summaryCard = new VBox(8, head, queueSpeedLbl, queueProgressSub,
                queueOverallTrack, sparkCanvas, policyRow, ctrlRow);
        summaryCard.getStyleClass().add("wb-card");
        summaryCard.setPadding(new Insets(14, 14, 14, 14));

        queueItemsBox.setPadding(new Insets(2, 2, 10, 0));
        Label emptyQ = new Label("拖入文件/文件夹或勾选批量导出，\n传输进度将实时呈现在此处");
        emptyQ.getStyleClass().add("wb-hint");
        emptyQ.setWrapText(true);
        queueItemsBox.getChildren().setAll(emptyQ);

        ScrollPane qScroll = new ScrollPane(queueItemsBox);
        qScroll.setFitToWidth(true);
        qScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        qScroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(qScroll, Priority.ALWAYS);

        queueDrawer.getChildren().setAll(summaryCard, qScroll);
        queueDrawer.setMinWidth(248);
        queueDrawer.setPrefWidth(262);
        queueDrawer.setMaxWidth(272);
        return queueDrawer;
    }

    private void renderQueueSnapshot(BatchTransferManager.QueueSnapshot snap) {
        if (snap.isBusy()) {
            double mbps = snap.speedBytesPerSec() / (1024.0 * 1024.0);
            queueSpeedLbl.setText(mbps >= 0.05 ? String.format("%.1f MB/s", mbps) : "传输中…");
            speedHistory.addLast(Math.max(0.2, mbps));
            while (speedHistory.size() > 30) {
                speedHistory.removeFirst();
            }
        } else if (snap.totalCount() > 0) {
            queueSpeedLbl.setText(snap.failedCount() > 0 ? "部分失败" : "全部完成");
        } else {
            queueSpeedLbl.setText("空闲就绪");
            speedHistory.clear();
        }
        redrawSparkline();

        int finished = snap.completedCount() + snap.skippedCount();
        queueProgressSub.setText("已完成 " + finished + " / " + snap.totalCount()
                + (snap.failedCount() > 0 ? " · 失败 " + snap.failedCount() : ""));

        double trackW = queueOverallTrack.getWidth() > 10 ? queueOverallTrack.getWidth() : 220;
        double fillW = snap.totalCount() == 0 ? 0.0 : Math.max(4.0, trackW * snap.overallProgress());
        queueOverallFill.setPrefWidth(fillW);
        queueOverallFill.setMaxWidth(fillW);

        cancelBtn.setDisable(!snap.isBusy());
        retryBtn.setDisable(snap.failedCount() == 0);
        clearBtn.setDisable(finished == 0);

        queueItemsBox.getChildren().clear();
        if (snap.tasks().isEmpty()) {
            Label emptyQ = new Label("拖入文件/文件夹或勾选批量导出，\n传输进度将实时呈现在此处");
            emptyQ.getStyleClass().add("wb-hint");
            emptyQ.setWrapText(true);
            queueItemsBox.getChildren().add(emptyQ);
            return;
        }
        int shown = 0;
        for (BatchTransferManager.TaskView t : snap.tasks()) {
            queueItemsBox.getChildren().add(buildTaskCard(t));
            if (++shown >= 40) {
                break;
            }
        }
    }

    private VBox buildTaskCard(BatchTransferManager.TaskView t) {
        String iconSvg;
        String iconHex;
        String badgeBg;
        String barCss;
        switch (t.status()) {
            case DONE -> {
                iconSvg = UiIcons.CHECK;
                iconHex = "#34d399";
                badgeBg = "rgba(16,185,129,0.18)";
                barCss = "#10b981";
            }
            case SKIPPED -> {
                iconSvg = UiIcons.CHECK;
                iconHex = "#94a3b8";
                badgeBg = "rgba(148,163,184,0.16)";
                barCss = "#64748b";
            }
            case FAILED -> {
                iconSvg = UiIcons.ALERT;
                iconHex = "#f87171";
                badgeBg = "rgba(239,68,68,0.18)";
                barCss = "#ef4444";
            }
            default -> {
                iconSvg = t.direction() == BatchTransferManager.Direction.UPLOAD ? UiIcons.UPLOAD : UiIcons.DOWNLOAD;
                iconHex = t.direction() == BatchTransferManager.Direction.UPLOAD ? "#818cf8" : "#38bdf8";
                badgeBg = t.direction() == BatchTransferManager.Direction.UPLOAD
                        ? "rgba(99,102,241,0.18)" : "rgba(56,189,248,0.18)";
                barCss = "linear-gradient(to right, #6366f1, #f97316)";
            }
        }

        StackPane badge = UiIcons.badge(iconSvg, 28, 13, iconHex, badgeBg, 8);
        Label nameLbl = new Label(t.detailPath());
        nameLbl.getStyleClass().add("wb-row-title");
        nameLbl.setStyle("-fx-font-size: 11.5px;");
        nameLbl.setMaxWidth(175);
        Tooltip.install(nameLbl, new Tooltip(t.detailPath() + "\n" + t.message()));

        Label msgLbl = new Label(t.message()
                + (t.sizeBytes() > 0 ? " · " + RemoteFileEntry.formatBytes(t.sizeBytes()) : ""));
        msgLbl.getStyleClass().add("wb-mono-sub");
        msgLbl.setStyle("-fx-font-size: 10px;");
        msgLbl.setMaxWidth(175);

        VBox textCol = new VBox(2, nameLbl, msgLbl);
        textCol.setMinWidth(0);
        HBox.setHgrow(textCol, Priority.ALWAYS);

        HBox row = new HBox(9, badge, textCol);
        row.setAlignment(Pos.CENTER_LEFT);

        Region fill = new Region();
        fill.setMinHeight(3.5);
        fill.setPrefHeight(3.5);
        fill.setMaxHeight(3.5);
        double pct = t.status() == BatchTransferManager.TaskStatus.RUNNING ? 0.55 : t.progress();
        double w = Math.max(0, 212 * pct);
        fill.setPrefWidth(w);
        fill.setMaxWidth(w);
        fill.setStyle("-fx-background-color: " + barCss + "; -fx-background-radius: 99;");
        StackPane track = new StackPane(fill);
        track.setAlignment(Pos.CENTER_LEFT);
        track.setMinHeight(3.5);
        track.setPrefHeight(3.5);
        track.getStyleClass().add("wb-orion-core-track");

        VBox card = new VBox(7, row, track);
        card.getStyleClass().add("wb-xfer-card");
        return card;
    }

    private void redrawSparkline() {
        boolean dark = WorkbenchStyles.isDark();
        double w = sparkCanvas.getWidth();
        double h = sparkCanvas.getHeight();
        GraphicsContext gc = sparkCanvas.getGraphicsContext2D();
        gc.clearRect(0, 0, w, h);

        gc.setStroke(dark ? Color.web("#1c2231") : Color.web("#e5e9f2"));
        gc.setLineWidth(1.0);
        gc.strokeLine(0, h - 2, w, h - 2);

        if (speedHistory.size() < 2) {
            // 静态呼吸基线装饰
            gc.setStroke(dark ? Color.web("#252d42") : Color.web("#cbd5e1"));
            gc.setLineWidth(1.4);
            gc.strokeLine(4, h - 10, w - 4, h - 10);
            return;
        }
        List<Double> pts = new ArrayList<>(speedHistory);
        double maxV = 1.0;
        for (Double v : pts) {
            if (v > maxV) maxV = v;
        }
        double stepX = (w - 8) / Math.max(1, pts.size() - 1);
        double[] xs = new double[pts.size()];
        double[] ys = new double[pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            xs[i] = 4 + i * stepX;
            ys[i] = h - 6 - (pts.get(i) / maxV) * (h - 14);
        }

        LinearGradient fill = new LinearGradient(0, 4, 0, h - 2, false, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#6366f1", dark ? 0.34 : 0.22)),
                new Stop(1, Color.web("#f97316", 0.0)));
        gc.setFill(fill);
        gc.beginPath();
        gc.moveTo(xs[0], h - 2);
        gc.lineTo(xs[0], ys[0]);
        for (int i = 1; i < xs.length; i++) {
            double midX = (xs[i - 1] + xs[i]) / 2.0;
            gc.bezierCurveTo(midX, ys[i - 1], midX, ys[i], xs[i], ys[i]);
        }
        gc.lineTo(xs[xs.length - 1], h - 2);
        gc.closePath();
        gc.fill();

        LinearGradient stroke = new LinearGradient(0, 0, w, 0, false, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#6366f1")),
                new Stop(1, Color.web("#f97316")));
        gc.setStroke(stroke);
        gc.setLineWidth(2.0);
        gc.beginPath();
        gc.moveTo(xs[0], ys[0]);
        for (int i = 1; i < xs.length; i++) {
            double midX = (xs[i - 1] + xs[i]) / 2.0;
            gc.bezierCurveTo(midX, ys[i - 1], midX, ys[i], xs[i], ys[i]);
        }
        gc.stroke();
    }

    private void loadDirectory(String path) {
        this.currentPath = path;
        pathField.setText(path);
        highlightBookmark(path);
        checkedPaths.clear();
        refreshFloatingSelectionBar();
        statusLine.setText("正在读取 " + path + " …");
        dirWorker.execute(() -> {
            try {
                List<RemoteFileEntry> list = backend.list(path);
                Platform.runLater(() -> {
                    allEntries = list;
                    if (HarmonyFileBackend.PATH_COMPANION_INBOX.equals(path) && !backend.isCompanionConnected()) {
                        table.setPlaceholder(new Label(
                                "请点击左侧「唤醒手机伴侣」打开手机端 UniLink 伴侣，\n即可双向批量收发照片与文件（拖入文件也可直接发送）"));
                    } else {
                        table.setPlaceholder(new Label("目录为空 · 可直接拖入文件或整个文件夹批量上传"));
                    }
                    applyFilter();
                    statusLine.setText("共 " + list.size() + " 项 · " + path);
                });
            } catch (Exception ex) {
                log.warn("list dir {} failed: {}", path, ex.toString());
                Platform.runLater(() -> statusLine.setText("读取失败: " + ex.getMessage()));
            }
        });
    }

    private void applyFilter() {
        String q = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        List<RemoteFileEntry> filtered = new ArrayList<>();
        for (RemoteFileEntry e : allEntries) {
            if (!matchesTypeFilter(e, activeFilter)) {
                continue;
            }
            if (!q.isEmpty() && !e.name().toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            filtered.add(e);
        }
        visibleEntries.setAll(filtered);
        refreshFloatingSelectionBar();
    }

    private static boolean matchesTypeFilter(RemoteFileEntry e, TypeFilter f) {
        if (f == TypeFilter.ALL) return true;
        if (f == TypeFilter.DIR) return e.directory();
        if (e.directory()) return false;
        String lower = e.name().toLowerCase(Locale.ROOT);
        return switch (f) {
            case IMAGE -> lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                    || lower.endsWith(".webp") || lower.endsWith(".heic") || lower.endsWith(".gif") || lower.endsWith(".dng");
            case VIDEO -> lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv")
                    || lower.endsWith(".avi") || lower.endsWith(".webm");
            case DOC -> lower.endsWith(".pdf") || lower.endsWith(".doc") || lower.endsWith(".docx")
                    || lower.endsWith(".xls") || lower.endsWith(".xlsx") || lower.endsWith(".ppt")
                    || lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".json");
            case PKG -> lower.endsWith(".apk") || lower.endsWith(".hap") || lower.endsWith(".zip") || lower.endsWith(".rar");
            default -> true;
        };
    }

    private static Node entryIcon(RemoteFileEntry entry) {
        if (entry.directory()) {
            return UiIcons.stroke(UiIcons.FOLDER, 15, "#38bdf8");
        }
        String lower = entry.name() == null ? "" : entry.name().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".heic") || lower.endsWith(".gif") || lower.endsWith(".dng")) {
            return UiIcons.stroke(UiIcons.IMAGE, 15, "#a78bfa");
        }
        if (lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv") || lower.endsWith(".webm")) {
            return UiIcons.stroke(UiIcons.PLAY, 14, "#fbbf24");
        }
        if (lower.endsWith(".apk") || lower.endsWith(".hap") || lower.endsWith(".zip")) {
            return UiIcons.stroke(UiIcons.PACKAGE, 15, "#34d399");
        }
        return UiIcons.stroke(UiIcons.FILE_TEXT, 14.5, "#60a5fa");
    }

    private void highlightBookmark(String path) {
        for (Button b : bookmarkButtons) {
            b.getStyleClass().remove("wb-bookmark-btn-active");
            if (path.equals(b.getUserData())) {
                b.getStyleClass().add("wb-bookmark-btn-active");
            }
        }
    }

    private List<RemoteFileEntry> getCheckedEntries() {
        List<RemoteFileEntry> list = new ArrayList<>();
        for (RemoteFileEntry e : allEntries) {
            if (checkedPaths.contains(e.path())) {
                list.add(e);
            }
        }
        return list;
    }

    private void refreshFloatingSelectionBar() {
        List<RemoteFileEntry> sel = getCheckedEntries();
        int count = sel.size();
        boolean show = count > 0;
        floatActionBar.setVisible(show);
        floatActionBar.setManaged(show);
        if (show) {
            long bytes = sel.stream().filter(e -> !e.directory()).mapToLong(e -> Math.max(0L, e.sizeBytes())).sum();
            floatCountLbl.setText("已选 " + count + " 项"
                    + (bytes > 0 ? " · " + RemoteFileEntry.formatBytes(bytes) : ""));
            floatRenameBtn.setDisable(count != 1);
        }
        updatingSelectAll = true;
        boolean allVisibleChecked = !visibleEntries.isEmpty()
                && visibleEntries.stream().allMatch(e -> checkedPaths.contains(e.path()));
        selectAllCheck.setSelected(allVisibleChecked);
        updatingSelectAll = false;
    }

    private Window ownerWindow() {
        return getScene() != null ? getScene().getWindow() : null;
    }

    private void onPickAndUploadFiles() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择要批量导入到手机的文件（可多选）");
        List<File> files = chooser.showOpenMultipleDialog(ownerWindow());
        if (files != null && !files.isEmpty()) {
            enqueueLocalPathsUpload(files.stream().map(File::toPath).toList());
        }
    }

    private void onPickAndUploadFolder() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("选择要递归导入到手机的文件夹");
        File dir = chooser.showDialog(ownerWindow());
        if (dir != null) {
            enqueueLocalPathsUpload(List.of(dir.toPath()));
        }
    }

    private void enqueueLocalPathsUpload(List<Path> localPaths) {
        if (!queueDrawerVisible) {
            queueDrawerVisible = true;
            queueDrawer.setVisible(true);
            queueDrawer.setManaged(true);
        }
        statusLine.setText("已加入批量上传队列（" + localPaths.size() + " 项 → " + currentPath + "）");
        transferManager.enqueueUpload(localPaths, currentPath);
    }

    private void onDownloadChecked() {
        List<RemoteFileEntry> selected = getCheckedEntries();
        if (selected.isEmpty()) {
            return;
        }
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("选择批量导出保存目录");
        Path defaultDir = Path.of(System.getProperty("user.home"), "Downloads", "UniLink");
        try {
            Files.createDirectories(defaultDir);
            chooser.setInitialDirectory(defaultDir.toFile());
        } catch (Exception ignored) {
        }
        File destDir = chooser.showDialog(ownerWindow());
        if (destDir == null) {
            return;
        }
        if (!queueDrawerVisible) {
            queueDrawerVisible = true;
            queueDrawer.setVisible(true);
            queueDrawer.setManaged(true);
        }
        statusLine.setText("已加入批量导出队列（" + selected.size() + " 项 → " + destDir.getAbsolutePath() + "）");
        transferManager.enqueueDownload(selected, destDir.toPath());
        checkedPaths.clear();
        table.refresh();
        refreshFloatingSelectionBar();
    }

    private void onRenameChecked() {
        List<RemoteFileEntry> sel = getCheckedEntries();
        if (sel.size() != 1) return;
        RemoteFileEntry target = sel.get(0);
        TextInputDialog dialog = new TextInputDialog(target.name());
        if (ownerWindow() != null) dialog.initOwner(ownerWindow());
        dialog.setTitle("重命名");
        dialog.setHeaderText("重命名 " + target.name());
        dialog.setContentText("新名称:");
        Optional<String> res = dialog.showAndWait();
        if (res.isEmpty() || res.get().isBlank() || res.get().trim().equals(target.name())) {
            return;
        }
        String newName = res.get().trim();
        statusLine.setText("正在重命名…");
        dirWorker.execute(() -> {
            try {
                backend.rename(target, newName);
                Platform.runLater(() -> {
                    statusLine.setText("已重命名为: " + newName);
                    loadDirectory(currentPath);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> statusLine.setText("重命名失败: " + ex.getMessage()));
            }
        });
    }

    private void onDeleteChecked() {
        List<RemoteFileEntry> sel = getCheckedEntries();
        if (sel.isEmpty()) return;
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "确定永久删除选中的 " + sel.size() + " 个项目吗？此操作无法撤销。",
                ButtonType.OK, ButtonType.CANCEL);
        if (ownerWindow() != null) confirm.initOwner(ownerWindow());
        confirm.setTitle("确认删除");
        confirm.setHeaderText(null);
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        statusLine.setText("正在删除 " + sel.size() + " 项…");
        dirWorker.execute(() -> {
            String err = null;
            for (RemoteFileEntry entry : sel) {
                try {
                    backend.delete(entry);
                } catch (Exception ex) {
                    err = ex.getMessage();
                }
            }
            String finalErr = err;
            Platform.runLater(() -> {
                statusLine.setText(finalErr != null ? ("部分删除失败: " + finalErr) : "删除完成");
                loadDirectory(currentPath);
            });
        });
    }

    private void onMkdir() {
        TextInputDialog dialog = new TextInputDialog();
        if (ownerWindow() != null) dialog.initOwner(ownerWindow());
        dialog.setTitle("新建文件夹");
        dialog.setHeaderText("在 " + currentPath + " 下创建新目录");
        dialog.setContentText("目录名称:");
        Optional<String> res = dialog.showAndWait();
        if (res.isEmpty() || res.get().isBlank()) return;
        String name = res.get().trim();
        statusLine.setText("正在创建目录 " + name + " …");
        dirWorker.execute(() -> {
            try {
                backend.mkdir(currentPath, name);
                Platform.runLater(() -> {
                    statusLine.setText("已创建目录: " + name);
                    loadDirectory(currentPath);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> statusLine.setText("创建失败: " + ex.getMessage()));
            }
        });
    }

    private void previewFile(RemoteFileEntry entry) {
        statusLine.setText("正在拉取预览: " + entry.name() + " …");
        dirWorker.execute(() -> {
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
                Platform.runLater(() -> statusLine.setText("已打开预览: " + entry.name()));
            } catch (Exception ex) {
                Platform.runLater(() -> statusLine.setText("预览失败: " + ex.getMessage()));
            }
        });
    }

    private void openLocalDownloadsDir() {
        try {
            Path dir = Path.of(System.getProperty("user.home"), "Downloads", "UniLink");
            Files.createDirectories(dir);
            String cmd = com.hnscrcpy.util.Platform.isMac() ? "open"
                    : (com.hnscrcpy.util.Platform.isWindows() ? "explorer" : "xdg-open");
            new ProcessBuilder(cmd, dir.toString()).start();
        } catch (Exception ex) {
            statusLine.setText("打开目录失败: " + ex.getMessage());
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        transferManager.close();
        dirWorker.shutdownNow();
        Thread cleaner = new Thread(backend::close, "orion-file-close");
        cleaner.setDaemon(true);
        cleaner.start();
    }
}
