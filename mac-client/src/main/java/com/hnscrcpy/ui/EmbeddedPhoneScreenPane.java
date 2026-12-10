package com.hnscrcpy.ui;

import com.hnscrcpy.android.AndroidMirrorSession;
import com.hnscrcpy.control.InputForwarder;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.lab.DeviceTweaksService;
import com.hnscrcpy.render.FrameRenderer;
import com.hnscrcpy.session.MirrorSession;
import com.hnscrcpy.session.RemoteMirrorSession;
import com.hnscrcpy.stream.VideoConfig;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 嵌入式实时互动手机画面面板（用于 AI 助手右侧：左对话 + 右实时画面与鼠标直控）。
 * 复用现有 AndroidMirrorSession (scrcpy v3.1) 与 MirrorSession (hosScrcpy) + InputForwarder，
 * 仅在画面节点上绑定鼠标触控，不劫持左侧聊天输入框键盘焦点。
 */
public final class EmbeddedPhoneScreenPane extends VBox {

    private static final Logger log = LoggerFactory.getLogger(EmbeddedPhoneScreenPane.class);

    private final Supplier<DeviceInfo> deviceSupplier;
    private final AdbClient adb;
    private final HdcClient hdc;
    private final DeviceTweaksService tweaks;
    private final Consumer<String> statusSink;

    private final Label titleLbl = new Label("手机实时画面");
    private final Label statePill = new Label("未连接");
    private final Button connectToggleBtn = new Button("连接画面");
    private final Label streamStatusLbl = new Label("点击「连接画面」同步实时屏幕，鼠标可直接点击/滑动接管");

    private final StackPane screenWell = new StackPane();
    private final VBox placeholderBox = new VBox(10);
    private final AiScreenFxOverlay fxOverlay = new AiScreenFxOverlay();
    private volatile int devicePhysW = 1080;
    private volatile int devicePhysH = 2400;

    private volatile RemoteMirrorSession session;
    private volatile FrameRenderer activeRenderer;
    private volatile String connectedSerial;
    private final AtomicBoolean connecting = new AtomicBoolean(false);

    public EmbeddedPhoneScreenPane(Supplier<DeviceInfo> deviceSupplier,
                                   AdbClient adb, HdcClient hdc,
                                   DeviceTweaksService tweaks,
                                   Consumer<String> statusSink) {
        this.deviceSupplier = deviceSupplier;
        this.adb = adb;
        this.hdc = hdc;
        this.tweaks = tweaks;
        this.statusSink = statusSink;

        setSpacing(8);
        setMinWidth(0);
        getStyleClass().add("wb-card");

        // ---- 顶栏 ----
        titleLbl.getStyleClass().add("wb-card-title");
        statePill.getStyleClass().add("wb-pill-neutral");
        connectToggleBtn.getStyleClass().add("wb-btn-primary");
        connectToggleBtn.setGraphic(UiIcons.stroke(UiIcons.CAST, 12, "#ffffff"));
        connectToggleBtn.setMinWidth(Region.USE_PREF_SIZE);
        connectToggleBtn.setOnAction(e -> toggleConnect());

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox header = new HBox(7,
                UiIcons.badge(UiIcons.SMARTPHONE, 24, 13, "#38bdf8", "rgba(56,189,248,0.16)", 7),
                titleLbl, statePill, sp, connectToggleBtn);
        header.setAlignment(Pos.CENTER_LEFT);

        // ---- 画面展示舱 ----
        Label phTitle = new Label("实时画面未启动");
        phTitle.getStyleClass().add("wb-row-title");
        Label phSub = new Label("点击上方「连接画面」即可一边对话一边实时观看 AI 操作手机，遇验证码或登录时鼠标直接点击接管");
        phSub.getStyleClass().add("wb-hint");
        phSub.setWrapText(true);
        phSub.setMaxWidth(240);
        phSub.setAlignment(Pos.CENTER);
        phSub.setStyle("-fx-text-alignment: center;");

        Button bigStartBtn = new Button("连接实时画面");
        bigStartBtn.getStyleClass().add("wb-btn-soft");
        bigStartBtn.setGraphic(UiIcons.stroke(UiIcons.PLAY, 12, "#818cf8"));
        bigStartBtn.setOnAction(e -> connectNow());

        placeholderBox.getChildren().setAll(
                UiIcons.badge(UiIcons.SMARTPHONE, 46, 22, "#818cf8", "rgba(99,102,241,0.14)", 13),
                phTitle, phSub, bigStartBtn);
        placeholderBox.setAlignment(Pos.CENTER);

        screenWell.getChildren().setAll(placeholderBox);
        screenWell.setMinSize(0, 260);
        screenWell.setPrefSize(0, 420);
        screenWell.setStyle("-fx-background-color: #090c13; -fx-background-radius: 12; "
                + "-fx-border-color: #1c2436; -fx-border-radius: 12;");
        screenWell.setPadding(new Insets(10));
        VBox.setVgrow(screenWell, Priority.ALWAYS);

        // ---- 底部硬件快捷条 ----
        HBox keyBar = new HBox(6,
                miniKeyBtn("返回", UiIcons.BACK_ARROW, "#94a3b8", 4, 2),
                miniKeyBtn("主页", UiIcons.CIRCLE, "#60a5fa", 3, 1),
                miniKeyBtn("多任务", UiIcons.SQUARE, "#a78bfa", 187, 2078),
                miniKeyBtn("锁屏/唤醒", UiIcons.LOCK, "#fbbf24", 26, 18),
                miniActionBtn("截屏", UiIcons.CAMERA, "#34d399", this::captureNow));
        keyBar.setAlignment(Pos.CENTER);

        streamStatusLbl.getStyleClass().add("wb-mono-sub");
        streamStatusLbl.setMaxWidth(Double.MAX_VALUE);

        getChildren().addAll(header, screenWell, keyBar, streamStatusLbl);
    }

