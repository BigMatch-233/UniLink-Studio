package com.hnscrcpy.ui;

import com.hnscrcpy.android.AndroidAudioOnlySession;
import com.hnscrcpy.audio.AudioSyncService;
import com.hnscrcpy.audio.PhoneVolumeService;
import com.hnscrcpy.control.DeviceController;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.DevicePlatform;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.device.LanScanner;
import com.hnscrcpy.mac.MacNativeBridge;
import com.hnscrcpy.util.AppConfig;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * UniLink「仅听声（纯声音流转）」迷你播控窗口：
 * 不启动视频流与画面解码（省电、零带宽冗余），同时完整保留：
 * <ul>
 *   <li>鸿蒙系统内录（手机自动静音、退出自动恢复音量）与 Android 11+ scrcpy 纯音频流</li>
 *   <li>macOS 控制中心 / Fn+F7/F8/F9 / AirPods 全局媒体键接管</li>
 *   <li>离开局域网回来后自动重连（含动态无线调试端口自动迁移）</li>
 *   <li>后台隐藏程序坞（Dock）与一键无缝切回完整投屏窗口</li>
 * </ul>
 */
public final class AudioOnlyWindow {

    private static final Logger log = LoggerFactory.getLogger(AudioOnlyWindow.class);

    private static final String CSS = """
            .ao-root {
                -fx-background-color: #0b0e14;
                -fx-font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "SF Pro Text", "PingFang SC", "Segoe UI", "Microsoft YaHei UI", sans-serif;
            }
            .ao-title {
                -fx-text-fill: #f8fafc;
                -fx-font-size: 14.5px;
                -fx-font-weight: 800;
            }
            .ao-pill-harmony {
                -fx-background-color: rgba(59,130,246,0.18);
                -fx-border-color: rgba(96,165,250,0.30);
                -fx-border-radius: 6;
                -fx-text-fill: #93c5fd;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-background-radius: 6;
                -fx-padding: 2 7 2 7;
            }
            .ao-pill-android {
                -fx-background-color: rgba(16,185,129,0.18);
                -fx-border-color: rgba(52,211,153,0.30);
                -fx-border-radius: 6;
                -fx-text-fill: #6ee7b7;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-background-radius: 6;
                -fx-padding: 2 7 2 7;
            }
            .ao-status {
                -fx-background-color: #131824;
                -fx-border-color: #1f273b;
                -fx-border-radius: 10;
                -fx-text-fill: #cbd5e1;
                -fx-font-size: 11.5px;
                -fx-background-radius: 10;
                -fx-padding: 8 11 8 11;
            }
            .ao-ctrl-btn {
                -fx-background-color: #171d2c;
                -fx-border-color: #252f46;
                -fx-border-radius: 18;
                -fx-text-fill: #e2e8f0;
                -fx-font-size: 14px;
                -fx-background-radius: 18;
                -fx-min-width: 36;
                -fx-min-height: 36;
                -fx-cursor: hand;
            }
            .ao-ctrl-btn:hover { -fx-background-color: #222a3e; -fx-border-color: #3d4c70; }
            .ao-play-btn {
                -fx-background-color: linear-gradient(to bottom, #6366f1, #4f46e5);
                -fx-text-fill: #ffffff;
                -fx-font-size: 15px;
                -fx-font-weight: bold;
                -fx-background-radius: 21;
                -fx-min-width: 42;
                -fx-min-height: 42;
                -fx-cursor: hand;
                -fx-effect: dropshadow(gaussian, rgba(99,102,241,0.40), 12, 0, 0, 2);
            }
            .ao-play-btn:hover { -fx-background-color: linear-gradient(to bottom, #7577f6, #5b52ee); }
            .ao-btn {
                -fx-background-color: #171d2c;
                -fx-border-color: #252f46;
                -fx-border-radius: 8;
                -fx-text-fill: #cbd5e1;
                -fx-font-size: 11.5px;
                -fx-font-weight: 600;
                -fx-background-radius: 8;
                -fx-padding: 5 10 5 10;
                -fx-cursor: hand;
            }
            .ao-btn:hover { -fx-background-color: #222a3e; -fx-text-fill: #f8fafc; }
            .ao-btn-active {
                -fx-background-color: #4f46e5;
                -fx-border-color: #6366f1;
                -fx-text-fill: #ffffff;
            }
            .ao-btn-danger {
                -fx-background-color: rgba(239,68,68,0.16);
                -fx-border-color: rgba(248,113,113,0.30);
                -fx-border-radius: 8;
                -fx-text-fill: #fca5a5;
                -fx-font-size: 11.5px;
                -fx-font-weight: bold;
                -fx-background-radius: 8;
                -fx-padding: 5 10 5 10;
                -fx-cursor: hand;
            }
            .ao-btn-danger:hover { -fx-background-color: rgba(239,68,68,0.28); }
            .ao-gain-label {
                -fx-text-fill: #64748b;
                -fx-font-size: 11px;
                -fx-font-weight: 600;
            }
            .ao-vol-pill {
                -fx-background-color: #131824;
                -fx-border-color: #1f273b;
                -fx-border-radius: 8;
                -fx-text-fill: #e2e8f0;
                -fx-font-size: 11.5px;
                -fx-font-weight: bold;
                -fx-background-radius: 8;
                -fx-padding: 4 9 4 9;
            }
            .ao-vol-pill-muted {
                -fx-background-color: rgba(16,185,129,0.16);
                -fx-border-color: rgba(52,211,153,0.32);
                -fx-text-fill: #6ee7b7;
            }
            """;

