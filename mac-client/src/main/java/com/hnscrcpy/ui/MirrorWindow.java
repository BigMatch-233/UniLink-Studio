package com.hnscrcpy.ui;

import com.hnscrcpy.android.AndroidMirrorSession;
import com.hnscrcpy.audio.AudioSyncService;
import com.hnscrcpy.audio.HapMetadata;
import com.hnscrcpy.audio.PhoneVolumeService;
import com.hnscrcpy.control.InputForwarder;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.mac.MacNativeBridge;
import com.hnscrcpy.record.GifScreenRecorder;
import com.hnscrcpy.record.Mp4ScreenRecorder;
import com.hnscrcpy.session.MirrorSession;
import com.hnscrcpy.session.RemoteMirrorSession;
import com.hnscrcpy.stream.VideoConfig;
import com.hnscrcpy.util.AppConfig;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Label;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.ImageView;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * UniLink 跨平台投屏窗口：深色背景 + 圆角阴影画面（居中）+ 右侧悬浮竖排工具条 + 底部双状态栏。
 * 同时支持鸿蒙 6.0/NEXT（hosScrcpy + 伴侣传声）与安卓（scrcpy v3.1 + 音频 + 真息屏操控）。
 */
public final class MirrorWindow {

    private static final Logger log = LoggerFactory.getLogger(MirrorWindow.class);

    private static final Color BG = Color.web("#0b0e14");
    private static final Color STATUS_BG = Color.web("#080a0f");
    private static final Color STATUS_FG = Color.web("#7a869e");
    private static final double SCREEN_RADIUS = 32;

    private final Stage stage = new Stage();
    private final Label statusBar = new Label("初始化…");
    private final HBox controlBlockedBanner = new HBox(10);
    private final Label controlBlockedLabel = new Label();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final CompletableFuture<Void> closeFuture = new CompletableFuture<>();
    private volatile RemoteMirrorSession session;
    private volatile AudioSyncService audioSync;
    private volatile String lastVideoStatus = "初始化…";
    private volatile String lastRecordStatus = "";
    private volatile String lastVolumeStatus = "";
    private volatile String lastAudioStatus = "";
    private volatile Mp4ScreenRecorder activeMp4Recorder;
    private volatile GifScreenRecorder activeGifRecorder;
    private volatile PhoneVolumeService.VolumeState lastPhoneVolume;
    private volatile java.util.concurrent.ScheduledExecutorService volumePoller;
    private SideToolbar toolbar;
    private volatile DeviceInfo device;
    private volatile String virtualAppPackage;
    private volatile String virtualAppLabel;
    private VideoConfig videoConfig;
    private boolean controlEnabled;
    private com.hnscrcpy.render.FrameRenderer frameRenderer;
    private ImageView screenView;
    private Scene windowScene;
    private com.hnscrcpy.control.KeyInputForwarder activeKeyForwarder;
    private AppConfig appConfig;
    private HdcClient hdc;
    private AdbClient adb;
    private boolean alwaysOnTop;
    private volatile boolean mediaAssumedPlaying = true;
    private volatile long manualMediaToggleAtMs;
    private Runnable onClosed;
    private Runnable onShowMainWindow = () -> { };
    private Runnable onQuitApp = javafx.application.Platform::exit;
    private Runnable onWindowFocused = () -> { };
    private Consumer<DeviceInfo> onOpenFiles = d -> { };
    private Consumer<String> onRemoteClipboard = s -> { };
    private java.util.function.BiConsumer<String, String> onSerialMigrated = (oldSn, newSn) -> { };

    /** 线程安全地抓取当前投屏最新解码帧（供性能监控掉帧抓拍 / AI 助手零延迟复用）。 */
    public java.awt.image.BufferedImage snapshotCurrentFrame() {
        var r = this.frameRenderer;
        return r != null ? r.snapshotCurrentFrame() : null;
    }

    public void open(DeviceInfo device, VideoConfig config, boolean controlEnabled) {
        open(device, config, controlEnabled, AppConfig.load(), new HdcClient(),
                AdbClient.createDefault().orElse(null));
    }

    public void open(DeviceInfo device, VideoConfig config, boolean controlEnabled,
                     AppConfig appConfig, HdcClient hdc) {
        open(device, config, controlEnabled, appConfig, hdc, AdbClient.createDefault().orElse(null));
    }

    public void open(DeviceInfo device, VideoConfig config, boolean controlEnabled,
                     AppConfig appConfig, HdcClient hdc, AdbClient adb) {
        openInternal(device, config, controlEnabled, appConfig, hdc, adb, null, null);
    }

    /** 打开 Android 独立虚拟屏应用窗口（不点亮/不占用手机主屏，支持同时多开多个 App）。 */
    public void openVirtualApp(DeviceInfo device, VideoConfig config, boolean controlEnabled,
                               AppConfig appConfig, HdcClient hdc, AdbClient adb,
                               String appPackage, String appLabel) {
        openInternal(device, config, controlEnabled, appConfig, hdc, adb, appPackage, appLabel);
    }