    public AiScreenFxOverlay fxOverlay() {
        return fxOverlay;
    }

    public int devicePhysW() {
        return devicePhysW;
    }

    public int devicePhysH() {
        return devicePhysH;
    }

    public void updateDevicePhysSize(int w, int h) {
        if (w > 0 && h > 0) {
            this.devicePhysW = w;
            this.devicePhysH = h;
        }
    }

    public boolean isConnected() {
        return session != null;
    }

    /** 零延迟抓取当前实时画面最新帧（供 AI 助手直接复用，未连接或设备不匹配时返回 null）。 */
    public java.awt.image.BufferedImage captureLiveFrame(DeviceInfo target) {
        FrameRenderer r = activeRenderer;
        if (target == null || r == null || session == null || !target.serial().equals(connectedSerial)) {
            return null;
        }
        return r.snapshotCurrentFrame();
    }

    public void onDeviceChanged(DeviceInfo next) {
        if (session != null && (next == null || !next.serial().equals(connectedSerial))) {
            disconnect();
        }
    }

    public void toggleConnect() {
        if (session != null || connecting.get()) {
            disconnect();
        } else {
            connectNow();
        }
    }

    public void connectNow() {
        DeviceInfo d = deviceSupplier.get();
        if (d == null) {
            setStreamStatus("请先在上方选择一台在线设备");
            return;
        }
        if (!connecting.compareAndSet(false, true)) return;
        disconnectInternal();

        FrameRenderer renderer = new FrameRenderer();
        ImageView view = renderer.getView();
        view.setPreserveRatio(true);
        view.setSmooth(true);
        Rectangle clip = new Rectangle();
        clip.setArcWidth(22);
        clip.setArcHeight(22);
        clip.widthProperty().bind(view.layoutBoundsProperty().map(b -> b.getWidth()));
        clip.heightProperty().bind(view.layoutBoundsProperty().map(b -> b.getHeight()));
        view.setClip(clip);
        DropShadow shadow = new DropShadow();
        shadow.setRadius(14);
        shadow.setOffsetY(4);
        shadow.setColor(Color.rgb(0, 0, 0, 0.45));
        view.setEffect(shadow);

        view.fitWidthProperty().bind(screenWell.widthProperty().subtract(20));
        view.fitHeightProperty().bind(screenWell.heightProperty().subtract(20));

        fxOverlay.widthProperty().bind(view.layoutBoundsProperty().map(b -> Math.max(1.0, b.getWidth())));
        fxOverlay.heightProperty().bind(view.layoutBoundsProperty().map(b -> Math.max(1.0, b.getHeight())));
        StackPane screenStack = new StackPane(view, fxOverlay);
        screenStack.setAlignment(Pos.CENTER);

        Platform.runLater(() -> {
            screenWell.getChildren().setAll(screenStack);
            statePill.setText("连接中…");
            statePill.getStyleClass().setAll("wb-pill-mdns");
            connectToggleBtn.setText("断开画面");
            connectToggleBtn.getStyleClass().setAll("wb-btn-danger");
            setStreamStatus("正在建立 " + d.displayName() + " 实时视频流…");
        });

        Thread t = new Thread(() -> {
            RemoteMirrorSession s = null;
            try {
                VideoConfig cfg = VideoConfig.defaults().withBitRate(12).withFps(60);
                if (d.isAndroid()) {
                    if (adb == null) throw new IllegalStateException("ADB 不可用");
                    AndroidMirrorSession as = new AndroidMirrorSession(
                            d.serial(), adb, cfg, false, 1.0f, this::setStreamStatus, renderer, null, null);
                    s = as;
                } else {
                    s = new MirrorSession(d.serial(), cfg, this::setStreamStatus, renderer);
                }
                s.setAutoReconnectPolicy(() -> false);
                s.start();
                if (!connecting.get()) {
                    s.close();
                    return;
                }
                session = s;
                activeRenderer = renderer;
                connectedSerial = d.serial();
                RemoteMirrorSession finalSession = s;
                Platform.runLater(() -> {
                    InputForwarder forwarder = new InputForwarder(
                            finalSession.controller(), finalSession.mapper(),
                            () -> view.getLayoutBounds().getWidth(),
                            () -> view.getLayoutBounds().getHeight(),
                            finalSession.controlExecutor());
                    forwarder.attach(view);
                    forwarder.setActivityHook(finalSession::noteInputActivity);
                    view.imageProperty().addListener((o, ov, img) -> {
                        if (img != null && img.getWidth() > 0 && img.getHeight() > 0) {
                            devicePhysW = (int) img.getWidth();
                            devicePhysH = (int) img.getHeight();
                        }
                    });
                    statePill.setText("LIVE · 可控");
                    statePill.getStyleClass().setAll("wb-pill-live");
                    setStreamStatus("实时画面已就绪 · 鼠标点击/拖动即可直接操控手机");
                });
            } catch (Exception ex) {
                log.warn("Embedded mirror start failed: {}", ex.toString());
                if (s != null) {
                    try { s.close(); } catch (Exception ignored) {}
                }
                Platform.runLater(() -> {
                    disconnectUi("连接失败：" + ex.getMessage() + "（若已开独立投屏窗请先关闭再试）");
                });
            } finally {
                connecting.set(false);
            }
        }, "ai-embedded-mirror-" + d.serial());
        t.setDaemon(true);
        t.start();
    }