    private final Stage stage = new Stage();
    private final Label titleLabel = new Label();
    private final Label platformPill = new Label();
    private final Label statusLabel = new Label("正在建立纯声音流转通道…");
    private final Label phoneVolLabel = new Label("📱 手机音量 --");
    private final Label gainValueLabel = new Label("100%");
    private final Button pinBtn = new Button("置顶");
    private final Button muteBtn = new Button("🔊");
    private final Button phoneMuteBtn = new Button("🔇 静音手机");

    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final CompletableFuture<Void> closeFuture = new CompletableFuture<>();
    private final ExecutorService mediaExecutor;
    private final ScheduledExecutorService harmonyReconnectScheduler;
    private final ScheduledExecutorService volumePoller;
    private final long[] lastHarmonyPortScanAtMs = new long[1];

    private volatile DeviceInfo device;
    private volatile PhoneVolumeService.VolumeState lastPhoneVolume;
    private AppConfig appConfig;
    private HdcClient hdc;
    private AdbClient adb;
    private volatile AudioSyncService harmonyAudio;
    private volatile AndroidAudioOnlySession androidAudio;
    private volatile boolean alwaysOnTop;
    private volatile boolean muted;
    private volatile boolean mediaAssumedPlaying = true;
    private volatile long manualMediaToggleAtMs;
    private volatile boolean harmonySeenStreaming;

    private Runnable onClosed = () -> { };
    private Runnable onShowMainWindow = () -> { };
    private Runnable onQuitApp = Platform::exit;
    private Runnable onWindowFocused = () -> { };
    private Consumer<DeviceInfo> onSwitchToMirror = d -> { };
    private Consumer<DeviceInfo> onOpenFiles = d -> { };
    private BiConsumer<String, String> onSerialMigrated = (o, n) -> { };

