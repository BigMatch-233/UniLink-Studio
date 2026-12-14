package com.hnscrcpy.ui;

import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.files.PhotoGalleryService;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Orion 风格无线相册缩略图矩阵墙（支持全选、自定义导出目录、3 路并发批量导出、双击原图灯箱与拖拽上传）。
 */
public final class PhotoGalleryPane extends VBox {

    public record Callbacks(
            Function<DeviceInfo, List<PhotoGalleryService.PhotoItem>> listPhotos,
            BiConsumer<DeviceInfo, List<PhotoGalleryService.PhotoItem>> fetchThumbs,
            BiFunction<DeviceInfo, PhotoGalleryService.PhotoItem, Path> exportPhoto,
            BiFunction<DeviceInfo, PhotoGalleryService.PhotoItem, Path> pullPreview,
            BiFunction<DeviceInfo, Path, String> uploadPhoto,
            Consumer<DeviceInfo> openFileManager) {

        public static Callbacks noop() {
            return new Callbacks(
                    d -> List.of(),
                    (d, items) -> { },
                    (d, it) -> null,
                    (d, it) -> null,
                    (d, p) -> "未配置上传",
                    d -> { });
        }
    }

    private final Callbacks cb;
    private final ComboBox<DeviceInfo> deviceCombo = new ComboBox<>();
    private final Label statusBanner = new Label("选择已接入的安卓设备加载相册墙 · 支持直接拖拽图片上传至手机图库");
    private final Button selectAllBtn = new Button("全选");
    private final Button exportBtn = new Button("批量导出 (0)");
    private final Button uploadBtn = new Button("导入照片");
    private final FlowPane grid = new FlowPane(12, 12);
    private final VBox harmonyGuide = new VBox(12);

    private final List<Button> albumButtons = new ArrayList<>();
    private String activeAlbum = "全部";
    private List<PhotoGalleryService.PhotoItem> allPhotos = List.of();
    private final Set<String> selectedPaths = new LinkedHashSet<>();

