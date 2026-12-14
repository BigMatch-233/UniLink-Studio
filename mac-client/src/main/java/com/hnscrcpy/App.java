package com.hnscrcpy;

import com.hnscrcpy.android.AndroidAppCatalog;
import com.hnscrcpy.android.AndroidAppMetadataCache;
import com.hnscrcpy.cli.CliOptions;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.AdbMdnsDiscovery;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.DeviceMonitor;
import com.hnscrcpy.device.DevicePlatform;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.device.LanScanner;
import com.hnscrcpy.files.PhotoGalleryService;
import com.hnscrcpy.lab.DeviceTweaksService;
import com.hnscrcpy.lab.LabOperationLog;
import com.hnscrcpy.mac.MacNativeBridge;
import com.hnscrcpy.win.WindowsTrayBridge;
import com.hnscrcpy.monitor.HardwareMonitorService;
import com.hnscrcpy.sync.ClipboardSyncService;
import com.hnscrcpy.sync.NotificationSyncService;
import com.hnscrcpy.ui.AudioOnlyWindow;
import com.hnscrcpy.ui.FileManagerWindow;
import com.hnscrcpy.ui.GeekLabPane;
import com.hnscrcpy.ui.MainView;
import com.hnscrcpy.ui.MirrorWindow;
import com.hnscrcpy.util.AppConfig;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * UniLink 2.0 主入口：
 * 跨平台无线投屏、独立虚拟屏应用多开、纯听声、文件管理、mDNS 自动发现、二维码配对、
 * 跨端通知 & 短信验证码自动复制与双向剪贴板同步。
 */
public class App extends Application {

    private static final Logger log = LoggerFactory.getLogger(App.class);
    public static final String VERSION = loadVersion();

    private static String loadVersion() {
        try (var in = App.class.getResourceAsStream("/app.properties")) {
            if (in != null) {
                var p = new java.util.Properties();
                p.load(in);
                String v = p.getProperty("app.version");
                if (v != null && !v.isBlank() && !v.contains("${")) {
                    return v.trim();
                }
            }
        } catch (java.io.IOException e) {
            log.warn("read app.properties failed: {}", e.toString());
        }
        return "2.0.0-dev";
    }

    private static final long EXIT_CLEANUP_TIMEOUT_MS = 1_800;
    private static CliOptions cliOptions = CliOptions.defaults();

    private Stage mainStage;
    private DeviceMonitor monitor;
    private NotificationSyncService notificationSync;
    private ClipboardSyncService clipboardSync;
    private final HardwareMonitorService hardwareMonitor = new HardwareMonitorService();
    private final DeviceTweaksService deviceTweaks = new DeviceTweaksService(new LabOperationLog());
    private MainView mainView;
    private AppConfig config;
    private HdcClient hdc;
    private AdbClient adb;
    private boolean noControl;
    private boolean autoConnectDone;
    private volatile boolean dockHidden;
    private volatile MirrorWindow activeMirrorWindow;
    private volatile AudioOnlyWindow activeAudioWindow;
    private volatile boolean lastActiveWasAudioOnly;