    public AudioOnlyWindow() {
        this.mediaExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "audio-only-media-keys");
            t.setDaemon(true);
            return t;
        });
        this.harmonyReconnectScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "audio-only-reconnect");
            t.setDaemon(true);
            return t;
        });
        this.volumePoller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "audio-only-vol-poll");
            t.setDaemon(true);
            return t;
        });
    }

    public void open(DeviceInfo device, AppConfig appConfig, HdcClient hdc, AdbClient adb) {
        this.device = device;
        this.appConfig = appConfig;
        this.hdc = hdc;
        this.adb = adb;

        VBox root = buildUi(device);
        Scene scene = new Scene(root, 430, 272);
        scene.getStylesheets().add(UiStyles.dataUrl(CSS));
        registerAccelerators(scene);

        stage.setTitle(windowTitle(device));
        stage.getIcons().add(new javafx.scene.image.Image(getClass().getResourceAsStream("/icon.png")));
        stage.setResizable(false);
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> closeAsync());
        stage.setOnHidden(e -> closeAsync());
        stage.focusedProperty().addListener((obs, oldV, focused) -> {
            if (Boolean.TRUE.equals(focused) && !closed.get()) {
                onWindowFocused.run();
                refreshNowPlaying();
            }
        });
        stage.show();
        refreshNowPlaying();

        startAudioBackend(device);
        volumePoller.scheduleWithFixedDelay(this::pollPhoneVolumeSafely, 1, 3, TimeUnit.SECONDS);
    }

    private VBox buildUi(DeviceInfo d) {
        platformPill.setText(d.platform().label());
        platformPill.getStyleClass().add(d.isAndroid() ? "ao-pill-android" : "ao-pill-harmony");

        String modelName = (d.model() == null || d.model().isBlank()) ? d.serial() : d.model();
        titleLabel.setText(modelName);
        titleLabel.getStyleClass().add("ao-title");

        pinBtn.getStyleClass().add("ao-btn");
        pinBtn.setTooltip(new Tooltip("窗口置顶 (⌘T)"));
        pinBtn.setOnAction(e -> onToggleTop());

        Button mainBtn = new Button("主界面");
        mainBtn.getStyleClass().add("ao-btn");
        mainBtn.setTooltip(new Tooltip("显示主界面 (⌘0)"));
        mainBtn.setOnAction(e -> onShowMainWindow.run());

        HBox header = new HBox(8, platformPill, titleLabel, spacer(), pinBtn, mainBtn);
        header.setAlignment(Pos.CENTER_LEFT);

        statusLabel.getStyleClass().add("ao-status");
        statusLabel.setMaxWidth(Double.MAX_VALUE);

        // 播控按键区
        Button prevBtn = new Button("⏮");
        prevBtn.getStyleClass().add("ao-ctrl-btn");
        prevBtn.setTooltip(new Tooltip("上一首 (⌘[ / Fn+F7)"));
        prevBtn.setOnAction(e -> onMediaPrevious());

        Button playBtn = new Button("⏯");
        playBtn.getStyleClass().add("ao-play-btn");
        playBtn.setTooltip(new Tooltip("播放 / 暂停 (⌘P / Fn+F8)"));
        playBtn.setOnAction(e -> onMediaPlayPause());

        Button nextBtn = new Button("⏭");
        nextBtn.getStyleClass().add("ao-ctrl-btn");
        nextBtn.setTooltip(new Tooltip("下一首 (⌘] / Fn+F9)"));
        nextBtn.setOnAction(e -> onMediaNext());

        Button volDownBtn = new Button("🔉");
        volDownBtn.getStyleClass().add("ao-ctrl-btn");
        volDownBtn.setTooltip(new Tooltip("手机音量减"));
        volDownBtn.setOnAction(e -> sendPhoneVolume(false));

        Button volUpBtn = new Button("🔊");
        volUpBtn.getStyleClass().add("ao-ctrl-btn");
        volUpBtn.setTooltip(new Tooltip("手机音量加"));
        volUpBtn.setOnAction(e -> sendPhoneVolume(true));

        HBox mediaDeck = new HBox(10, prevBtn, playBtn, nextBtn, spacer(), volDownBtn, volUpBtn);
        mediaDeck.setAlignment(Pos.CENTER_LEFT);

        // 手机实际音量显示 + 一键完全静音 (0)
        phoneVolLabel.getStyleClass().add("ao-vol-pill");
        phoneMuteBtn.getStyleClass().add("ao-btn");
        phoneMuteBtn.setTooltip(new Tooltip("一键将手机媒体音量降至 0（完全静音，⇧⌘M）"));
        phoneMuteBtn.setOnAction(e -> onMutePhoneToZero());
        HBox phoneVolRow = new HBox(8, phoneVolLabel, spacer(), phoneMuteBtn);
        phoneVolRow.setAlignment(Pos.CENTER_LEFT);

        // Mac 端增益滑块 + 静音开关
        int initGain = appConfig != null ? appConfig.macAudioGainPercent() : 100;
        muteBtn.getStyleClass().add("ao-btn");
        muteBtn.setTooltip(new Tooltip("电脑端静音/恢复 (⌘M)"));
        muteBtn.setOnAction(e -> onToggleMute());

        Label gainTitle = new Label("Mac 音量");
        gainTitle.getStyleClass().add("ao-gain-label");
        Slider gainSlider = new Slider(0, 200, initGain);
        HBox.setHgrow(gainSlider, Priority.ALWAYS);
        gainValueLabel.setText(initGain + "%");
        gainValueLabel.getStyleClass().add("ao-gain-label");
        gainValueLabel.setMinWidth(38);
        gainSlider.valueProperty().addListener((obs, oldV, newV) -> {
            int pct = (int) Math.round(newV.doubleValue());
            gainValueLabel.setText(pct + "%");
            applyGain(pct);
        });

        HBox gainRow = new HBox(8, muteBtn, gainTitle, gainSlider, gainValueLabel);
        gainRow.setAlignment(Pos.CENTER_LEFT);

        // 底部快捷切换栏
        Button switchMirrorBtn = new Button("📱 切回投屏");
        switchMirrorBtn.getStyleClass().add("ao-btn");
        switchMirrorBtn.setOnAction(e -> {
            DeviceInfo cur = this.device;
            if (cur != null) {
                onSwitchToMirror.accept(cur);
            }
        });

        Button filesBtn = new Button("📁 文件");
        filesBtn.getStyleClass().add("ao-btn");
        filesBtn.setOnAction(e -> {
            DeviceInfo cur = this.device;
            if (cur != null) {
                onOpenFiles.accept(cur);
            }
        });

        Button stopBtn = new Button("停止听声");
        stopBtn.getStyleClass().add("ao-btn-danger");
        stopBtn.setOnAction(e -> stage.close());

        HBox footer = new HBox(8, switchMirrorBtn, filesBtn, spacer(), stopBtn);
        footer.setAlignment(Pos.CENTER_LEFT);

        VBox root = new VBox(11, header, statusLabel, mediaDeck, phoneVolRow, gainRow, footer);
        root.getStyleClass().add("ao-root");
        root.setPadding(new Insets(14, 16, 14, 16));
        return root;
    }

    private void startAudioBackend(DeviceInfo d) {
        if (closed.get()) {
            return;
        }
        float gain = appConfig != null ? (appConfig.macAudioGainPercent() / 100.0f) : 1.0f;
        if (d.isAndroid()) {
            if (adb == null) {
                setStatus("未找到内置 ADB 工具");
                return;
            }
            AndroidAudioOnlySession s = new AndroidAudioOnlySession(
                    d.serial(),
                    adb,
                    muted ? 0.0f : gain,
                    this::setStatus,
                    this::onAudioSignalChanged,
                    this::migrateToWirelessEndpoint,
                    () -> appConfig == null || appConfig.autoReconnect());
            this.androidAudio = s;
            s.startAsync();
        } else {
            AudioSyncService a = new AudioSyncService(
                    d.serial(),
                    hdc,
                    appConfig,
                    msg -> {
                        if (msg.contains("声音同步中")) {
                            harmonySeenStreaming = true;
                        }
                        setStatus(msg + (msg.contains("声音同步中") ? " · 零画面开销" : ""));
                    },
                    active -> { });
            a.setGain(muted ? 0.0f : gain);
            a.setPlaybackSignalListener(this::onAudioSignalChanged);
            this.harmonyAudio = a;
            a.startAsync();

            if (d.isWireless()) {
                harmonyReconnectScheduler.scheduleWithFixedDelay(
                        this::checkHarmonyWirelessReconnect, 6, 5, TimeUnit.SECONDS);
            }
        }
    }

    /** 鸿蒙纯声音模式下的轻量断线检测与离开返回自动重连。 */
    private void checkHarmonyWirelessReconnect() {
        if (closed.get()) {
            return;
        }
        if (appConfig != null && !appConfig.autoReconnect()) {
            return;
        }
        AudioSyncService a = this.harmonyAudio;
        DeviceInfo d = this.device;
        if (a == null || d == null || !d.isWireless() || !a.isRunning() || a.isStreaming()) {
            return;
        }
        if (!harmonySeenStreaming) {
            return;
        }
        var resolved = LanScanner.tryReconnectWireless(
                d.serial(), hdc, lastHarmonyPortScanAtMs, this::setStatus);
        if (resolved.isEmpty()) {
            setStatus("🌙 手机暂离局域网，回来连上 Wi‑Fi 后自动恢复声音…");
            return;
        }
        String newAddr = resolved.get();
        if (!newAddr.equals(d.serial())) {
            migrateToWirelessEndpoint(newAddr);
        } else {
            a.rebindTunnelIfNeeded();
        }
    }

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
                prev != null ? prev.platform() : DevicePlatform.HARMONY);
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
        Platform.runLater(() -> {
            if (!closed.get()) {
                stage.setTitle(windowTitle(updated));
                refreshNowPlaying();
            }
        });

        AudioSyncService oldH = this.harmonyAudio;
        this.harmonyAudio = null;
        AndroidAudioOnlySession oldA = this.androidAudio;
        this.androidAudio = null;

        Thread migrator = new Thread(() -> {
            if (oldH != null) {
                try {
                    oldH.close();
                } catch (RuntimeException ignored) {
                }
            }
            if (oldA != null) {
                try {
                    oldA.close();
                } catch (RuntimeException ignored) {
                }
            }
            if (!closed.get()) {
                startAudioBackend(updated);
            }
        }, "audio-only-migrate-" + newSerial);
        migrator.setDaemon(true);
        migrator.start();
    }

    private void applyGain(int percent) {
        if (appConfig != null) {
            appConfig.setMacAudioGainPercent(percent);
            appConfig.save();
        }
        float effective = muted ? 0.0f : (percent / 100.0f);
        AudioSyncService h = this.harmonyAudio;
        if (h != null) {
            h.setGain(effective);
        }
        AndroidAudioOnlySession a = this.androidAudio;
        if (a != null) {
            a.setGain(effective);
        }
    }

    private void onToggleMute() {
        muted = !muted;
        muteBtn.setText(muted ? "🔇" : "🔊");
        int pct = appConfig != null ? appConfig.macAudioGainPercent() : 100;
        AudioSyncService h = this.harmonyAudio;
        if (h != null) {
            h.setGain(muted ? 0.0f : (pct / 100.0f));
            setStatus(muted ? "🔇 电脑端已静音（音频通道保持连接）" : "🔊 声音同步中 · 零画面开销");
        }
        AndroidAudioOnlySession a = this.androidAudio;
        if (a != null) {
            a.setMuted(muted);
        }
    }

    private void onToggleTop() {
        alwaysOnTop = !alwaysOnTop;
        stage.setAlwaysOnTop(alwaysOnTop);
        pinBtn.getStyleClass().remove("ao-btn-active");
        if (alwaysOnTop) {
            pinBtn.getStyleClass().add("ao-btn-active");
        }
    }

    private void onAudioSignalChanged(boolean audible) {
        if (System.currentTimeMillis() - manualMediaToggleAtMs > 1_500) {
            this.mediaAssumedPlaying = audible;
            refreshNowPlaying();
        }
    }

    public void refreshNowPlaying() {
        if (closed.get() || device == null) {
            return;
        }
        MacNativeBridge.updateNowPlaying(
                device.displayName(),
                "UniLink · 纯声音流转 (" + device.platform().label() + ")",
                mediaAssumedPlaying);
    }

    public void handleSystemMediaAction(int actionCode) {
        if (closed.get()) {
            return;
        }
        switch (actionCode) {
            case MacNativeBridge.ACTION_MEDIA_PLAY -> {
                mediaAssumedPlaying = true;
                manualMediaToggleAtMs = System.currentTimeMillis();
                sendMediaKey(DeviceController.KEY_MEDIA_PLAY_PAUSE, 0);
                refreshNowPlaying();
            }
            case MacNativeBridge.ACTION_MEDIA_PAUSE -> {
                mediaAssumedPlaying = false;
                manualMediaToggleAtMs = System.currentTimeMillis();
                sendMediaKey(DeviceController.KEY_MEDIA_PLAY_PAUSE, 0);
                refreshNowPlaying();
            }
            case MacNativeBridge.ACTION_MEDIA_TOGGLE_PLAY_PAUSE -> onMediaPlayPause();
            case MacNativeBridge.ACTION_MEDIA_PREVIOUS -> onMediaPrevious();
            case MacNativeBridge.ACTION_MEDIA_NEXT -> onMediaNext();
            default -> {
            }
        }
    }

    private void onMediaPlayPause() {
        mediaAssumedPlaying = !mediaAssumedPlaying;
        manualMediaToggleAtMs = System.currentTimeMillis();
        sendMediaKey(DeviceController.KEY_MEDIA_PLAY_PAUSE, 0);
        refreshNowPlaying();
    }

    private void onMediaPrevious() {
        mediaAssumedPlaying = true;
        manualMediaToggleAtMs = System.currentTimeMillis();
        sendMediaKey(DeviceController.KEY_MEDIA_PREVIOUS, -1);
        refreshNowPlaying();
    }

    private void onMediaNext() {
        mediaAssumedPlaying = true;
        manualMediaToggleAtMs = System.currentTimeMillis();
        sendMediaKey(DeviceController.KEY_MEDIA_NEXT, 1);
        refreshNowPlaying();
    }

    /** dir: 0=play/pause, -1=prev, 1=next */
    private void sendMediaKey(int harmonyCode, int dir) {
        DeviceInfo d = this.device;
        if (d == null) {
            return;
        }
        if (d.isAndroid()) {
            AndroidAudioOnlySession a = this.androidAudio;
            if (a != null) {
                if (dir < 0) a.sendMediaPrevious();
                else if (dir > 0) a.sendMediaNext();
                else a.sendMediaPlayPause();
            }
        } else if (hdc != null) {
            mediaExecutor.execute(() ->
                    hdc.shell(d.serial(), "uinput -K -d " + harmonyCode + " -u " + harmonyCode, 5));
        }
    }

    private void sendPhoneVolume(boolean up) {
        DeviceInfo d = this.device;
        if (d == null) {
            return;
        }
        if (d.isAndroid()) {
            AndroidAudioOnlySession a = this.androidAudio;
            if (a != null) {
                if (up) a.sendVolumeUp();
                else a.sendVolumeDown();
            }
        } else if (hdc != null) {
            int code = up ? 16 : 17;
            mediaExecutor.execute(() ->
                    hdc.shell(d.serial(), "uinput -K -d " + code + " -u " + code, 5));
        }
        scheduleQuickVolumeRefresh();
    }

    private void onMutePhoneToZero() {
        DeviceInfo d = this.device;
        if (d == null || closed.get()) {
            return;
        }
        phoneMuteBtn.setDisable(true);
        setStatus("🔇 正在一键静音手机 (设为 0)…");
        int known = lastPhoneVolume != null ? lastPhoneVolume.current() : -1;
        mediaExecutor.execute(() -> {
            var res = PhoneVolumeService.muteToZero(d, hdc, adb, known);
            Platform.runLater(() -> {
                phoneMuteBtn.setDisable(false);
                res.ifPresent(this::applyPhoneVolumeUi);
                setStatus("🔇 手机已一键完全静音 (0)");
            });
            scheduleQuickVolumeRefresh();
        });
    }

    private void pollPhoneVolumeSafely() {
        if (closed.get()) {
            return;
        }
        DeviceInfo d = this.device;
        if (d == null) {
            return;
        }
        PhoneVolumeService.queryVolume(d, hdc, adb)
                .ifPresent(v -> Platform.runLater(() -> applyPhoneVolumeUi(v)));
    }

    private void scheduleQuickVolumeRefresh() {
        if (closed.get()) {
            return;
        }
        try {
            volumePoller.schedule(this::pollPhoneVolumeSafely, 280, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    private void applyPhoneVolumeUi(PhoneVolumeService.VolumeState state) {
        if (closed.get() || state == null) {
            return;
        }
        this.lastPhoneVolume = state;
        phoneVolLabel.setText(state.badgeText());
        phoneVolLabel.getStyleClass().remove("ao-vol-pill-muted");
        if (state.isZero()) {
            phoneVolLabel.getStyleClass().add("ao-vol-pill-muted");
        }
    }

    private void registerAccelerators(Scene scene) {
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.DIGIT0, KeyCombination.SHORTCUT_DOWN),
                () -> onShowMainWindow.run());
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.M, KeyCombination.SHORTCUT_DOWN),
                this::onToggleMute);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.M, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN),
                this::onMutePhoneToZero);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.P, KeyCombination.SHORTCUT_DOWN),
                this::onMediaPlayPause);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.OPEN_BRACKET, KeyCombination.SHORTCUT_DOWN),
                this::onMediaPrevious);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.CLOSE_BRACKET, KeyCombination.SHORTCUT_DOWN),
                this::onMediaNext);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.T, KeyCombination.SHORTCUT_DOWN),
                this::onToggleTop);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.E, KeyCombination.SHORTCUT_DOWN),
                () -> {
                    if (device != null) {
                        onOpenFiles.accept(device);
                    }
                });
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN),
                stage::close);
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.Q, KeyCombination.SHORTCUT_DOWN),
                () -> onQuitApp.run());
    }

    private void setStatus(String msg) {
        if (Platform.isFxApplicationThread()) {
            statusLabel.setText(msg);
        } else {
            Platform.runLater(() -> statusLabel.setText(msg));
        }
    }

    private static String windowTitle(DeviceInfo d) {
        return "UniLink 仅听声 — [" + d.platform().label() + "] " + d.displayName();
    }

    private static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    public CompletableFuture<Void> closeForAppExit() {
        if (Platform.isFxApplicationThread()) {
            if (stage.isShowing()) {
                stage.hide();
            }
        } else {
            Platform.runLater(() -> {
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
        harmonyReconnectScheduler.shutdownNow();
        volumePoller.shutdownNow();
        mediaExecutor.shutdownNow();

        AudioSyncService h = this.harmonyAudio;
        this.harmonyAudio = null;
        AndroidAudioOnlySession a = this.androidAudio;
        this.androidAudio = null;
        String suffix = device != null ? device.serial() : "";

        Thread closer = new Thread(() -> {
            try {
                if (h != null) {
                    h.close();
                }
                if (a != null) {
                    a.close();
                }
            } catch (RuntimeException e) {
                log.debug("audio-only close failed: {}", e.toString());
            } finally {
                closeFuture.complete(null);
            }
        }, "audio-only-close-" + suffix);
        closer.setDaemon(true);
        closer.start();

        Runnable cb = onClosed;
        onClosed = () -> { };
        cb.run();
        return closeFuture;
    }

    public void requestFocus() {
        if (stage.isIconified()) {
            stage.setIconified(false);
        }
        stage.toFront();
        stage.requestFocus();
    }

    public String currentSerial() {
        DeviceInfo d = this.device;
        return d != null ? d.serial() : "";
    }

    public void setOnClosed(Runnable onClosed) {
        this.onClosed = onClosed != null ? onClosed : () -> { };
    }

    public void setOnShowMainWindow(Runnable onShowMainWindow) {
        this.onShowMainWindow = onShowMainWindow != null ? onShowMainWindow : () -> { };
    }

    public void setOnQuitApp(Runnable onQuitApp) {
        this.onQuitApp = onQuitApp != null ? onQuitApp : Platform::exit;
    }

    public void setOnWindowFocused(Runnable onWindowFocused) {
        this.onWindowFocused = onWindowFocused != null ? onWindowFocused : () -> { };
    }

    public void setOnSwitchToMirror(Consumer<DeviceInfo> onSwitchToMirror) {
        this.onSwitchToMirror = onSwitchToMirror != null ? onSwitchToMirror : d -> { };
    }

    public void setOnOpenFiles(Consumer<DeviceInfo> onOpenFiles) {
        this.onOpenFiles = onOpenFiles != null ? onOpenFiles : d -> { };
    }

    public void setOnSerialMigrated(BiConsumer<String, String> onSerialMigrated) {
        this.onSerialMigrated = onSerialMigrated != null ? onSerialMigrated : (o, n) -> { };
    }
}