    public PhotoGalleryPane(Callbacks cb) {
        this.cb = cb != null ? cb : Callbacks.noop();
        setSpacing(11);
        setMinSize(0, 0);

        deviceCombo.setPromptText("选择手机");
        deviceCombo.setMinWidth(140);
        deviceCombo.setPrefWidth(210);
        deviceCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(DeviceInfo d) {
                return d == null ? "" : "[" + d.platform().label() + "] " + d.displayName();
            }

            @Override
            public DeviceInfo fromString(String s) {
                return null;
            }
        });
        deviceCombo.setOnAction(e -> reloadPhotos());

        Button refreshBtn = new Button("刷新");
        refreshBtn.getStyleClass().add("wb-btn-secondary");
        refreshBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshBtn.setMinWidth(Region.USE_PREF_SIZE);
        refreshBtn.setOnAction(e -> reloadPhotos());

        HBox albumSeg = new HBox(3);
        albumSeg.getStyleClass().add("wb-seg-bar");
        for (String tab : List.of("全部", "相机", "截屏", "图片")) {
            Button b = new Button(tab);
            b.getStyleClass().add("wb-seg-btn");
            b.setMinWidth(Region.USE_PREF_SIZE);
            if ("全部".equals(tab)) {
                b.getStyleClass().add("wb-seg-btn-active");
            }
            b.setOnAction(e -> {
                activeAlbum = tab;
                for (Button ab : albumButtons) {
                    ab.getStyleClass().remove("wb-seg-btn-active");
                }
                b.getStyleClass().add("wb-seg-btn-active");
                renderGrid();
            });
            albumButtons.add(b);
            albumSeg.getChildren().add(b);
        }

        selectAllBtn.getStyleClass().add("wb-btn-secondary");
        selectAllBtn.setMinWidth(Region.USE_PREF_SIZE);
        selectAllBtn.setOnAction(e -> toggleSelectAllVisible());

        uploadBtn.getStyleClass().add("wb-btn-soft");
        uploadBtn.setGraphic(UiIcons.stroke(UiIcons.UPLOAD, 12.5, "#a5b4fc"));
        uploadBtn.setMinWidth(Region.USE_PREF_SIZE);
        uploadBtn.setOnAction(e -> pickAndUploadPhotos());

        exportBtn.getStyleClass().add("wb-btn-primary");
        exportBtn.setGraphic(UiIcons.stroke(UiIcons.DOWNLOAD, 12.5, "#ffffff"));
        exportBtn.setMinWidth(Region.USE_PREF_SIZE);
        exportBtn.setDisable(true);
        exportBtn.setOnAction(e -> exportSelectedPhotos());

        // 使用 FlowPane 自动折行，窄窗口下绝不出现按钮截断遮挡
        FlowPane toolbar = new FlowPane(8, 8,
                deviceCombo, refreshBtn, albumSeg, selectAllBtn, uploadBtn, exportBtn);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("wb-card-compact");
        toolbar.setMinWidth(0);

        statusBanner.getStyleClass().add("wb-status-banner");
        statusBanner.setMaxWidth(Double.MAX_VALUE);
        statusBanner.setWrapText(true);

        buildHarmonyGuide();

        grid.setPadding(new Insets(4, 2, 14, 2));
        ScrollPane scroll = new ScrollPane(grid);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        setOnDragOver(e -> {
            DeviceInfo d = deviceCombo.getValue();
            if (d != null && d.isAndroid() && e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
            }
            e.consume();
        });
        setOnDragDropped(e -> {
            DeviceInfo d = deviceCombo.getValue();
            boolean ok = false;
            if (d != null && d.isAndroid() && e.getDragboard().hasFiles()) {
                List<File> files = e.getDragboard().getFiles();
                if (files != null && !files.isEmpty()) {
                    ok = true;
                    uploadFilesAsync(d, files);
                }
            }
            e.setDropCompleted(ok);
            e.consume();
        });

        StackPane center = new StackPane(scroll, harmonyGuide);
        center.setMinSize(0, 0);
        VBox.setVgrow(center, Priority.ALWAYS);
        getChildren().addAll(toolbar, statusBanner, center);
    }

    private void buildHarmonyGuide() {
        Label hTitle = new Label("鸿蒙无线相册联动（系统分享直传 + 双向文件中心）");
        hTitle.getStyleClass().add("wb-card-title");
        HBox head = new HBox(10,
                UiIcons.badge(UiIcons.IMAGE, 34, 17, "#60a5fa", "rgba(59,130,246,0.16)", 10),
                hTitle);
        head.setAlignment(Pos.CENTER_LEFT);

        Label hDesc = new Label(
                "受鸿蒙应用沙盒隔离保护，桌面端不直接遍历系统图库目录，推荐通过以下两种原生方式高速互传：\n"
                        + "1. 鸿蒙手机打开「图库」→ 勾选照片/视频 → 点击「分享」→ 选择「UniLink 伴侣」，自动无线直达电脑 ~/Downloads/UniLink；\n"
                        + "2. 切换到上方「批量文件」标签或点击下方按钮，与手机端 UniLink 伴侣双向无线批量收发。");
        hDesc.setWrapText(true);
        hDesc.getStyleClass().add("wb-body-text");

        Button openFiles = new Button("打开鸿蒙独立文件传输窗");
        openFiles.getStyleClass().add("wb-btn-primary");
        openFiles.setGraphic(UiIcons.stroke(UiIcons.FOLDER, 12.5, "#ffffff"));
        openFiles.setMinWidth(Region.USE_PREF_SIZE);
        openFiles.setOnAction(e -> {
            DeviceInfo d = deviceCombo.getValue();
            if (d != null) {
                cb.openFileManager().accept(d);
            }
        });
        harmonyGuide.getChildren().setAll(head, hDesc, openFiles);
        harmonyGuide.getStyleClass().add("wb-card");
        harmonyGuide.setAlignment(Pos.TOP_LEFT);
        harmonyGuide.setMaxHeight(Region.USE_PREF_SIZE);
        StackPane.setAlignment(harmonyGuide, Pos.TOP_CENTER);
        harmonyGuide.setVisible(false);
        harmonyGuide.setManaged(false);
    }

    public void setDevices(List<DeviceInfo> list) {
        DeviceInfo prev = deviceCombo.getValue();
        deviceCombo.getItems().setAll(list);
        if (prev != null && list.stream().anyMatch(d -> d.serial().equals(prev.serial()))) {
            deviceCombo.setValue(list.stream()
                    .filter(d -> d.serial().equals(prev.serial())).findFirst().orElse(null));
        } else if (!list.isEmpty()) {
            DeviceInfo preferred = list.stream().filter(DeviceInfo::isAndroid).findFirst().orElse(list.get(0));
            deviceCombo.setValue(preferred);
        } else {
            deviceCombo.setValue(null);
            allPhotos = List.of();
            selectedPaths.clear();
            renderGrid();
        }
    }

    public void loadIfEmpty() {
        if (allPhotos.isEmpty() && deviceCombo.getValue() != null) {
            reloadPhotos();
        }
    }

    public void reloadPhotos() {
        DeviceInfo d = deviceCombo.getValue();
        selectedPaths.clear();
        updateExportButton();
        if (d == null) {
            harmonyGuide.setVisible(false);
            harmonyGuide.setManaged(false);
            allPhotos = List.of();
            statusBanner.setText("请先在「设备中心」接入手机");
            renderGrid();
            return;
        }
        if (!d.isAndroid()) {
            allPhotos = List.of();
            grid.getChildren().clear();
            uploadBtn.setDisable(true);
            selectAllBtn.setDisable(true);
            harmonyGuide.setVisible(true);
            harmonyGuide.setManaged(true);
            statusBanner.setText("当前为鸿蒙设备 " + d.displayName() + " · 支持图库系统分享 → UniLink 伴侣无线直传");
            return;
        }
        harmonyGuide.setVisible(false);
        harmonyGuide.setManaged(false);
        uploadBtn.setDisable(false);
        selectAllBtn.setDisable(false);
        statusBanner.setText("正在扫描 " + d.displayName() + " 的相册目录…");

        Thread t = new Thread(() -> {
            List<PhotoGalleryService.PhotoItem> items = cb.listPhotos().apply(d);
            Platform.runLater(() -> {
                allPhotos = items;
                statusBanner.setText(items.isEmpty()
                        ? "未在相机/截屏/图片目录发现照片（可直接把电脑图片拖入此处上传至手机）"
                        : "共加载 " + items.size() + " 张照片 · 单击勾选或全选批量并发导出，双击灯箱看原图");
                renderGrid();
            });
            int limit = Math.min(items.size(), 96);
            for (int i = 0; i < limit; i += 10) {
                DeviceInfo cur = deviceCombo.getValue();
                if (cur == null || !cur.serial().equals(d.serial())) {
                    return;
                }
                List<PhotoGalleryService.PhotoItem> batch = items.subList(i, Math.min(limit, i + 10));
                cb.fetchThumbs().accept(d, batch);
                Platform.runLater(this::renderGrid);
            }
        }, "load-android-gallery");
        t.setDaemon(true);
        t.start();
    }

    private List<PhotoGalleryService.PhotoItem> currentVisiblePhotos() {
        List<PhotoGalleryService.PhotoItem> out = new ArrayList<>();
        for (PhotoGalleryService.PhotoItem item : allPhotos) {
            if (!"全部".equals(activeAlbum) && !activeAlbum.equals(item.album())) {
                continue;
            }
            out.add(item);
            if (out.size() >= 96) {
                break;
            }
        }
        return out;
    }

    private void toggleSelectAllVisible() {
        List<PhotoGalleryService.PhotoItem> vis = currentVisiblePhotos();
        if (vis.isEmpty()) return;
        boolean allSelected = vis.stream().allMatch(i -> selectedPaths.contains(i.remotePath()));
        if (allSelected) {
            for (PhotoGalleryService.PhotoItem i : vis) {
                selectedPaths.remove(i.remotePath());
            }
        } else {
            for (PhotoGalleryService.PhotoItem i : vis) {
                selectedPaths.add(i.remotePath());
            }
        }
        updateExportButton();
        renderGrid();
    }

    private void renderGrid() {
        grid.getChildren().clear();
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || !d.isAndroid()) {
            return;
        }
        List<PhotoGalleryService.PhotoItem> vis = currentVisiblePhotos();
        for (PhotoGalleryService.PhotoItem item : vis) {
            grid.getChildren().add(buildPhotoCard(d, item));
        }
        boolean allSel = !vis.isEmpty() && vis.stream().allMatch(i -> selectedPaths.contains(i.remotePath()));
        selectAllBtn.setText(allSel ? "取消全选" : "全选 (" + vis.size() + ")");
    }

    private VBox buildPhotoCard(DeviceInfo dev, PhotoGalleryService.PhotoItem item) {
        boolean selected = selectedPaths.contains(item.remotePath());
        Image thumb = PhotoGalleryService.getCachedThumb(item.remotePath(), item.modifiedEpochSec());

        StackPane thumbBox = new StackPane();
        thumbBox.setMinSize(142, 142);
        thumbBox.setPrefSize(142, 142);
        thumbBox.setMaxSize(142, 142);
        thumbBox.getStyleClass().add("wb-photo-thumb-well");

        if (thumb != null) {
            ImageView iv = new ImageView(thumb);
            iv.setFitWidth(142);
            iv.setFitHeight(142);
            iv.setPreserveRatio(false);
            iv.setSmooth(true);
            Rectangle clip = new Rectangle(142, 142);
            clip.setArcWidth(18);
            clip.setArcHeight(18);
            iv.setClip(clip);
            thumbBox.getChildren().add(iv);
        } else {
            Node placeholder = UiIcons.stroke(UiIcons.IMAGE, 26, "#64748b");
            thumbBox.getChildren().add(placeholder);
        }

        Label albumTag = new Label(item.album());
        albumTag.setStyle("-fx-background-color: rgba(10,11,15,0.78); -fx-text-fill: #f8fafc; "
                + "-fx-font-size: 9.5px; -fx-font-weight: bold; -fx-padding: 2 7 2 7; -fx-background-radius: 6;");
        StackPane.setAlignment(albumTag, Pos.TOP_LEFT);
        StackPane.setMargin(albumTag, new Insets(7));
        thumbBox.getChildren().add(albumTag);

        if (selected) {
            StackPane checkBadge = UiIcons.badge(UiIcons.CHECK, 22, 12, "#ffffff", "#6366f1", 11);
            StackPane.setAlignment(checkBadge, Pos.TOP_RIGHT);
            StackPane.setMargin(checkBadge, new Insets(7));
            thumbBox.getChildren().add(checkBadge);
        }

        Label name = new Label(item.name());
        name.getStyleClass().add("wb-row-title");
        name.setStyle("-fx-font-size: 11.5px;");
        name.setMaxWidth(140);
        String res = PhotoGalleryService.getCachedResolution(item.remotePath());
        String metaText = item.dateText() + " · " + item.sizeText() + (res != null ? " · " + res : "");
        Label meta = new Label(metaText);
        meta.getStyleClass().add("wb-mono-sub");
        meta.setStyle("-fx-font-size: 10px;");
        meta.setMaxWidth(140);

        VBox card = new VBox(6, thumbBox, name, meta);
        card.setPadding(new Insets(7));
        card.setPrefWidth(156);
        card.getStyleClass().add(selected ? "wb-photo-card-selected" : "wb-photo-card");
        Tooltip.install(card, new Tooltip(item.name() + "\n" + item.remotePath() + "\n单击勾选 · 双击查看原图"));

        card.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                openLightboxPreview(dev, item);
            } else {
                if (!selectedPaths.remove(item.remotePath())) {
                    selectedPaths.add(item.remotePath());
                }
                updateExportButton();
                renderGrid();
            }
        });
        return card;
    }

    private void openLightboxPreview(DeviceInfo dev, PhotoGalleryService.PhotoItem item) {
        statusBanner.setText("正在加载高清原图：" + item.name() + " …");
        Thread t = new Thread(() -> {
            Path local = cb.pullPreview().apply(dev, item);
            Platform.runLater(() -> {
                if (local == null || !Files.isRegularFile(local)) {
                    statusBanner.setText("加载原图失败：" + item.name());
                    return;
                }
                statusBanner.setText("正在预览原图：" + item.name());
                showPreviewStage(dev, item, local);
            });
        }, "photo-preview");
        t.setDaemon(true);
        t.start();
    }

    private void showPreviewStage(DeviceInfo dev, PhotoGalleryService.PhotoItem item, Path localFile) {
        Stage dialog = new Stage();
        dialog.setTitle(item.name() + " — UniLink Studio 原图灯箱");
        Image img = new Image(localFile.toUri().toString());
        ImageView iv = new ImageView(img);
        iv.setPreserveRatio(true);
        iv.setFitWidth(780);
        iv.setFitHeight(630);

        Button saveBtn = new Button("导出原图到 Downloads/UniLink/Photos");
        saveBtn.getStyleClass().add("wb-btn-primary");
        saveBtn.setGraphic(UiIcons.stroke(UiIcons.DOWNLOAD, 12.5, "#ffffff"));
        saveBtn.setMinWidth(Region.USE_PREF_SIZE);
        saveBtn.setOnAction(e -> exportOneAsync(dev, item));

        Label info = new Label(item.remotePath() + "  (" + item.sizeText() + ")");
        info.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 12px;");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox bar = new HBox(10, info, sp, saveBtn);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(12, 16, 12, 16));
        bar.setStyle("-fx-background-color: #0a0b0f; -fx-border-color: #1e2330; -fx-border-width: 1 0 0 0;");

        StackPane imgHolder = new StackPane(iv);
        imgHolder.setPadding(new Insets(16));
        imgHolder.setStyle("-fx-background-color: #06070a;");
        VBox.setVgrow(imgHolder, Priority.ALWAYS);

        VBox root = new VBox(imgHolder, bar);
        Scene sc = new Scene(root, 840, 720);
        sc.getStylesheets().add(WorkbenchStyles.stylesheetUrl(true));
        dialog.setScene(sc);
        dialog.show();
    }

    private void exportOneAsync(DeviceInfo dev, PhotoGalleryService.PhotoItem item) {
        Thread t = new Thread(() -> {
            Path saved = cb.exportPhoto().apply(dev, item);
            Platform.runLater(() -> statusBanner.setText(saved != null
                    ? "已导出原图至 " + saved
                    : "导出原图失败：" + item.name()));
        }, "export-one-photo");
        t.setDaemon(true);
        t.start();
    }

    private void exportSelectedPhotos() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || selectedPaths.isEmpty()) {
            return;
        }
        List<PhotoGalleryService.PhotoItem> targets = allPhotos.stream()
                .filter(p -> selectedPaths.contains(p.remotePath()))
                .toList();

        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle("选择批量导出原图的保存目录");
        Path defaultDir = PhotoGalleryService.defaultExportDir();
        try {
            Files.createDirectories(defaultDir);
            dc.setInitialDirectory(defaultDir.toFile());
        } catch (Exception ignored) {
        }
        File chosenDir = dc.showDialog(getScene() != null ? getScene().getWindow() : null);
        if (chosenDir == null) {
            return;
        }
        Path destDir = chosenDir.toPath();

        exportBtn.setDisable(true);
        statusBanner.setText("正在 3 路并发导出 " + targets.size() + " 张原图至 " + destDir + " …");
        Thread t = new Thread(() -> {
            ExecutorService pool = Executors.newFixedThreadPool(3);
            AtomicInteger ok = new AtomicInteger(0);
            AtomicInteger finished = new AtomicInteger(0);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (PhotoGalleryService.PhotoItem it : targets) {
                    futures.add(pool.submit(() -> {
                        Path exported = cb.exportPhoto().apply(d, it);
                        if (exported != null) {
                            try {
                                if (!exported.getParent().equals(destDir)) {
                                    Path moved = destDir.resolve(exported.getFileName());
                                    Files.move(exported, moved, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                                }
                            } catch (Exception ignored) {
                            }
                            ok.incrementAndGet();
                        }
                        int doneNow = finished.incrementAndGet();
                        Platform.runLater(() -> statusBanner.setText(
                                "正在 3 路并发导出原图 (" + doneNow + "/" + targets.size() + ")…"));
                    }));
                }
                for (Future<?> f : futures) {
                    try {
                        f.get();
                    } catch (Exception ignored) {
                    }
                }
            } finally {
                pool.shutdownNow();
            }
            int done = ok.get();
            Platform.runLater(() -> {
                selectedPaths.clear();
                updateExportButton();
                renderGrid();
                statusBanner.setText("已导出 " + done + "/" + targets.size() + " 张原图至 " + destDir);
            });
        }, "export-batch-photos");
        t.setDaemon(true);
        t.start();
    }

    private void pickAndUploadPhotos() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || !d.isAndroid()) {
            return;
        }
        FileChooser fc = new FileChooser();
        fc.setTitle("选择要传到手机相册的图片");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                "图片文件 (*.jpg, *.jpeg, *.png, *.webp)", "*.jpg", "*.jpeg", "*.png", "*.webp"));
        List<File> files = fc.showOpenMultipleDialog(getScene() != null ? getScene().getWindow() : null);
        if (files != null && !files.isEmpty()) {
            uploadFilesAsync(d, files);
        }
    }

    private void uploadFilesAsync(DeviceInfo d, List<File> files) {
        statusBanner.setText("正在上传 " + files.size() + " 张图片到手机相册…");
        Thread t = new Thread(() -> {
            String lastMsg = "";
            for (File f : files) {
                lastMsg = cb.uploadPhoto().apply(d, f.toPath());
            }
            String finalMsg = lastMsg;
            Platform.runLater(() -> {
                statusBanner.setText(finalMsg);
                reloadPhotos();
            });
        }, "upload-photos");
        t.setDaemon(true);
        t.start();
    }

    private void updateExportButton() {
        int n = selectedPaths.size();
        exportBtn.setText("批量导出 (" + n + ")");
        exportBtn.setDisable(n == 0);
    }
}