    public void disconnect() {
        connecting.set(false);
        disconnectInternal();
        Platform.runLater(() -> disconnectUi("实时画面已断开 · 随时可点击「连接画面」恢复"));
    }

    private void disconnectInternal() {
        RemoteMirrorSession s = session;
        session = null;
        activeRenderer = null;
        connectedSerial = null;
        if (s != null) {
            Thread closer = new Thread(() -> {
                try { s.close(); } catch (Exception ignored) {}
            }, "ai-embedded-mirror-close");
            closer.setDaemon(true);
            closer.start();
        }
    }

    private void disconnectUi(String msg) {
        fxOverlay.stopAll();
        screenWell.getChildren().setAll(placeholderBox);
        statePill.setText("未连接");
        statePill.getStyleClass().setAll("wb-pill-neutral");
        connectToggleBtn.setText("连接画面");
        connectToggleBtn.getStyleClass().setAll("wb-btn-primary");
        connectToggleBtn.setGraphic(UiIcons.stroke(UiIcons.CAST, 12, "#ffffff"));
        setStreamStatus(msg);
    }

    private void setStreamStatus(String msg) {
        if (Platform.isFxApplicationThread()) {
            streamStatusLbl.setText(msg);
        } else {
            Platform.runLater(() -> streamStatusLbl.setText(msg));
        }
    }

    private Button miniKeyBtn(String tip, String svg, String color, int androidKey, int harmonyKey) {
        return miniActionBtn(tip, svg, color, () -> {
            DeviceInfo d = deviceSupplier.get();
            if (d == null) return;
            Thread t = new Thread(() -> {
                DeviceTweaksService.ActionResult r = tweaks.sendKeyEvent(d, adb, hdc, androidKey, harmonyKey, false);
                Platform.runLater(() -> setStreamStatus(r.message()));
            }, "ai-embed-key");
            t.setDaemon(true);
            t.start();
        });
    }

    private Button miniActionBtn(String tip, String svg, String color, Runnable action) {
        Button b = new Button();
        b.getStyleClass().add("wb-hw-btn");
        b.setGraphic(UiIcons.stroke(svg, 13.5, color));
        b.setTooltip(new Tooltip(tip));
        b.setStyle("-fx-padding: 6 11 6 11;");
        HBox.setHgrow(b, Priority.ALWAYS);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> action.run());
        return b;
    }

    private void captureNow() {
        DeviceInfo d = deviceSupplier.get();
        if (d == null) return;
        setStreamStatus("正在截屏保存到 Mac…");
        Thread t = new Thread(() -> {
            DeviceTweaksService.ActionResult r = tweaks.captureScreenshotToMac(d, adb, hdc);
            Platform.runLater(() -> {
                setStreamStatus(r.message());
                if (statusSink != null) statusSink.accept(r.message());
            });
        }, "ai-embed-cap");
        t.setDaemon(true);
        t.start();
    }
}