    private final List<DeviceInfo> onlineDevices = new CopyOnWriteArrayList<>();
    private final Map<String, MirrorWindow> mirrorWindows = new ConcurrentHashMap<>();
    private final Map<String, AudioOnlyWindow> audioWindows = new ConcurrentHashMap<>();
    private final Map<String, FileManagerWindow> fileWindows = new ConcurrentHashMap<>();
    private final Set<CompletableFuture<Void>> pendingCleanups = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean quitting = new AtomicBoolean(false);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    @Override
    public void start(Stage stage) {
        this.mainStage = stage;
        if (com.hnscrcpy.util.Platform.isMac()) {
            // macOS 下禁止 AWT 额外抢占 Dock 图标；Windows 下需保留非无头模式以启用 SystemTray 系统托盘
            System.setProperty("java.awt.headless", "true");
        }
        Platform.setImplicitExit(false);
        Thread.currentThread().setUncaughtExceptionHandler((t, e) ->
                log.error("uncaught exception on FX application thread", e));

        WindowsTrayBridge.init(
                () -> Platform.runLater(this::showMainWindow),
                () -> Platform.runLater(this::requestAppQuit));

        MacNativeBridge.init(new MacNativeBridge.Listener() {
            @Override
            public void onMediaAction(int actionCode) {
                dispatchSystemMediaAction(actionCode);
            }

            @Override
            public void onShowMainWindow() {
                Platform.runLater(App.this::showMainWindow);
            }

            @Override
            public void onQuitApp() {
                Platform.runLater(App.this::requestAppQuit);
            }

            @Override
            public void onRestoreMirrorFocus() {
                Platform.runLater(() -> {
                    if (dockHidden) {
                        if (lastActiveWasAudioOnly) {
                            AudioOnlyWindow aw = resolveTargetAudioWindow();
                            if (aw != null) {
                                aw.requestFocus();
                                return;
                            }
                        }
                        MirrorWindow target = resolveTargetMirrorWindow();
                        if (target != null) {
                            target.requestFocus();
                            return;
                        }
                        AudioOnlyWindow aw = resolveTargetAudioWindow();
                        if (aw != null) {
                            aw.requestFocus();
                        }
                    } else if (mainStage != null && mainStage.isShowing()) {
                        mainStage.toFront();
                        mainStage.requestFocus();
                    }
                });
            }
        });

        config = AppConfig.load();
        applyCliToConfig();

        this.hdc = new HdcClient();
        this.adb = AdbClient.createDefault().orElse(null);

        clipboardSync = new ClipboardSyncService(
                item -> {
                    if (mainView != null) {
                        mainView.addClipboardItem(item);
                    }
                },
                this::pushClipboardToAllAndroidMirrors);
        clipboardSync.setAutoPushToAndroid(config.autoClipboardSync());

        notificationSync = new NotificationSyncService(
                hdc, adb,
                () -> List.copyOf(onlineDevices),
                n -> {
                    if (mainView != null) {
                        mainView.addNotification(n);
                    }
                },
                otpNote -> clipboardSync.writeToMacClipboard(
                        otpNote.otpCode(), "验证码 · " + otpNote.appName(), true));
        notificationSync.setEnabled(config.notificationSync());
        notificationSync.setAutoCopyOtp(config.autoCopyOtp());
        notificationSync.setDesktopPopup(config.desktopNotifyPopup());

        MainView.Callbacks callbacks = new MainView.Callbacks(
                this::onDeviceSelected,
                this::onAudioOnlySelected,
                this::onOpenFileManager,
                this::onLaunchVirtualApp,
                this::connectWireless,
                this::disconnectWireless,
                this::scanAndConnectWireless,
                this::pairAndroidWireless,
                () -> AdbMdnsDiscovery.discoverConnectable(adb),
                d -> AndroidAppCatalog.listApps(adb, d.serial()),
                (d, pkgs) -> AndroidAppMetadataCache.ensureMetadata(adb, d.serial(), pkgs),
                text -> clipboardSync.writeToMacClipboard(text, "Mac", false),
                this::pushClipboardToAllAndroidMirrors,
                this::onSyncOptionChanged,
                this::startQrPairing,
                (d, hz, onSnap) -> hardwareMonitor.startStream(d, adb, hdc, hz, onSnap),
                new com.hnscrcpy.ui.PhotoGalleryPane.Callbacks(
                        d -> PhotoGalleryService.listAndroidPhotos(adb, d.serial()),
                        (d, items) -> PhotoGalleryService.ensureThumbnails(adb, d.serial(), items),
                        (d, item) -> {
                            try {
                                return PhotoGalleryService.exportPhoto(
                                        adb, d.serial(), item, PhotoGalleryService.defaultExportDir());
                            } catch (Exception ex) {
                                log.warn("export photo failed: {}", ex.toString());
                                return null;
                            }
                        },
                        (d, item) -> {
                            try {
                                return PhotoGalleryService.pullForPreview(adb, d.serial(), item);
                            } catch (Exception ex) {
                                log.warn("pull photo preview failed: {}", ex.toString());
                                return null;
                            }
                        },
                        (d, localPath) -> PhotoGalleryService.uploadPhoto(adb, d.serial(), localPath),
                        this::onOpenFileManager),
                () -> new GeekLabPane(deviceTweaks, adb, hdc),
                () -> new com.hnscrcpy.ui.AiAssistantPane(deviceTweaks, adb, hdc),
                d -> new com.hnscrcpy.ui.OrionFileHubPane(d, hdc, adb, config),
                this::captureMonitorThumbnailJpeg);

        mainView = new MainView(callbacks, config);
        mainView.applyConfig(config.bitRateMbps(), config.fps());
        String initialAddr = !config.lastWirelessAddr().isBlank()
                ? config.lastWirelessAddr() : config.lastAndroidWirelessAddr();
        mainView.setWirelessAddr(initialAddr);

        monitor = new DeviceMonitor(hdc, adb, this::onDevicesChanged, config,
                (platform, newAddr) -> Platform.runLater(() -> mainView.setWirelessAddr(newAddr)));
        monitor.start();
        notificationSync.start();
        clipboardSync.start();

        javafx.geometry.Rectangle2D bounds = javafx.stage.Screen.getPrimary().getVisualBounds();
        double initW = Math.min(1240, Math.max(980, bounds.getWidth() * 0.88));
        double initH = Math.min(800, Math.max(660, bounds.getHeight() * 0.88));
        Scene mainScene = new Scene(mainView.getRoot(), initW, initH);
        mainScene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.Q, KeyCombination.SHORTCUT_DOWN),
                this::requestAppQuit);
        mainScene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN),
                this::handleMainWindowClose);

        stage.setTitle("UniLink Studio — 跨平台无线远控与极客工作台");
        stage.getIcons().add(new javafx.scene.image.Image(getClass().getResourceAsStream("/icon.png")));
        stage.setMinWidth(960);
        stage.setMinHeight(640);
        stage.setScene(mainScene);
        stage.setOnCloseRequest(e -> {
            e.consume();
            handleMainWindowClose();
        });
        stage.show();
    }

    /** 性能监控手动/掉帧自动抓拍：优先 0 开销抓取已开启的投屏实时帧，否则回退 ADB screencap 并缩放为轻量 JPEG。 */
    private byte[] captureMonitorThumbnailJpeg(DeviceInfo device) {
        if (device == null) return null;
        try {
            java.awt.image.BufferedImage img = null;
            MirrorWindow mw = mirrorWindows.get(device.serial());
            if (mw != null) {
                img = mw.snapshotCurrentFrame();
            }
            if (img == null && device.isAndroid() && adb != null) {
                java.nio.file.Path tmp = java.nio.file.Files.createTempFile("unilink-perf-cap-", ".png");
                String remote = "/data/local/tmp/unilink_perf_cap.png";
                try {
                    adb.shell(device.serial(), "screencap -p " + remote, 6);
                    var pull = adb.pull(device.serial(), remote, tmp, 6);
                    adb.shell(device.serial(), "rm -f " + remote, 4);
                    if (pull.ok() && java.nio.file.Files.size(tmp) > 1024) {
                        img = javax.imageio.ImageIO.read(tmp.toFile());
                    }
                } finally {
                    java.nio.file.Files.deleteIfExists(tmp);
                }
            }
            if (img == null) return null;
            int maxW = 360;
            int w = img.getWidth();
            int h = img.getHeight();
            int tw = Math.min(w, maxW);
            int th = Math.max(1, (int) Math.round(h * (tw / (double) w)));
            java.awt.image.BufferedImage scaled = new java.awt.image.BufferedImage(tw, th, java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = scaled.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(img, 0, 0, tw, th, null);
            g.dispose();
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream(24_576);
            javax.imageio.ImageIO.write(scaled, "jpg", baos);
            return baos.toByteArray();
        } catch (Exception ex) {
            log.debug("monitor thumbnail capture failed: {}", ex.toString());
            return null;
        }
    }

    private AutoCloseable startQrPairing(AdbMdnsDiscovery.QrPairingSession session,
                                         Consumer<String> statusCb) {
        if (adb == null) {
            statusCb.accept("当前环境未找到内置 ADB");
            return () -> { };
        }
        return AdbMdnsDiscovery.startQrPairingWatcher(adb, session, statusCb, addr -> {
            if (addr != null && addr.contains(":")) {
                config.setLastAndroidWirelessAddr(addr);
                config.save();
            }
            if (monitor != null) {
                monitor.setManualDisconnectPaused(false);
                monitor.refreshNow();
            }
            Platform.runLater(() -> mainView.setWirelessAddr(addr));
        });
    }

    private void onSyncOptionChanged(String key, boolean value) {
        switch (key) {
            case "notificationSync" -> {
                config.setNotificationSync(value);
                if (notificationSync != null) notificationSync.setEnabled(value);
            }
            case "autoCopyOtp" -> {
                config.setAutoCopyOtp(value);
                if (notificationSync != null) notificationSync.setAutoCopyOtp(value);
            }
            case "desktopNotifyPopup" -> {
                config.setDesktopNotifyPopup(value);
                if (notificationSync != null) notificationSync.setDesktopPopup(value);
            }
            case "autoClipboardSync" -> {
                config.setAutoClipboardSync(value);
                if (clipboardSync != null) clipboardSync.setAutoPushToAndroid(value);
            }
            default -> {
            }
        }
        config.save();
    }

    private void pushClipboardToAllAndroidMirrors(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        for (MirrorWindow w : mirrorWindows.values()) {
            w.pushClipboardSilent(text);
        }
    }

    private void handleMainWindowClose() {
        if (mirrorWindows.isEmpty() && audioWindows.isEmpty() && fileWindows.isEmpty()) {
            requestAppQuit();
            return;
        }
        log.info("hiding main window to background (keeping {} mirror / {} audio / {} file window(s))",
                mirrorWindows.size(), audioWindows.size(), fileWindows.size());
        dockHidden = true;
        if (monitor != null) {
            monitor.stop();
        }
        if (mainStage != null) {
            mainStage.hide();
        }
        if (mainView != null) {
            mainView.setBackgroundMode(true);
        }
        MacNativeBridge.setStatusItemVisible(true);
        MacNativeBridge.setDockIconVisible(false);
        WindowsTrayBridge.onMainWindowHidden();
    }

    private void showMainWindow() {
        if (quitting.get() || shuttingDown.get()) {
            return;
        }
        dockHidden = false;
        MacNativeBridge.setStatusItemVisible(false);
        MacNativeBridge.setDockIconVisible(true);
        if (monitor != null) {
            monitor.start();
            monitor.refreshNow();
        }
        if (mainStage != null) {
            if (mainStage.isIconified()) {
                mainStage.setIconified(false);
            }
            mainStage.show();
            mainStage.toFront();
            mainStage.requestFocus();
        }
        if (mainView != null) {
            mainView.setBackgroundMode(false);
        }
    }

    private void requestAppQuit() {
        quitting.set(true);
        Platform.exit();
    }

    private MirrorWindow resolveTargetMirrorWindow() {
        MirrorWindow cur = activeMirrorWindow;
        return cur != null ? cur : mirrorWindows.values().stream().findFirst().orElse(null);
    }

    private AudioOnlyWindow resolveTargetAudioWindow() {
        AudioOnlyWindow cur = activeAudioWindow;
        return cur != null ? cur : audioWindows.values().stream().findFirst().orElse(null);
    }

    private void dispatchSystemMediaAction(int actionCode) {
        if (lastActiveWasAudioOnly) {
            AudioOnlyWindow aw = resolveTargetAudioWindow();
            if (aw != null) {
                aw.handleSystemMediaAction(actionCode);
                return;
            }
        }
        MirrorWindow mw = resolveTargetMirrorWindow();
        if (mw != null) {
            mw.handleSystemMediaAction(actionCode);
            return;
        }
        AudioOnlyWindow aw = resolveTargetAudioWindow();
        if (aw != null) {
            aw.handleSystemMediaAction(actionCode);
        }
    }

    private void refreshRemainingNowPlaying() {
        if (mirrorWindows.isEmpty() && audioWindows.isEmpty()) {
            MacNativeBridge.deactivateNowPlaying();
            return;
        }
        if (lastActiveWasAudioOnly && activeAudioWindow != null) {
            activeAudioWindow.refreshNowPlaying();
        } else if (activeMirrorWindow != null) {
            activeMirrorWindow.refreshNowPlaying();
        } else if (activeAudioWindow != null) {
            activeAudioWindow.refreshNowPlaying();
        }
    }

    @Override
    public void stop() {
        quitting.set(true);
        if (!shuttingDown.compareAndSet(false, true)) {
            return;
        }
        log.info("UniLink stopping...");
        MacNativeBridge.shutdown();
        WindowsTrayBridge.shutdown();
        if (clipboardSync != null) clipboardSync.stop();
        if (notificationSync != null) notificationSync.close();
        if (mainView != null) mainView.dispose();
        if (monitor != null) monitor.stop();

        for (FileManagerWindow fw : List.copyOf(fileWindows.values())) {
            fw.close();
        }
        fileWindows.clear();

        List<CompletableFuture<Void>> cleanups = new ArrayList<>(pendingCleanups);
        var openWindows = List.copyOf(mirrorWindows.values());
        mirrorWindows.clear();
        for (MirrorWindow w : openWindows) {
            cleanups.add(w.closeForAppExit());
        }
        var openAudio = List.copyOf(audioWindows.values());
        audioWindows.clear();
        for (AudioOnlyWindow aw : openAudio) {
            cleanups.add(aw.closeForAppExit());
        }

        Thread exitCoordinator = new Thread(() -> {
            if (!cleanups.isEmpty()) {
                try {
                    CompletableFuture.allOf(cleanups.toArray(new CompletableFuture[0]))
                            .get(EXIT_CLEANUP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                } catch (Exception e) {
                    log.debug("bounded exit cleanup finished/timed out: {}", e.toString());
                }
            }
            Thread haltWatchdog = new Thread(() -> {
                try {
                    Thread.sleep(800);
                } catch (InterruptedException ignored) {
                }
                Runtime.getRuntime().halt(0);
            }, "app-halt-watchdog");
            haltWatchdog.setDaemon(true);
            haltWatchdog.start();
            System.exit(0);
        }, "app-exit-coordinator");
        exitCoordinator.setDaemon(false);
        exitCoordinator.start();
    }

    private void applyCliToConfig() {
        if (cliOptions.bitRate() != null) config.setBitRateMbps(cliOptions.bitRate());
        if (cliOptions.fps() != null) config.setFps(cliOptions.fps());
        if (cliOptions.serial() != null) config.setLastSerial(cliOptions.serial());
        noControl = cliOptions.noControl() || config.noControl();
    }

    private void onDevicesChanged(List<DeviceInfo> devices) {
        onlineDevices.clear();
        onlineDevices.addAll(devices);
        Platform.runLater(() -> {
            mainView.setDevices(devices);
            String want = cliOptions.serial();
            if (!autoConnectDone && want != null && !want.isEmpty()) {
                devices.stream().filter(d -> d.serial().equals(want)).findFirst().ifPresent(d -> {
                    autoConnectDone = true;
                    onDeviceSelected(d);
                });
            }
        });
    }

    private String connectWireless(String addr) {
        if (monitor != null) monitor.setManualDisconnectPaused(false);
        HdcClient.TconnResult hr = hdc.tconn(addr);
        String hMsg = hr.message().toLowerCase();
        if (hr.ok() && (hMsg.contains("connect ok") || hMsg.contains("connected") || hdc.isOnline(addr))) {
            config.setLastWirelessAddr(addr);
            config.save();
            monitor.refreshNow();
            return null;
        }
        hdc.tdisconnect(addr);

        if (adb != null) {
            AdbClient.AdbResult ar = adb.connect(addr);
            if (ar.ok() && adb.isOnline(addr)) {
                config.setLastAndroidWirelessAddr(addr);
                config.save();
                monitor.refreshNow();
                return null;
            }
            return "HDC/ADB 均未连通 (" + ar.message() + ")";
        }
        return hr.message();
    }

    private String disconnectWireless(String addr) {
        if (monitor != null) monitor.setManualDisconnectPaused(true);
        boolean anyOk = hdc.tdisconnect(addr).ok();
        if (adb != null && adb.disconnect(addr).ok()) anyOk = true;
        monitor.refreshNow();
        return anyOk ? null : "断开失败";
    }

    private Optional<String> scanAndConnectWireless(String host, Consumer<String> progress) {
        if (monitor != null) monitor.setManualDisconnectPaused(false);
        Optional<LanScanner.ScanMatch> hit = LanScanner.scanAndConnectAny(host, hdc, adb, progress);
        if (hit.isPresent()) {
            LanScanner.ScanMatch match = hit.get();
            if (match.platform() == DevicePlatform.ANDROID) {
                config.setLastAndroidWirelessAddr(match.addr());
            } else {
                config.setLastWirelessAddr(match.addr());
            }
            config.save();
            monitor.refreshNow();
            return Optional.of(match.addr());
        }
        return Optional.empty();
    }

    private String pairAndroidWireless(String addr, String pairingCode) {
        if (adb == null) return "当前环境未找到内置 ADB";
        AdbClient.AdbResult r = adb.pair(addr, pairingCode);
        return r.ok() ? null : r.message();
    }

    private void onOpenFileManager(DeviceInfo device) {
        String key = device.platform().name() + ":" + device.serial();
        FileManagerWindow existing = fileWindows.get(key);
        if (existing != null) {
            existing.requestFocus();
            return;
        }
        FileManagerWindow fm = new FileManagerWindow(device, hdc, adb, config);
        fileWindows.put(key, fm);
        fm.setOnClosed(() -> {
            fileWindows.remove(key, fm);
            maybeRestoreMainWindow();
        });
        fm.open();
    }

    private void onLaunchVirtualApp(DeviceInfo device, AndroidAppCatalog.AppItem app) {
        if (device == null || !device.isAndroid() || app == null) {
            return;
        }
        String key = device.serial() + "#app:" + app.packageName();
        MirrorWindow existing = mirrorWindows.get(key);
        if (existing != null) {
            activeMirrorWindow = existing;
            lastActiveWasAudioOnly = false;
            existing.requestFocus();
            return;
        }
        MirrorWindow window = new MirrorWindow();
        mirrorWindows.put(key, window);
        activeMirrorWindow = window;
        lastActiveWasAudioOnly = false;
        wireMirrorWindowCommon(window, key, device);
        window.openVirtualApp(device, mainView.videoConfig(), !noControl, config, hdc, adb,
                app.packageName(), app.label());
    }

    private void onAudioOnlySelected(DeviceInfo device) {
        config.setLastSerial(device.serial());
        config.save();

        AudioOnlyWindow existing = audioWindows.get(device.serial());
        if (existing != null) {
            activeAudioWindow = existing;
            lastActiveWasAudioOnly = true;
            existing.requestFocus();
            existing.refreshNowPlaying();
            return;
        }
        MirrorWindow runningMirror = mirrorWindows.remove(device.serial());
        if (runningMirror != null) {
            CompletableFuture<Void> closeF = runningMirror.closeForAppExit();
            pendingCleanups.add(closeF);
            closeF.whenComplete((v, err) -> {
                pendingCleanups.remove(closeF);
                Platform.runLater(() -> openAudioOnlyWindow(device));
            });
            return;
        }
        openAudioOnlyWindow(device);
    }

    private void openAudioOnlyWindow(DeviceInfo device) {
        if (quitting.get() || shuttingDown.get()) return;
        AudioOnlyWindow window = new AudioOnlyWindow();
        audioWindows.put(device.serial(), window);
        activeAudioWindow = window;
        lastActiveWasAudioOnly = true;
        if (monitor != null) monitor.setManualDisconnectPaused(false);
        window.setOnShowMainWindow(() -> Platform.runLater(this::showMainWindow));
        window.setOnQuitApp(() -> Platform.runLater(this::requestAppQuit));
        window.setOnOpenFiles(d -> Platform.runLater(() -> onOpenFileManager(d)));
        window.setOnSwitchToMirror(d -> Platform.runLater(() -> onDeviceSelected(d)));
        window.setOnWindowFocused(() -> {
            activeAudioWindow = window;
            lastActiveWasAudioOnly = true;
        });
        window.setOnSerialMigrated((oldSn, newSn) -> {
            if (oldSn != null) audioWindows.remove(oldSn, window);
            if (newSn != null && !newSn.isBlank()) {
                audioWindows.put(newSn, window);
                Platform.runLater(() -> mainView.setWirelessAddr(newSn));
            }
        });
        window.setOnClosed(() -> {
            String curSn = window.currentSerial();
            if (!curSn.isBlank()) audioWindows.remove(curSn, window);
            audioWindows.remove(device.serial(), window);
            CompletableFuture<Void> f = window.closeAsync();
            pendingCleanups.add(f);
            f.whenComplete((v, err) -> pendingCleanups.remove(f));

            if (activeAudioWindow == window) {
                activeAudioWindow = audioWindows.values().stream().findFirst().orElse(null);
            }
            if (activeAudioWindow == null && activeMirrorWindow != null) lastActiveWasAudioOnly = false;
            refreshRemainingNowPlaying();
            maybeRestoreMainWindow();
        });
        window.open(device, config, hdc, adb);
    }

    private void onDeviceSelected(DeviceInfo device) {
        config.setLastSerial(device.serial());
        config.setBitRateMbps(mainView.videoConfig().bitRateMbps());
        config.setFps(mainView.videoConfig().fps());
        config.save();

        MirrorWindow existing = mirrorWindows.get(device.serial());
        if (existing != null) {
            activeMirrorWindow = existing;
            lastActiveWasAudioOnly = false;
            existing.requestFocus();
            existing.refreshNowPlaying();
            return;
        }
        AudioOnlyWindow runningAudio = audioWindows.remove(device.serial());
        if (runningAudio != null) {
            CompletableFuture<Void> closeF = runningAudio.closeForAppExit();
            pendingCleanups.add(closeF);
            closeF.whenComplete((v, err) -> {
                pendingCleanups.remove(closeF);
                Platform.runLater(() -> openMirrorWindow(device));
            });
            return;
        }
        openMirrorWindow(device);
    }

    private void openMirrorWindow(DeviceInfo device) {
        if (quitting.get() || shuttingDown.get()) return;
        MirrorWindow window = new MirrorWindow();
        mirrorWindows.put(device.serial(), window);
        activeMirrorWindow = window;
        lastActiveWasAudioOnly = false;
        wireMirrorWindowCommon(window, device.serial(), device);
        window.open(device, mainView.videoConfig(), !noControl, config, hdc, adb);
    }

    private void wireMirrorWindowCommon(MirrorWindow window, String mapKey, DeviceInfo device) {
        if (monitor != null) monitor.setManualDisconnectPaused(false);
        window.setOnShowMainWindow(() -> Platform.runLater(this::showMainWindow));
        window.setOnQuitApp(() -> Platform.runLater(this::requestAppQuit));
        window.setOnOpenFiles(d -> Platform.runLater(() -> onOpenFileManager(d)));
        window.setOnRemoteClipboard(text -> {
            if (clipboardSync != null) {
                clipboardSync.onDeviceClipboardReceived(device.displayName(), text);
            }
        });
        window.setOnWindowFocused(() -> {
            activeMirrorWindow = window;
            lastActiveWasAudioOnly = false;
        });
        window.setOnSerialMigrated((oldSn, newSn) -> {
            if (oldSn != null && mapKey.equals(oldSn)) mirrorWindows.remove(oldSn, window);
            if (newSn != null && !newSn.isBlank() && !mapKey.contains("#app:")) {
                mirrorWindows.put(newSn, window);
                Platform.runLater(() -> mainView.setWirelessAddr(newSn));
            }
        });
        window.setOnClosed(() -> {
            mirrorWindows.remove(mapKey, window);
            if (!mapKey.contains("#app:")) {
                String curSn = window.currentSerial();
                if (!curSn.isBlank()) mirrorWindows.remove(curSn, window);
            }
            CompletableFuture<Void> f = window.closeAsync();
            pendingCleanups.add(f);
            f.whenComplete((v, err) -> pendingCleanups.remove(f));

            if (activeMirrorWindow == window) {
                activeMirrorWindow = mirrorWindows.values().stream().findFirst().orElse(null);
            }
            if (activeMirrorWindow == null && activeAudioWindow != null) lastActiveWasAudioOnly = true;
            refreshRemainingNowPlaying();
            maybeRestoreMainWindow();
        });
    }

    private void maybeRestoreMainWindow() {
        if (mirrorWindows.isEmpty() && audioWindows.isEmpty() && fileWindows.isEmpty()
                && !quitting.get() && !shuttingDown.get()) {
            Platform.runLater(() -> {
                if (dockHidden || (mainStage != null && !mainStage.isShowing())) {
                    showMainWindow();
                }
            });
        }
    }

    public static void main(String[] args) {
        try {
            cliOptions = CliOptions.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.println(CliOptions.usage());
            System.exit(2);
        }
        if (cliOptions.help()) {
            System.out.println(CliOptions.usage());
            System.exit(0);
        }
        if (cliOptions.version()) {
            System.out.println("UniLink v" + VERSION);
            System.exit(0);
        }
        launch(args);
    }
}