    private void openInternal(DeviceInfo device, VideoConfig config, boolean controlEnabled,
                              AppConfig appConfig, HdcClient hdc, AdbClient adb,
                              String appPackage, String appLabel) {
        this.device = device;
        this.virtualAppPackage = appPackage;
        this.virtualAppLabel = appLabel;
        this.videoConfig = config;
        this.controlEnabled = controlEnabled;
        this.appConfig = appConfig;
        this.hdc = hdc;
        this.adb = adb;

        com.hnscrcpy.render.FrameRenderer renderer = new com.hnscrcpy.render.FrameRenderer();
        this.frameRenderer = renderer;
        ImageView view = renderer.getView();
        this.screenView = view;
        view.setPreserveRatio(true);
        Rectangle clip = new Rectangle();
        clip.setArcWidth(SCREEN_RADIUS);
        clip.setArcHeight(SCREEN_RADIUS);
        clip.widthProperty().bind(view.layoutBoundsProperty().map(b -> b.getWidth()));
        clip.heightProperty().bind(view.layoutBoundsProperty().map(b -> b.getHeight()));
        view.setClip(clip);
        DropShadow shadow = new DropShadow();
        shadow.setRadius(18);
        shadow.setOffsetY(6);
        shadow.setColor(Color.rgb(0, 0, 0, 0.55));
        view.setEffect(shadow);

        StackPane screenHolder = new StackPane(view);
        screenHolder.setPadding(new Insets(18, 10, 14, 18));
        screenHolder.setMinSize(0, 0);
        screenHolder.setPrefSize(0, 0);
        view.fitWidthProperty().bind(screenHolder.widthProperty());
        view.fitHeightProperty().bind(screenHolder.heightProperty());

        this.toolbar = new SideToolbar(buildActions());
        StackPane toolbarHolder = new StackPane(toolbar);
        toolbarHolder.setPadding(new Insets(2, 18, 2, 0));
        toolbarHolder.setMinWidth(64);
        toolbarHolder.setMaxWidth(64);

        HBox content = new HBox(screenHolder, toolbarHolder);
        content.setAlignment(Pos.CENTER);
        content.setSpacing(18);
        HBox.setHgrow(screenHolder, Priority.ALWAYS);
        content.setBackground(new Background(new BackgroundFill(BG, CornerRadii.EMPTY, Insets.EMPTY)));

        statusBar.setTextFill(STATUS_FG);
        statusBar.setPadding(new Insets(5, 12, 5, 12));
        configureControlBlockedBanner();
        BorderPane root = new BorderPane();
        root.setTop(controlBlockedBanner);
        root.setCenter(content);
        root.setBottom(statusBar);
        statusBar.setBackground(new Background(new BackgroundFill(STATUS_BG, CornerRadii.EMPTY, Insets.EMPTY)));

        Scene scene = new Scene(root, 520, 920);
        this.windowScene = scene;
        scene.getStylesheets().add(toolbarStylesheetUrl());
        setupDragAndDrop(scene);
        stage.getIcons().add(new javafx.scene.image.Image(
                getClass().getResourceAsStream("/icon.png")));
        stage.setTitle(windowTitle(device));
        stage.setMinWidth(360);
        stage.setMinHeight(620);
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> closeSession());
        stage.setOnHidden(e -> closeSession());
        stage.focusedProperty().addListener((obs, oldV, focused) -> {
            if (Boolean.TRUE.equals(focused) && !closed.get()) {
                onWindowFocused.run();
                refreshNowPlaying();
            }
        });
        registerAccelerators(scene, toolbar);
        stage.show();
        refreshNowPlaying();

        Thread starter = new Thread(
                () -> startSession(device, config, controlEnabled, renderer, view, scene),
                "mirror-start-" + device.serial());
        starter.setDaemon(true);
        starter.start();

        var poller = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mirror-vol-poll-" + device.serial());
            t.setDaemon(true);
            return t;
        });
        this.volumePoller = poller;
        poller.scheduleWithFixedDelay(this::pollPhoneVolumeSafely, 2, 3, java.util.concurrent.TimeUnit.SECONDS);
    }

    private void configureControlBlockedBanner() {
        controlBlockedBanner.setAlignment(Pos.CENTER_LEFT);
        controlBlockedBanner.setPadding(new Insets(8, 12, 8, 12));
        controlBlockedBanner.setStyle(
                "-fx-background-color: #3b280c; -fx-border-color: transparent transparent #b45309 transparent;");
        controlBlockedLabel.setWrapText(true);
        controlBlockedLabel.setStyle("-fx-text-fill: #fde68a; -fx-font-size: 12px; -fx-font-weight: bold;");
        HBox.setHgrow(controlBlockedLabel, Priority.ALWAYS);

        javafx.scene.control.Button openDevBtn = new javafx.scene.control.Button("📲 打开开发者选项");
        openDevBtn.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        openDevBtn.setStyle(
                "-fx-background-color: #f59e0b; -fx-text-fill: #1c1917; -fx-font-size: 11px; "
                        + "-fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 4 10 4 10; -fx-cursor: hand;");
        openDevBtn.setOnAction(e -> openAndroidDeveloperSettings());

        javafx.scene.control.Button closeBtn = new javafx.scene.control.Button("✕");
        closeBtn.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        closeBtn.setStyle(
                "-fx-background-color: transparent; -fx-text-fill: #fcd34d; -fx-font-size: 12px; "
                        + "-fx-padding: 2 6 2 6; -fx-cursor: hand;");
        closeBtn.setOnAction(e -> {
            controlBlockedBanner.setVisible(false);
            controlBlockedBanner.setManaged(false);
        });

        controlBlockedBanner.getChildren().setAll(controlBlockedLabel, openDevBtn, closeBtn);
        controlBlockedBanner.setVisible(false);
        controlBlockedBanner.setManaged(false);
    }

    private void showControlBlockedBanner(String reason) {
        if (closed.get() || reason == null || reason.isBlank()) {
            return;
        }
        javafx.application.Platform.runLater(() -> {
            if (closed.get()) {
                return;
            }
            controlBlockedLabel.setText("⚠️ " + reason);
            controlBlockedBanner.setVisible(true);
            controlBlockedBanner.setManaged(true);
        });
    }

    private void openAndroidDeveloperSettings() {
        DeviceInfo d = this.device;
        if (d == null || !d.isAndroid() || adb == null) {
            return;
        }
        setVideoStatus("📲 正在打开手机「开发者选项」，请下滑开启「USB 调试（安全设置）」…");
        Thread t = new Thread(() -> {
            String out = adb.shell(d.serial(),
                    "am start -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS", 6);
            log.info("open developer settings on {}: {}", d.serial(), out.trim());
        }, "open-dev-settings-" + d.serial());
        t.setDaemon(true);
        t.start();
    }

    private String windowTitle(DeviceInfo d) {
        if (virtualAppLabel != null && !virtualAppLabel.isBlank()) {
            return "UniLink 多开 — " + virtualAppLabel + " · " + d.displayName();
        }
        return "UniLink — [" + d.platform().label() + "] " + d.displayName();
    }

    private void updateStatusBar() {
        StringBuilder sb = new StringBuilder();
        if (lastVideoStatus != null && !lastVideoStatus.isBlank()) {
            sb.append(lastVideoStatus);
        }
        if (lastRecordStatus != null && !lastRecordStatus.isBlank()) {
            if (sb.length() > 0) sb.append("   |   ");
            sb.append(lastRecordStatus);
        }
        if (lastVolumeStatus != null && !lastVolumeStatus.isBlank()) {
            if (sb.length() > 0) sb.append("   |   ");
            sb.append(lastVolumeStatus);
        }
        if (lastAudioStatus != null && !lastAudioStatus.isBlank()) {
            if (sb.length() > 0) sb.append("   |   ");
            sb.append(lastAudioStatus);
        }
        String merged = sb.toString();
        if (javafx.application.Platform.isFxApplicationThread()) {
            statusBar.setText(merged);
        } else {
            javafx.application.Platform.runLater(() -> statusBar.setText(merged));
        }
    }

    private void setVideoStatus(String msg) {
        this.lastVideoStatus = msg;
        updateStatusBar();
    }

    private void setAudioStatus(String msg) {
        this.lastAudioStatus = msg;
        updateStatusBar();
    }

    private void startSession(DeviceInfo device, VideoConfig config, boolean controlEnabled,
                              com.hnscrcpy.render.FrameRenderer renderer, ImageView view, Scene scene) {
        RemoteMirrorSession s;
        try {
            if (device.isAndroid()) {
                if (adb == null) {
                    throw new IllegalStateException("未找到内置 ADB 工具");
                }
                boolean audioOn = appConfig == null || appConfig.audioEnabled();
                float gain = appConfig == null ? 1.0f : appConfig.macAudioGainPercent() / 100.0f;
                AndroidMirrorSession androidSession = new AndroidMirrorSession(
                        device.serial(), adb, config, audioOn, gain, this::setVideoStatus, renderer,
                        virtualAppPackage, virtualAppPackage != null ? "1080x2160/320" : null);
                androidSession.setAudioStatusListener(this::setAudioStatus);
                androidSession.setAudioStateListener(active -> javafx.application.Platform.runLater(() -> {
                    if (toolbar != null) {
                        toolbar.refreshAudioState();
                    }
                }));
                androidSession.setPlaybackSignalListener(this::onAudioSignalChanged);
                androidSession.setRemoteClipboardListener(text -> onRemoteClipboard.accept(text));
                androidSession.setControlBlockedListener(this::showControlBlockedBanner);
                s = androidSession;
            } else {
                s = new MirrorSession(device.serial(), config, this::setVideoStatus, renderer);
            }
        } catch (RuntimeException e) {
            log.error("session init failed", e);
            setVideoStatus("启动失败: " + e.getMessage());
            return;
        }
        if (closed.get()) {
            s.close();
            return;
        }
        s.setAutoReconnectPolicy(() -> this.appConfig == null || this.appConfig.autoReconnect());
        s.setEndpointChangedListener(this::migrateToWirelessEndpoint);
        session = s;
        try {
            s.start();
        } catch (RuntimeException e) {
            log.error("session start failed", e);
            session = null;
            setVideoStatus("启动失败: " + e.getMessage());
            return;
        }
        if (closed.get()) {
            s.close();
            return;
        }

        if (!s.handlesAudioInternally()) {
            AudioSyncService audio = new AudioSyncService(
                    device.serial(),
                    hdc,
                    appConfig,
                    this::setAudioStatus,
                    active -> javafx.application.Platform.runLater(() -> {
                        if (toolbar != null) {
                            toolbar.refreshAudioState();
                        }
                    })
            );
            audio.setPlaybackSignalListener(this::onAudioSignalChanged);
            this.audioSync = audio;
            s.setReconnectedListener(audio::rebindTunnelIfNeeded);
            if (appConfig.audioEnabled()) {
                audio.startAsync();
            } else {
                setAudioStatus("🔇 声音同步未开启 (按 ⌘M 开启)");
            }
        }

        javafx.application.Platform.runLater(() -> attachControl(s, view, scene, controlEnabled));
    }

    private void onAudioSignalChanged(boolean audible) {
        if (System.currentTimeMillis() - manualMediaToggleAtMs > 1_500) {
            this.mediaAssumedPlaying = audible;
            refreshNowPlaying();
        }
    }

    private void attachControl(RemoteMirrorSession s, ImageView view, Scene scene, boolean controlEnabled) {
        if (closed.get() || session != s) {
            return;
        }
        if (activeKeyForwarder != null) {
            activeKeyForwarder.detach(scene);
            activeKeyForwarder = null;
        }
        if (controlEnabled) {
            InputForwarder forwarder = new InputForwarder(s.controller(), s.mapper(),
                    () -> view.getLayoutBounds().getWidth(),
                    () -> view.getLayoutBounds().getHeight(),
                    s.controlExecutor());
            forwarder.attach(view);
            forwarder.setTouchListener(s.textInput()::setAnchor);
            forwarder.setActivityHook(s::noteInputActivity);
            com.hnscrcpy.control.KeyInputForwarder keyForwarder =
                    new com.hnscrcpy.control.KeyInputForwarder(s.controller(),
                            s.textInput(), s.controlExecutor());
            keyForwarder.setActivityHook(s::noteInputActivity);
            keyForwarder.attach(scene);
            activeKeyForwarder = keyForwarder;
            if (view.getInputMethodRequests() == null) {
                view.setFocusTraversable(true);
                view.setInputMethodRequests(new javafx.scene.input.InputMethodRequests() {
                    public javafx.geometry.Point2D getTextLocation(int offset) {
                        return new javafx.geometry.Point2D(0, 0);
                    }
                    public int getLocationOffset(int x, int y) {
                        return 0;
                    }
                    public void cancelLatestCommittedText() {
                    }
                    public String getSelectedText() {
                        return null;
                    }
                });
                view.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> view.requestFocus());
            }
            log.debug("InputForwarder attached to view");
        } else {
            log.warn("mirror window opened WITHOUT control");
        }
    }

    /** 拖拽上传：.hap 安装包自动安装配置；普通文件按平台直接推入手机下载/临时目录。 */
    private void setupDragAndDrop(Scene scene) {
        scene.setOnDragOver(e -> {
            if (e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
            }
            e.consume();
        });
        scene.setOnDragDropped(e -> {
            List<File> files = e.getDragboard().getFiles();
            boolean success = false;
            if (files != null && !files.isEmpty() && device != null) {
                File f = files.get(0);
                if (device.isHarmony() && f.getName().endsWith(".hap")) {
                    bindAndInstallAudioHap(f.toPath());
                    success = true;
                } else if (device.isAndroid() && adb != null) {
                    success = true;
                    Path localFile = f.toPath();
                    setAudioStatus("⬆ 正在发送文件到 Android /sdcard/Download/: " + f.getName() + " …");
                    Thread uploader = new Thread(() -> {
                        String remote = "/sdcard/Download/" + f.getName();
                        var res = adb.push(device.serial(), localFile, remote);
                        setAudioStatus(res.ok() ? "✅ 已发送至 " + remote : "发送失败: " + res.message());
                    }, "android-file-drop");
                    uploader.setDaemon(true);
                    uploader.start();
                } else if (device.isHarmony() && hdc != null) {
                    success = true;
                    Path localFile = f.toPath();
                    setAudioStatus("⬆ 正在发送文件: " + f.getName() + " …");
                    Thread uploader = new Thread(() -> {
                        String remote = "/data/local/tmp/" + f.getName();
                        boolean ok = hdc.fileSend(device.serial(), localFile, remote);
                        setAudioStatus(ok ? "✅ 已发送至 " + remote + "（可在文件管理中查看）" : "文件发送失败");
                    }, "file-drop-send");
                    uploader.setDaemon(true);
                    uploader.start();
                }
            }
            e.setDropCompleted(success);
            e.consume();
        });
    }

    private SideToolbar.Actions buildActions() {
        return new SideToolbar.Actions(
                stage::close,
                this::onScreenshot,
                this::onRotate,
                () -> run(() -> session.controller().keyPower()),
                () -> {
                    run(() -> session.controller().keyVolumeUp());
                    scheduleQuickVolumeRefresh();
                },
                () -> {
                    run(() -> session.controller().keyVolumeDown());
                    scheduleQuickVolumeRefresh();
                },
                () -> run(() -> session.controller().keyBack()),
                () -> run(() -> session.controller().keyHome()),
                () -> run(() -> session.controller().keyRecentTasks()),
                this::onPaste,
                this::onTextInput,
                this::onToggleTop,
                this::onAbout,
                this::isAlwaysOnTop,
                this::onToggleAudio,
                this::onConfigAudioHap,
                this::isAudioActive,
                this::onMediaPrevious,
                this::onMediaPlayPause,
                this::onMediaNext,
                () -> onShowMainWindow.run(),
                () -> {
                    DeviceInfo d = this.device;
                    if (d != null) {
                        onOpenFiles.accept(d);
                    }
                },
                this::onToggleDisplayPower,
                () -> session != null && session.isDisplayPowerOff(),
                () -> device != null && device.isAndroid(),
                this::onMutePhoneToZero,
                () -> lastPhoneVolume != null && lastPhoneVolume.isZero(),
                this::onToggleRecordMp4,
                () -> activeMp4Recorder != null,
                this::onToggleRecordGif,
                () -> activeGifRecorder != null);
    }

    private void onToggleRecordMp4() {
        Mp4ScreenRecorder existing = activeMp4Recorder;
        if (existing != null) {
            stopMp4Recording(true);
            return;
        }
        RemoteMirrorSession s = session;
        if (s == null) {
            setVideoStatus("设备连接中，稍候再录屏");
            return;
        }
        var latest = s.latestFrame();
        int w = latest != null && latest.width() > 0 ? latest.width() : s.mapper().currentWidth();
        int h = latest != null && latest.height() > 0 ? latest.height() : s.mapper().currentHeight();
        String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
        Path out = Path.of(System.getProperty("user.home"), "Movies", "UniLink", "UniLink-" + ts + ".mp4");
        boolean withAudio = isAudioActive();
        try {
            Mp4ScreenRecorder rec = new Mp4ScreenRecorder(out, w, h, s.latestH264ParamSets(), withAudio);
            activeMp4Recorder = rec;
            s.setH264Tap(rec::onH264Frame);
            if (withAudio) {
                s.setPcmAudioTap(rec::onPcmAudio);
                AudioSyncService a = audioSync;
                if (a != null) {
                    a.setPcmAudioTap(rec::onPcmAudio);
                }
            }
            s.requestKeyFrame();
            lastRecordStatus = "🔴 录屏中 00:00" + (withAudio ? " (含声)" : "");
            updateStatusBar();
            if (toolbar != null) {
                toolbar.refreshRecordingState();
            }
        } catch (Exception e) {
            log.warn("start MP4 recording failed: {}", e.toString());
            setVideoStatus("启动录屏失败: " + e.getMessage());
        }
    }

    private void stopMp4Recording(boolean notify) {
        Mp4ScreenRecorder rec = activeMp4Recorder;
        activeMp4Recorder = null;
        if (rec == null) {
            return;
        }
        RemoteMirrorSession s = session;
        if (s != null) {
            s.setH264Tap(null);
            s.setPcmAudioTap(null);
        }
        AudioSyncService a = audioSync;
        if (a != null) {
            a.setPcmAudioTap(null);
        }
        rec.close();
        lastRecordStatus = activeGifRecorder != null ? formatGifRecordBadge() : "";
        if (notify) {
            setVideoStatus("✅ 录屏已保存: " + rec.outputPath().getFileName()
                    + " (~/Movies/UniLink · " + rec.videoFramesWritten() + " 帧)");
        }
        updateStatusBar();
        javafx.application.Platform.runLater(() -> {
            if (toolbar != null) {
                toolbar.refreshRecordingState();
            }
        });
    }

    private void onToggleRecordGif() {
        GifScreenRecorder existing = activeGifRecorder;
        if (existing != null) {
            stopGifRecording(true);
            return;
        }
        RemoteMirrorSession s = session;
        if (s == null || s.latestFrame() == null) {
            setVideoStatus("尚无画面可录制 GIF");
            return;
        }
        String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
        Path out = Path.of(System.getProperty("user.home"), "Pictures", "UniLink", "UniLink-" + ts + ".gif");
        try {
            GifScreenRecorder rec = new GifScreenRecorder(out, () -> {
                RemoteMirrorSession cur = session;
                return cur != null ? cur.latestFrame() : null;
            });
            activeGifRecorder = rec;
            lastRecordStatus = "🎞 GIF 录制中 00:00";
            updateStatusBar();
            if (toolbar != null) {
                toolbar.refreshRecordingState();
            }
        } catch (Exception e) {
            log.warn("start GIF recording failed: {}", e.toString());
            setVideoStatus("启动 GIF 录制失败: " + e.getMessage());
        }
    }

    private void stopGifRecording(boolean notify) {
        GifScreenRecorder rec = activeGifRecorder;
        activeGifRecorder = null;
        if (rec == null) {
            return;
        }
        rec.close();
        lastRecordStatus = activeMp4Recorder != null ? formatMp4RecordBadge() : "";
        if (notify) {
            setVideoStatus("✅ GIF 已保存: " + rec.outputPath().getFileName()
                    + " (~/Pictures/UniLink · " + rec.framesWritten() + " 帧)");
        }
        updateStatusBar();
        javafx.application.Platform.runLater(() -> {
            if (toolbar != null) {
                toolbar.refreshRecordingState();
            }
        });
    }

    private String formatMp4RecordBadge() {
        Mp4ScreenRecorder r = activeMp4Recorder;
        if (r == null) return "";
        long sec = r.elapsedSeconds();
        return String.format("🔴 录屏中 %02d:%02d", sec / 60, sec % 60);
    }

    private String formatGifRecordBadge() {
        GifScreenRecorder r = activeGifRecorder;
        if (r == null) return "";
        long sec = r.elapsedSeconds();
        return String.format("🎞 GIF 录制中 %02d:%02d", sec / 60, sec % 60);
    }

    private void onMutePhoneToZero() {
        DeviceInfo d = this.device;
        if (d == null || closed.get()) {
            return;
        }
        setVideoStatus("🔇 正在一键静音手机 (0)…");
        int known = lastPhoneVolume != null ? lastPhoneVolume.current() : -1;
        Thread t = new Thread(() -> {
            var res = PhoneVolumeService.muteToZero(d, hdc, adb, known);
            res.ifPresent(this::applyPhoneVolume);
            setVideoStatus("🔇 手机已一键完全静音 (0)");
            scheduleQuickVolumeRefresh();
        }, "mirror-phone-mute-" + d.serial());
        t.setDaemon(true);
        t.start();
    }

    private void pollPhoneVolumeSafely() {
        if (closed.get()) {
            return;
        }
        if (activeMp4Recorder != null) {
            lastRecordStatus = formatMp4RecordBadge();
            updateStatusBar();
        } else if (activeGifRecorder != null) {
            lastRecordStatus = formatGifRecordBadge();
            updateStatusBar();
        }
        DeviceInfo d = this.device;
        if (d == null) {
            return;
        }
        PhoneVolumeService.queryVolume(d, hdc, adb).ifPresent(this::applyPhoneVolume);
    }

    private void scheduleQuickVolumeRefresh() {
        var poller = this.volumePoller;
        if (closed.get() || poller == null) {
            return;
        }
        try {
            poller.schedule(this::pollPhoneVolumeSafely, 280, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    private void applyPhoneVolume(PhoneVolumeService.VolumeState state) {
        if (closed.get() || state == null) {
            return;
        }
        this.lastPhoneVolume = state;
        this.lastVolumeStatus = state.badgeText();
        updateStatusBar();
        javafx.application.Platform.runLater(() -> {
            if (toolbar != null) {
                toolbar.refreshPhoneMuteState();
            }
        });
    }

    /** 刷新 macOS 控制中心「正在播放 (Now Playing)」面板状态并声明系统媒体键焦点。 */
    public void refreshNowPlaying() {
        if (closed.get() || device == null) {
            return;
        }
        MacNativeBridge.updateNowPlaying(
                device.displayName(),
                "UniLink · " + device.platform().label() + "手机播控",
                mediaAssumedPlaying);
    }

    /** 响应来自 macOS 媒体键 (F7/F8/F9/Fn+F7/AirPods/控制中心/顶部状态栏) 的全局播控指令。 */
    public void handleSystemMediaAction(int actionCode) {
        if (closed.get() || session == null) {
            return;
        }
        switch (actionCode) {
            case MacNativeBridge.ACTION_MEDIA_PLAY -> {
                mediaAssumedPlaying = true;
                manualMediaToggleAtMs = System.currentTimeMillis();
                setVideoStatus("⏯ macOS 媒体中心：播放");
                run(() -> session.controller().keyMediaPlayPause());
                refreshNowPlaying();
            }
            case MacNativeBridge.ACTION_MEDIA_PAUSE -> {
                mediaAssumedPlaying = false;
                manualMediaToggleAtMs = System.currentTimeMillis();
                setVideoStatus("⏸ macOS 媒体中心：暂停");
                run(() -> session.controller().keyMediaPlayPause());
                refreshNowPlaying();
            }
            case MacNativeBridge.ACTION_MEDIA_TOGGLE_PLAY_PAUSE -> {
                mediaAssumedPlaying = !mediaAssumedPlaying;
                manualMediaToggleAtMs = System.currentTimeMillis();
                setVideoStatus("⏯ macOS 媒体键：播放/暂停");
                run(() -> session.controller().keyMediaPlayPause());
                refreshNowPlaying();
            }
            case MacNativeBridge.ACTION_MEDIA_PREVIOUS -> {
                mediaAssumedPlaying = true;
                manualMediaToggleAtMs = System.currentTimeMillis();
                setVideoStatus("⏮ macOS 媒体键：上一首");
                run(() -> session.controller().keyMediaPrevious());
                refreshNowPlaying();
            }
            case MacNativeBridge.ACTION_MEDIA_NEXT -> {
                mediaAssumedPlaying = true;
                manualMediaToggleAtMs = System.currentTimeMillis();
                setVideoStatus("⏭ macOS 媒体键：下一首");
                run(() -> session.controller().keyMediaNext());
                refreshNowPlaying();
            }
            default -> {
            }
        }
    }

    private void onMediaPlayPause() {
        if (session == null) {
            return;
        }
        mediaAssumedPlaying = !mediaAssumedPlaying;
        manualMediaToggleAtMs = System.currentTimeMillis();
        setVideoStatus("⏯ 已发送 播放/暂停");
        run(() -> session.controller().keyMediaPlayPause());
        refreshNowPlaying();
    }

    private void onMediaPrevious() {
        if (session == null) {
            return;
        }
        mediaAssumedPlaying = true;
        manualMediaToggleAtMs = System.currentTimeMillis();
        setVideoStatus("⏮ 已发送 上一首");
        run(() -> session.controller().keyMediaPrevious());
        refreshNowPlaying();
    }

    private void onMediaNext() {
        if (session == null) {
            return;
        }
        mediaAssumedPlaying = true;
        manualMediaToggleAtMs = System.currentTimeMillis();
        setVideoStatus("⏭ 已发送 下一首");
        run(() -> session.controller().keyMediaNext());
        refreshNowPlaying();
    }

    private void onToggleDisplayPower() {
        RemoteMirrorSession s = session;
        if (s == null || !s.supportsDisplayPower()) {
            return;
        }
        boolean nextOff = !s.isDisplayPowerOff();
        s.setDisplayPowerOff(nextOff);
        setVideoStatus(nextOff ? "🌙 手机已息屏（Mac 仍可正常操控）" : "☀️ 已点亮手机屏幕");
    }

    private boolean isAlwaysOnTop() {
        return alwaysOnTop;
    }

    private boolean isAudioActive() {
        RemoteMirrorSession s = session;
        if (s != null && s.handlesAudioInternally()) {
            return s.isAudioActive();
        }
        AudioSyncService a = audioSync;
        return a != null && a.isRunning();
    }

    private void onToggleAudio() {
        RemoteMirrorSession s = session;
        if (s != null && s.handlesAudioInternally()) {
            boolean next = !s.isAudioActive();
            appConfig.setAudioEnabled(next);
            appConfig.save();
            s.setAudioEnabled(next);
            if (toolbar != null) {
                toolbar.refreshAudioState();
            }
            return;
        }
        AudioSyncService a = audioSync;
        if (a == null) {
            setAudioStatus("设备连接中，稍候再试");
            return;
        }
        if (a.isRunning()) {
            appConfig.setAudioEnabled(false);
            appConfig.save();
            Thread stopper = new Thread(a::stop, "audio-stop");
            stopper.setDaemon(true);
            stopper.start();
        } else {
            appConfig.setAudioEnabled(true);
            appConfig.save();
            a.startAsync();
        }
        if (toolbar != null) {
            toolbar.refreshAudioState();
        }
    }

    private void onConfigAudioHap() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择已签名的鸿蒙 UniLink 伴侣组件 (.hap)");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("鸿蒙应用安装包 (*.hap)", "*.hap"));
        File chosen = chooser.showOpenDialog(stage);
        if (chosen == null) {
            return;
        }
        bindAndInstallAudioHap(chosen.toPath());
    }

    private void bindAndInstallAudioHap(Path hapPath) {
        String parsedBundle = HapMetadata.readBundleName(hapPath)
                .orElse(appConfig.audioBundleName());
        appConfig.setAudioHapPath(hapPath.toString());
        appConfig.setAudioBundleName(parsedBundle);
        appConfig.setAudioEnabled(true);
        appConfig.save();

        setAudioStatus("正在安装 UniLink 伴侣 " + hapPath.getFileName() + " …");
        Thread installer = new Thread(() -> {
            if (device != null && hdc != null) {
                HdcClient.TconnResult res = hdc.installHap(device.serial(), hapPath);
                if (!res.ok()) {
                    String hint = res.message().contains("9568")
                            || res.message().toLowerCase().contains("sign")
                            ? "签名校验未通过，请在 DevEco Studio 中为当前真机自动生成签名后重试"
                            : res.message();
                    setAudioStatus("安装失败: " + hint);
                    return;
                }
            }
            setAudioStatus("UniLink 伴侣已就绪 (" + parsedBundle + ")，正在开启声音同步…");
            AudioSyncService a = audioSync;
            if (a != null) {
                if (a.isRunning()) {
                    a.stop();
                }
                a.startAsync();
            }
        }, "audio-hap-install");
        installer.setDaemon(true);
        installer.start();
    }

    private void registerAccelerators(Scene scene, SideToolbar toolbar) {
        for (var entry : toolbar.menuEntries()) {
            if (entry.shortcut() != null) {
                scene.getAccelerators().put(entry.shortcut(), entry.action());
            }
        }
        scene.getAccelerators().put(
                new javafx.scene.input.KeyCodeCombination(
                        javafx.scene.input.KeyCode.W,
                        javafx.scene.input.KeyCombination.SHORTCUT_DOWN),
                stage::close);
        scene.getAccelerators().put(
                new javafx.scene.input.KeyCodeCombination(
                        javafx.scene.input.KeyCode.Q,
                        javafx.scene.input.KeyCombination.SHORTCUT_DOWN),
                () -> onQuitApp.run());
    }

    private void run(Runnable action) {
        if (session != null) {
            session.controlExecutor().execute(action);
        }
    }

    private void onRotate() {
        RemoteMirrorSession s = session;
        if (s == null) {
            setVideoStatus("设备连接中，稍候再试");
            return;
        }
        RemoteMirrorSession sessionRef = s;
        run(() -> {
            if (sessionRef.mapper().isHorizontal()) {
                sessionRef.controller().setRotationVertical();
                sessionRef.mapper().setHorizontal(false);
            } else {
                sessionRef.controller().setRotationHorizontal();
                sessionRef.mapper().setHorizontal(true);
            }
        });
        javafx.application.Platform.runLater(() -> {
            var b = sessionRef.getView().getLayoutBounds();
            if (b.getWidth() > 0 && b.getHeight() > 0) {
                double delta = b.getHeight() - b.getWidth();
                stage.setWidth(stage.getWidth() + delta);
                stage.setHeight(stage.getHeight() - delta);
            }
        });
    }

    private void onPaste() {
        if (session == null) {
            return;
        }
        var cb = javafx.scene.input.Clipboard.getSystemClipboard();
        String text = cb == null ? null : cb.getString();
        if (text == null || text.isEmpty()) {
            setVideoStatus("剪贴板没有可粘贴的文本");
            return;
        }
        session.textInput().injectNow(text);
        setVideoStatus("已发送 " + text.length() + " 个字符到手机输入框");
    }

    private void onTextInput() {
        if (session == null) {
            return;
        }
        javafx.stage.Stage dialog = new javafx.stage.Stage();
        dialog.initOwner(stage);
        dialog.setTitle("输入文本到手机");

        var area = new javafx.scene.control.TextArea();
        area.setPromptText("输入文本（完整支持中文输入法 / ⌘V 粘贴）\n回车发送 · Shift+回车换行");
        area.setWrapText(true);
        area.setPrefRowCount(4);

        var hint = new Label("发送后文本将直接注入手机当前聚焦输入框");
        hint.setTextFill(STATUS_FG);
        hint.setPadding(new Insets(4, 0, 0, 0));

        var send = new javafx.scene.control.Button("发送到手机");
        send.setDefaultButton(true);
        send.setOnAction(e -> {
            String text = area.getText();
            if (text.isEmpty()) {
                return;
            }
            session.textInput().injectNow(text);
            setVideoStatus("已发送 " + text.length() + " 个字符到手机输入框");
            area.clear();
            area.requestFocus();
        });
        area.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER && !e.isShiftDown()) {
                send.fire();
                e.consume();
            }
        });

        var root = new javafx.scene.layout.VBox(8, area, send, hint);
        root.setPadding(new Insets(12));
        var scene = new javafx.scene.Scene(root, 420, 220);
        dialog.setScene(scene);
        dialog.show();
        area.requestFocus();
    }

    private void onToggleTop() {
        alwaysOnTop = !alwaysOnTop;
        stage.setAlwaysOnTop(alwaysOnTop);
        setVideoStatus(alwaysOnTop ? "窗口已置顶" : "已取消置顶");
    }

    private void onScreenshot() {
        if (session == null) {
            return;
        }
        session.controlExecutor().execute(() -> {
            String msg;
            try {
                var path = session.saveScreenshot();
                msg = "截图已保存: " + path;
            } catch (Exception ex) {
                msg = "截图失败: " + ex.getMessage();
            }
            setVideoStatus(msg);
        });
    }

    private void onAbout() {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("关于 UniLink");
        alert.setHeaderText("UniLink v" + com.hnscrcpy.App.VERSION);
        String deviceText = device != null ? ("[" + device.platform().label() + "] " + device.displayName()) : "未连接";
        alert.setContentText("跨平台无线投屏远控 · 声音同步 · 无线文件互传工具\n当前设备: " + deviceText
                + "\n\n• 鸿蒙 6.0 / NEXT：hosScrcpy H.264 + UniLink 伴侣传声与文件互传"
                + "\n• Android：内置 ADB + scrcpy v3.1 音视频流、真息屏操控与 /sdcard 无线文件管理"
                + "\n• macOS 深度集成：媒体键 / 控制中心接管、后台隐藏程序坞与离开自动重连");
        alert.initOwner(stage);
        var pane = alert.getDialogPane();
        pane.getStyleClass().add("about-dialog");
        pane.getStylesheets().add(toolbarStylesheetUrl());
        alert.showAndWait();
    }

    static String toolbarStylesheetUrl() {
        return UiStyles.dataUrl(toolbarCss());
    }

    static String toolbarCss() {
        return """
                .tool-pill {
                    -fx-background-color: linear-gradient(to bottom, #171d2b, #121723);
                    -fx-background-radius: 18;
                    -fx-border-color: #263047;
                    -fx-border-radius: 18;
                    -fx-border-width: 1;
                    -fx-padding: 6 7 6 7;
                    -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.55), 20, 0, 0, 6);
                }
                .tool-btn {
                    -fx-background-color: transparent;
                    -fx-background-radius: 9;
                    -fx-cursor: hand;
                    -fx-padding: 6;
                }
                .tool-btn:hover { -fx-background-color: rgba(255,255,255,0.08); }
                .tool-btn:pressed { -fx-background-color: rgba(255,255,255,0.14); }
                .tool-btn-active { -fx-background-color: rgba(99,102,241,0.22); }
                .tool-btn-active:hover { -fx-background-color: rgba(99,102,241,0.32); }
                .tool-sep { -fx-background-color: #232c42; }
                .menu-panel {
                    -fx-background-color: #141926;
                    -fx-background-radius: 13;
                    -fx-padding: 8;
                    -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.55), 24, 0, 0, 8);
                    -fx-border-color: #28334d;
                    -fx-border-radius: 13;
                }
                .menu-row {
                    -fx-padding: 9 14 9 12;
                    -fx-cursor: hand;
                    -fx-min-width: 235;
                    -fx-background-radius: 8;
                }
                .menu-row:hover { -fx-background-color: rgba(99,102,241,0.18); }
                .menu-label { -fx-text-fill: #e2e8f0; -fx-font-size: 13; }
                .menu-shortcut { -fx-text-fill: #64748b; -fx-font-size: 12; -fx-font-family: "SF Mono", "Menlo", monospace; }
                .menu-check { -fx-text-fill: #34d399; -fx-font-size: 13; -fx-font-weight: bold; }
                .menu-sep { -fx-background-color: #21293d; }
                .about-dialog { -fx-background-color: #131824; }
                .about-dialog .label { -fx-text-fill: #e2e8f0; }
                .about-dialog .button {
                    -fx-background-color: linear-gradient(to bottom, #6366f1, #4f46e5);
                    -fx-text-fill: #ffffff;
                    -fx-background-radius: 8;
                    -fx-padding: 6 22 6 22;
                    -fx-cursor: hand;
                }
                .about-dialog .button:hover { -fx-background-color: #4f46e5; }
                """;
    }

    public void closeSession() {
        closeAsync();
    }

    public CompletableFuture<Void> closeForAppExit() {
        if (javafx.application.Platform.isFxApplicationThread()) {
            if (stage.isShowing()) {
                stage.hide();
            }
        } else {
            javafx.application.Platform.runLater(() -> {
                if (stage.isShowing()) {
                    stage.hide();
                }
            });
        }
        return closeAsync();
    }

    public CompletableFuture<Void> closeAsync() {
        if (!closed.compareAndSet(false, true)) {
            return closeFuture;
        }
        stopMp4Recording(false);
        stopGifRecording(false);
        var poller = this.volumePoller;
        this.volumePoller = null;
        if (poller != null) {
            poller.shutdownNow();
        }
        AudioSyncService a = audioSync;
        audioSync = null;
        RemoteMirrorSession s = session;
        session = null;
        String suffix = device != null ? device.serial() : "";

        CompletableFuture<Void> audioTask = (a == null)
                ? CompletableFuture.completedFuture(null)
                : runDaemonTask("mirror-audio-close-" + suffix, () -> {
                    try {
                        a.close();
                    } catch (RuntimeException e) {
                        log.debug("audio close failed: {}", e.toString());
                    }
                });

        CompletableFuture<Void> sessionTask = (s == null)
                ? CompletableFuture.completedFuture(null)
                : runDaemonTask("mirror-session-close-" + suffix, () -> {
                    try {
                        s.close();
                    } catch (RuntimeException e) {
                        log.debug("session close failed: {}", e.toString());
                    }
                });

        CompletableFuture.allOf(audioTask, sessionTask)
                .whenComplete((v, err) -> closeFuture.complete(null));

        Runnable cb = onClosed;
        onClosed = null;
        if (cb != null) {
            cb.run();
        }
        return closeFuture;
    }

    private static CompletableFuture<Void> runDaemonTask(String threadName, Runnable task) {
        CompletableFuture<Void> f = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            try {
                task.run();
            } finally {
                f.complete(null);
            }
        }, threadName);
        t.setDaemon(true);
        t.start();
        return f;
    }

    public void setOnClosed(Runnable onClosed) {
        this.onClosed = onClosed;
    }

    public void setOnShowMainWindow(Runnable onShowMainWindow) {
        this.onShowMainWindow = onShowMainWindow != null ? onShowMainWindow : () -> { };
    }

    public void setOnQuitApp(Runnable onQuitApp) {
        this.onQuitApp = onQuitApp != null ? onQuitApp : javafx.application.Platform::exit;
    }

    public void setOnOpenFiles(Consumer<DeviceInfo> onOpenFiles) {
        this.onOpenFiles = onOpenFiles != null ? onOpenFiles : d -> { };
    }

    public void setOnRemoteClipboard(Consumer<String> onRemoteClipboard) {
        this.onRemoteClipboard = onRemoteClipboard != null ? onRemoteClipboard : s -> { };
    }

    /** 静默将 Mac 剪贴板推送到当前投屏的 Android 设备。 */
    public void pushClipboardSilent(String text) {
        RemoteMirrorSession s = this.session;
        if (s instanceof AndroidMirrorSession androidSession) {
            androidSession.pushClipboardSilent(text);
        }
    }

    /** 手机离开再回到 Wi-Fi 且动态无线调试端口发生变化时，在原窗口内无缝热迁移到新地址。 */
    private void migrateToWirelessEndpoint(String newSerial) {
        if (closed.get() || newSerial == null || newSerial.isBlank()) {
            return;
        }
        DeviceInfo prev = this.device;
        String oldSerial = prev != null ? prev.serial() : "";
        if (newSerial.equals(oldSerial)) {
            return;
        }
        DeviceInfo updated = new DeviceInfo(
                newSerial,
                prev != null ? prev.model() : "",
                prev != null ? prev.osVersion() : "",
                prev != null ? prev.platform() : com.hnscrcpy.device.DevicePlatform.HARMONY);
        this.device = updated;
        if (appConfig != null) {
            appConfig.setLastSerial(newSerial);
            if (updated.isAndroid()) {
                appConfig.setLastAndroidWirelessAddr(newSerial);
            } else {
                appConfig.setLastWirelessAddr(newSerial);
            }
            appConfig.save();
        }
        onSerialMigrated.accept(oldSerial, newSerial);

        AudioSyncService oldAudio = this.audioSync;
        this.audioSync = null;
        RemoteMirrorSession oldSession = this.session;
        this.session = null;

        javafx.application.Platform.runLater(() -> {
            if (!closed.get()) {
                stage.setTitle(windowTitle(updated));
                refreshNowPlaying();
            }
        });

        Thread migrator = new Thread(() -> {
            if (oldAudio != null) {
                try {
                    oldAudio.close();
                } catch (RuntimeException ignored) {
                }
            }
            if (oldSession != null) {
                try {
                    oldSession.close();
                } catch (RuntimeException ignored) {
                }
            }
            if (!closed.get() && frameRenderer != null && screenView != null && windowScene != null) {
                startSession(updated, videoConfig, controlEnabled, frameRenderer, screenView, windowScene);
            }
        }, "mirror-migrate-" + newSerial);
        migrator.setDaemon(true);
        migrator.start();
    }

    public void setOnWindowFocused(Runnable onWindowFocused) {
        this.onWindowFocused = onWindowFocused != null ? onWindowFocused : () -> { };
    }

    public void setOnSerialMigrated(java.util.function.BiConsumer<String, String> onSerialMigrated) {
        this.onSerialMigrated = onSerialMigrated != null ? onSerialMigrated : (o, n) -> { };
    }

    public String currentSerial() {
        DeviceInfo d = this.device;
        return d != null ? d.serial() : "";
    }

    public void requestFocus() {
        if (stage.isIconified()) {
            stage.setIconified(false);
        }
        stage.toFront();
        stage.requestFocus();
    }
}
