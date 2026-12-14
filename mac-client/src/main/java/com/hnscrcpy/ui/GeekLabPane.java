package com.hnscrcpy.ui;

import com.hnscrcpy.android.AndroidAppMetadataCache;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.lab.DeviceTweaksService;
import com.hnscrcpy.lab.LabOperationLog;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseButton;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import javafx.util.StringConverter;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * UniLink Studio 玩机实验室 2.0 — 顶部单行极简图标胶囊栏 + Bento 卡片网格工作台。
 * 涵盖 8 大模块：概览 / 应用 / 显示 / 界面 / 电池 / 调校 / 脚本 / 终端（双主题自适应 · Android & 鸿蒙兼容）。
 */
public final class GeekLabPane extends VBox {

    private enum Tab {
        OVERVIEW, APPS, DISPLAY, SYSTEM_UI, BATTERY, TUNING, SCRIPT, CONSOLE
    }

    private enum AppFilter {
        ALL, USER, SYSTEM, DISABLED
    }

    private static final String[] AVATAR_COLORS = {
            "#4f46e5", "#059669", "#7c3aed", "#d97706", "#db2777", "#0891b2", "#2563eb"
    };

    private final DeviceTweaksService tweaks;
    private final AdbClient adb;
    private final HdcClient hdc;

    private final ComboBox<DeviceInfo> deviceCombo = new ComboBox<>();
    private final Label statusBanner = new Label("已就绪 · 选择顶部任意模块即可对当前无线设备进行免 ROOT 深度管控");
    private final Map<Tab, Button> tabButtons = new LinkedHashMap<>();
    private final Map<Tab, Node> tabContents = new LinkedHashMap<>();
    private final StackPane tabStack = new StackPane();
    private Tab activeTab = Tab.OVERVIEW;

    // ---- 1. 概览 ----
    private final Label ovModelLbl = new Label("尚未连接设备");
    private final Label ovOsPill = new Label("等待接入");
    private final Label ovBoardVal = new Label("—");
    private String rawBoardId = "—";
    private boolean boardIdHidden = true;
    private final Label ovBrandVal = new Label("—");
    private final Label ovCodeVal = new Label("—");
    private final Label ovAbiVal = new Label("—");
    private final Label ovStorageVal = new Label("—");
    private final Label ovDisplayVal = new Label("—");
    private final Label ovUptimeVal = new Label("—");
    private final Label ovKernelVal = new Label("—");
    private final Label ovFpVal = new Label("—");
    private final Label ovFocusTileSub = new Label("点击读取当前前台包名");
    private final Label ovDisplayTileSub = new Label("分辨率与 DPI / dp 调节");

    // ---- 2. 应用管家 (Master-Detail) ----
    private final Label focusPkgLbl = new Label("—");
    private final Label focusActLbl = new Label("—");
    private final CheckBox autoFillFocusCheck = new CheckBox("自动填入目标包名");
    private final TextField appSearchField = new TextField();
    private final Map<AppFilter, Button> filterBtns = new LinkedHashMap<>();
    private AppFilter activeFilter = AppFilter.ALL;
    private final ListView<DeviceTweaksService.ManagedApp> appListView = new ListView<>();
    private List<DeviceTweaksService.ManagedApp> allManagedApps = List.of();
    private final StackPane inspectorAvatar = new StackPane();
    private final Label inspectorName = new Label("选择左侧应用或手动输入包名");
    private final Label inspectorState = new Label("未选中");
    private final TextField targetPkgField = new TextField();
    private DeviceTweaksService.ManagedApp selectedApp;

    // ---- 3. 显示控制 ----
    private final Label resInfoLbl = new Label("分辨率：—");
    private final Label dpiInfoLbl = new Label("显示密度：— · 最小宽度：—");
    private final TextField resWField = new TextField();
    private final TextField resHField = new TextField();
    private final ComboBox<String> densityUnitCombo = new ComboBox<>();
    private final TextField densityValField = new TextField();
    private DeviceTweaksService.DisplayMetrics lastMetrics;

    // ---- 4. 系统界面 ----
    private final Map<String, CheckBox> statusIconChecks = new LinkedHashMap<>();
    private final ComboBox<String> quickTileCombo = new ComboBox<>();
    private final ComboBox<String> statusPadCombo = new ComboBox<>();
    private final TextField immersiveScopeField = new TextField();

    // ---- 5. 电池管理 ----
    private final LabBatteryPane batteryPane;

    // ---- 6. 无级调节 ----
    private final Slider fontSlider = new Slider(0.2, 4.0, 1.0);
    private final Label fontValLbl = new Label("1.00x");
    private final Slider winAnimSlider = new Slider(0.0, 4.0, 1.0);
    private final Label winAnimValLbl = new Label("1.00x");
    private final Slider transAnimSlider = new Slider(0.0, 4.0, 1.0);
    private final Label transAnimValLbl = new Label("1.00x");
    private final Slider progAnimSlider = new Slider(0.0, 4.0, 1.0);
    private final Label progAnimValLbl = new Label("1.00x");
    private final Label timeoutCurLbl = new Label("当前：—");
    private final TextField timeoutField = new TextField();
    private boolean syncingSliders = false;

    // ---- 7 & 8. 脚本 & 终端 ----
    private final LabScriptPane scriptPane;
    private final ConsoleLogPane consoleLogPane;

    public GeekLabPane(DeviceTweaksService tweaks, AdbClient adb, HdcClient hdc) {
        this.tweaks = tweaks;
        this.adb = adb;
        this.hdc = hdc;
        this.batteryPane = new LabBatteryPane(deviceCombo::getValue, tweaks, adb, hdc, this::setStatus);
        this.scriptPane = new LabScriptPane(deviceCombo::getValue, adb, hdc, this::setStatus);
        this.consoleLogPane = new ConsoleLogPane(deviceCombo::getValue, adb, hdc);

        setSpacing(10);
        setPadding(new Insets(18, 24, 16, 24));

        // ---- 顶部单行标题 + 设备选择器 ----
        Label title = new Label("玩机实验室");
        title.getStyleClass().add("wb-page-title");
        Label sub = new Label("免 ROOT 深度调校 · 应用管家 · 显示与沉浸 · 电池诊断 · 脚本");
        sub.getStyleClass().add("wb-page-sub");
        sub.setMinWidth(0);
        VBox titleBox = new VBox(2, title, sub);
        titleBox.setMinWidth(0);
        HBox.setHgrow(titleBox, Priority.ALWAYS);

        deviceCombo.setPromptText("选择目标设备");
        deviceCombo.setMinWidth(150);
        deviceCombo.setPrefWidth(215);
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
        deviceCombo.setOnAction(e -> onDeviceChanged());

        HBox headerRow = new HBox(12, titleBox, deviceCombo);
        headerRow.setAlignment(Pos.CENTER_LEFT);
        headerRow.setMinWidth(0);

        // ---- 顶部单行 8 枚极简图标胶囊栏（响应式防遮挡） ----
        javafx.scene.layout.FlowPane navBar = new javafx.scene.layout.FlowPane(4, 4,
                makeTabBtn(Tab.OVERVIEW, "概览", UiIcons.LAYOUT_GRID, "#818cf8"),
                makeTabBtn(Tab.APPS, "应用", UiIcons.PACKAGE, "#60a5fa"),
                makeTabBtn(Tab.DISPLAY, "显示", UiIcons.MONITOR, "#38bdf8"),
                makeTabBtn(Tab.SYSTEM_UI, "界面", UiIcons.SPARKLES, "#a78bfa"),
                makeTabBtn(Tab.BATTERY, "电池", UiIcons.BATTERY, "#34d399"),
                makeTabBtn(Tab.TUNING, "调校", UiIcons.SLIDERS, "#fbbf24"),
                makeTabBtn(Tab.SCRIPT, "脚本", UiIcons.CODE, "#f472b6"),
                makeTabBtn(Tab.CONSOLE, "终端", UiIcons.TERMINAL, "#2dd4bf"));
        navBar.getStyleClass().add("wb-lab-nav");
        navBar.setAlignment(Pos.CENTER_LEFT);
        navBar.setMinWidth(0);

        statusBanner.getStyleClass().add("wb-status-banner");
        statusBanner.setMaxWidth(Double.MAX_VALUE);

        tabContents.put(Tab.OVERVIEW, buildOverviewTab());
        tabContents.put(Tab.APPS, buildAppsTab());
        tabContents.put(Tab.DISPLAY, buildDisplayTab());
        tabContents.put(Tab.SYSTEM_UI, buildSystemUiTab());
        tabContents.put(Tab.BATTERY, batteryPane);
        tabContents.put(Tab.TUNING, buildTuningTab());
        tabContents.put(Tab.SCRIPT, scriptPane);
        tabContents.put(Tab.CONSOLE, consoleLogPane);
        VBox.setVgrow(tabStack, Priority.ALWAYS);

        getChildren().addAll(headerRow, navBar, statusBanner, tabStack);
        switchTab(Tab.OVERVIEW);
    }

    private Button makeTabBtn(Tab tab, String text, String iconSvg, String iconHex) {
        Button b = new Button(text);
        b.getStyleClass().add("wb-lab-tab");
        b.setGraphic(UiIcons.stroke(iconSvg, 12.5, iconHex));
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setPrefWidth(92);
        b.setOnAction(e -> switchTab(tab));
        tabButtons.put(tab, b);
        return b;
    }

    private void switchTab(Tab target) {
        if (activeTab == Tab.CONSOLE && target != Tab.CONSOLE) {
            consoleLogPane.stopLogStream();
        }
        if (activeTab == Tab.BATTERY && target != Tab.BATTERY) {
            batteryPane.stopRecording();
        }
        this.activeTab = target;
        for (var e : tabButtons.entrySet()) {
            e.getValue().getStyleClass().remove("wb-lab-tab-active");
            if (e.getKey() == target) {
                e.getValue().getStyleClass().add("wb-lab-tab-active");
            }
        }
        tabStack.getChildren().setAll(tabContents.get(target));
        refreshActiveTabData();
    }

    public void onPageHidden() {
        consoleLogPane.stopLogStream();
        batteryPane.stopRecording();
        scriptPane.stopScript();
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
            allManagedApps = List.of();
            renderManagedAppList();
        }
        consoleLogPane.refreshDevicePlatform();
    }

    private void onDeviceChanged() {
        allManagedApps = List.of();
        consoleLogPane.refreshDevicePlatform();
        refreshActiveTabData();
    }

    private void refreshActiveTabData() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null) return;
        switch (activeTab) {
            case OVERVIEW -> refreshOverview();
            case APPS -> {
                if (allManagedApps.isEmpty()) reloadManagedApps();
                refreshFocusedApp(false);
            }
            case DISPLAY -> refreshDisplayMetrics();
            case BATTERY -> batteryPane.refreshNow();
            case TUNING -> refreshTuningState();
            case CONSOLE -> consoleLogPane.refreshDevicePlatform();
            default -> { }
        }
    }

    // ==================== 1. 概览（Bento 仪表盘） ====================

    private Node buildOverviewTab() {
        // 顶部 66% / 34% Bento
        GridPane heroGrid = twoColGrid(66, 34);

        // 左卡：设备名片
        ovModelLbl.setStyle("-fx-font-size: 17px; -fx-font-weight: 800;");
        ovModelLbl.getStyleClass().add("wb-row-title");
        ovOsPill.getStyleClass().add("wb-pill-android");

        Button eyeBtn = new Button();
        eyeBtn.getStyleClass().add("wb-btn-secondary");
        eyeBtn.setStyle("-fx-padding: 3 7 3 7;");
        eyeBtn.setGraphic(UiIcons.stroke(UiIcons.EYE, 12, "#94a3b8"));
        eyeBtn.setTooltip(new Tooltip("显示 / 隐藏主板序列号"));
        eyeBtn.setOnAction(e -> {
            boardIdHidden = !boardIdHidden;
            eyeBtn.setGraphic(UiIcons.stroke(boardIdHidden ? UiIcons.EYE : UiIcons.EYE_OFF, 12, "#94a3b8"));
            updateBoardIdText();
        });

        Label boardCap = new Label("主板 ID:");
        boardCap.getStyleClass().add("wb-hint");
        ovBoardVal.getStyleClass().add("wb-mono-sub");
        HBox boardRow = new HBox(6, boardCap, ovBoardVal, eyeBtn);
        boardRow.setAlignment(Pos.CENTER_LEFT);

        Button refreshOvBtn = new Button("刷新");
        refreshOvBtn.getStyleClass().add("wb-btn-secondary");
        refreshOvBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshOvBtn.setMinWidth(Region.USE_PREF_SIZE);
        refreshOvBtn.setOnAction(e -> refreshOverview());

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        VBox titleCol = new VBox(4, new HBox(8, ovModelLbl, ovOsPill), boardRow);
        HBox heroTop = new HBox(12,
                UiIcons.badge(UiIcons.SMARTPHONE, 42, 20, "#818cf8", "rgba(99,102,241,0.16)", 12),
                titleCol, sp, refreshOvBtn);
        heroTop.setAlignment(Pos.CENTER_LEFT);

        GridPane kvGrid = new GridPane();
        kvGrid.setHgap(8);
        kvGrid.setVgap(8);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(33.33);
            c.setHgrow(Priority.ALWAYS);
            kvGrid.getColumnConstraints().add(c);
        }
        kvGrid.add(kvTile("品牌", ovBrandVal), 0, 0);
        kvGrid.add(kvTile("机型代号", ovCodeVal), 1, 0);
        kvGrid.add(kvTile("CPU 架构", ovAbiVal), 2, 0);
        kvGrid.add(kvTile("存储占用", ovStorageVal), 0, 1);
        kvGrid.add(kvTile("显示参数", ovDisplayVal), 1, 1);
        kvGrid.add(kvTile("已开机时长", ovUptimeVal), 2, 1);

        ovKernelVal.getStyleClass().add("wb-mono-sub");
        ovFpVal.getStyleClass().add("wb-mono-sub");
        VBox footInfo = new VBox(3,
                new HBox(6, tinyLabel("内核"), ovKernelVal),
                new HBox(6, tinyLabel("编译"), ovFpVal));

        VBox deviceCard = new VBox(12, heroTop, kvGrid, footInfo);
        deviceCard.getStyleClass().add("wb-card");
        deviceCard.setMinWidth(0);

        // 右卡：2x3 快捷电源矩阵
        Label pwrTitle = new Label("快捷电源与引导");
        pwrTitle.getStyleClass().add("wb-card-title");
        HBox pwrHead = new HBox(8,
                UiIcons.badge(UiIcons.POWER, 26, 14, "#fbbf24", "rgba(245,158,11,0.16)", 8),
                pwrTitle);
        pwrHead.setAlignment(Pos.CENTER_LEFT);

        GridPane pwrGrid = twoColGrid(50, 50);
        pwrGrid.setVgap(8);
        pwrGrid.add(powerBtn("重启设备", UiIcons.REFRESH, "#e2e8f0", "wb-hw-btn", DeviceTweaksService.RebootMode.REBOOT, false), 0, 0);
        pwrGrid.add(powerBtn("关机", UiIcons.POWER, "#fca5a5", "wb-hw-btn-danger", DeviceTweaksService.RebootMode.POWEROFF, true), 1, 0);
        pwrGrid.add(powerBtn("Recovery", UiIcons.SHIELD, "#fcd34d", "wb-hw-btn-warn", DeviceTweaksService.RebootMode.RECOVERY, true), 0, 1);
        pwrGrid.add(powerBtn("Fastboot", UiIcons.ZAP, "#fcd34d", "wb-hw-btn-warn", DeviceTweaksService.RebootMode.BOOTLOADER, true), 1, 1);
        pwrGrid.add(powerBtn("Fastbootd", UiIcons.ZAP, "#fcd34d", "wb-hw-btn-warn", DeviceTweaksService.RebootMode.FASTBOOTD, true), 0, 2);
        pwrGrid.add(powerBtn("EDL (9008)", UiIcons.ALERT, "#fca5a5", "wb-hw-btn-danger", DeviceTweaksService.RebootMode.EDL, true), 1, 2);

        Label pwrTip = new Label("引导模式仅发送标准重启指令；关机/刷机引导点击前会二次弹窗确认防误触。");
        pwrTip.getStyleClass().add("wb-hint");
        pwrTip.setWrapText(true);

        VBox powerCard = new VBox(11, pwrHead, pwrGrid, pwrTip);
        powerCard.getStyleClass().add("wb-card");
        powerCard.setMinWidth(0);

        heroGrid.add(deviceCard, 0, 0);
        heroGrid.add(powerCard, 1, 0);

        // 下排 4 列 Bento 快捷入口
        GridPane quickGrid = new GridPane();
        quickGrid.setHgap(10);
        for (int i = 0; i < 4; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(25);
            c.setHgrow(Priority.ALWAYS);
            quickGrid.getColumnConstraints().add(c);
        }
        quickGrid.add(bentoActionTile("前台应用雷达", ovFocusTileSub, UiIcons.PACKAGE, "#60a5fa",
                "rgba(59,130,246,0.16)", () -> { switchTab(Tab.APPS); refreshFocusedApp(true); }), 0, 0);
        quickGrid.add(bentoActionTile("显示与 DPI", ovDisplayTileSub, UiIcons.MONITOR, "#38bdf8",
                "rgba(56,189,248,0.16)", () -> switchTab(Tab.DISPLAY)), 1, 0);
        quickGrid.add(bentoActionTile("一键截屏存 Mac", new Label("直存 Downloads/UniLink"), UiIcons.CAMERA, "#34d399",
                "rgba(16,185,129,0.16)", this::captureScreenshot), 2, 0);
        quickGrid.add(bentoActionTile("去除 Wi-Fi ×/!", new Label("切换国内连通性检测地址"), UiIcons.WIFI, "#a78bfa",
                "rgba(139,92,246,0.16)", () -> runAndroidTweak(d -> tweaks.fixWifiCaptivePortal(adb, d.serial()))), 3, 0);

        VBox content = new VBox(12, heroGrid, quickGrid);
        content.setPadding(new Insets(0, 2, 12, 0));
        ScrollPane spane = new ScrollPane(content);
        spane.setFitToWidth(true);
        spane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        spane.getStyleClass().add("wb-scroll");
        return spane;
    }

    private void refreshOverview() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null) return;
        ovModelLbl.setText(d.displayName());
        ovOsPill.setText(d.platform().label());
        ovOsPill.getStyleClass().setAll(d.isAndroid() ? "wb-pill-android" : "wb-pill-harmony");
        Thread t = new Thread(() -> {
            DeviceTweaksService.DeviceProfile p = tweaks.queryDeviceProfile(d, adb, hdc);
            DeviceTweaksService.FocusedApp focus = tweaks.queryFocusedApp(d, adb, hdc);
            Platform.runLater(() -> {
                ovModelLbl.setText(!"—".equals(p.model()) ? p.model() : d.displayName());
                ovOsPill.setText(p.osVersion());
                rawBoardId = p.boardId();
                updateBoardIdText();
                ovBrandVal.setText(p.brand());
                ovCodeVal.setText(p.codename());
                ovAbiVal.setText(p.cpuAbi());
                ovStorageVal.setText(p.storageInfo());
                ovDisplayVal.setText(p.displayInfo());
                ovUptimeVal.setText(p.uptime());
                ovKernelVal.setText(p.kernelVersion());
                ovFpVal.setText(p.fingerprint());
                ovDisplayTileSub.setText(!"—".equals(p.displayInfo()) ? p.displayInfo() : "分辨率与 DPI / dp 调节");
                ovFocusTileSub.setText(focus.valid() ? focus.packageName() : "点击读取当前前台应用");
            });
        }, "lab-overview-load");
        t.setDaemon(true);
        t.start();
    }

    private void updateBoardIdText() {
        if ("—".equals(rawBoardId) || rawBoardId.isBlank()) {
            ovBoardVal.setText("—");
        } else if (boardIdHidden) {
            int len = rawBoardId.length();
            ovBoardVal.setText(len > 4 ? rawBoardId.substring(0, 2) + "••••••" + rawBoardId.substring(len - 2) : "••••••");
        } else {
            ovBoardVal.setText(rawBoardId);
        }
    }

    private Button powerBtn(String text, String svg, String iconColor, String styleClass,
                            DeviceTweaksService.RebootMode mode, boolean confirm) {
        Button b = new Button(text);
        b.getStyleClass().add(styleClass);
        b.setGraphic(UiIcons.stroke(svg, 13, iconColor));
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> {
            DeviceInfo d = deviceCombo.getValue();
            if (d == null) {
                setStatus("请先选择在线设备");
                return;
            }
            if (confirm) {
                Alert a = new Alert(Alert.AlertType.CONFIRMATION);
                a.setTitle("确认电源操作");
                a.setHeaderText("确认执行「" + mode.label + "」？");
                a.setContentText("目标设备：" + d.displayName() + "（" + d.serial() + "）");
                if (a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
            }
            setStatus("正在发送「" + mode.label + "」…");
            Thread t = new Thread(() -> {
                DeviceTweaksService.ActionResult r = tweaks.rebootDevice(d, adb, hdc, mode);
                Platform.runLater(() -> setStatus(r.message()));
            }, "lab-reboot");
            t.setDaemon(true);
            t.start();
        });
        return b;
    }

    // ==================== 2. 超级应用管家（Master-Detail 60/40） ====================

    private Node buildAppsTab() {
        // 顶部前台雷达 + 安装/GMS/历史工具条
        autoFillFocusCheck.setSelected(true);
        focusPkgLbl.getStyleClass().add("wb-mono-sub");
        focusActLbl.getStyleClass().add("wb-hint");

        Button readFocusBtn = new Button("捕获前台");
        readFocusBtn.getStyleClass().add("wb-btn-soft");
        readFocusBtn.setGraphic(UiIcons.stroke(UiIcons.EYE, 12, "#818cf8"));
        readFocusBtn.setMinWidth(Region.USE_PREF_SIZE);
        readFocusBtn.setOnAction(e -> refreshFocusedApp(true));

        Button installBtn = new Button("安装 APK / 拆分包 / HAP");
        installBtn.getStyleClass().add("wb-btn-primary");
        installBtn.setGraphic(UiIcons.stroke(UiIcons.UPLOAD, 12, "#ffffff"));
        installBtn.setMinWidth(Region.USE_PREF_SIZE);
        installBtn.setOnAction(e -> pickAndInstallPackages());

        Button gmsBtn = new Button("Google 套件");
        gmsBtn.getStyleClass().add("wb-btn-secondary");
        gmsBtn.setGraphic(UiIcons.stroke(UiIcons.GLOBE, 12, "#60a5fa"));
        gmsBtn.setMinWidth(Region.USE_PREF_SIZE);
        gmsBtn.setOnAction(e -> openGmsDialog());

        Button historyBtn = new Button("操作记录");
        historyBtn.getStyleClass().add("wb-btn-secondary");
        historyBtn.setGraphic(UiIcons.stroke(UiIcons.HISTORY, 12, "#94a3b8"));
        historyBtn.setMinWidth(Region.USE_PREF_SIZE);
        historyBtn.setOnAction(e -> openHistoryDialog());

        Region radarSp = new Region();
        HBox.setHgrow(radarSp, Priority.ALWAYS);
        VBox focusText = new VBox(1, new HBox(6, tinyLabel("当前前台"), focusPkgLbl), focusActLbl);
        HBox radarBar = new HBox(8, readFocusBtn, focusText, autoFillFocusCheck, radarSp, installBtn, gmsBtn, historyBtn);
        radarBar.setAlignment(Pos.CENTER_LEFT);
        radarBar.getStyleClass().add("wb-card");
        radarBar.setPadding(new Insets(9, 12, 9, 12));

        // 下方 60% / 40% Master-Detail
        GridPane mdGrid = twoColGrid(58, 42);
        VBox.setVgrow(mdGrid, Priority.ALWAYS);

        // 左列：搜索 + 过滤胶囊 + 列表（支持拖拽装包）
        appSearchField.setPromptText("搜索应用名或包名（可拖入单个/多个 .apk 或 .hap 直接安装）…");
        appSearchField.getStyleClass().add("wb-input");
        HBox.setHgrow(appSearchField, Priority.ALWAYS);
        appSearchField.textProperty().addListener((o, ov, nv) -> renderManagedAppList());

        Button refreshAppsBtn = new Button("刷新");
        refreshAppsBtn.getStyleClass().add("wb-btn-secondary");
        refreshAppsBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshAppsBtn.setMinWidth(Region.USE_PREF_SIZE);
        refreshAppsBtn.setOnAction(e -> reloadManagedApps());

        HBox filterBar = new HBox(4,
                filterPill(AppFilter.ALL, "全部"),
                filterPill(AppFilter.USER, "第三方"),
                filterPill(AppFilter.SYSTEM, "系统应用"),
                filterPill(AppFilter.DISABLED, "已冻结"));
        filterBar.getStyleClass().add("wb-seg-bar");
        selectFilter(AppFilter.USER);

        appListView.setCellFactory(lv -> new ManagedAppCell());
        appListView.setStyle("-fx-background-color: transparent;");
        appListView.getSelectionModel().selectedItemProperty().addListener((o, ov, nv) -> {
            if (nv != null) selectInspectorApp(nv);
        });
        VBox.setVgrow(appListView, Priority.ALWAYS);

        VBox listCard = new VBox(8,
                new HBox(8, appSearchField, refreshAppsBtn),
                filterBar,
                appListView);
        listCard.getStyleClass().add("wb-card");
        listCard.setMinWidth(0);
        enablePackageDrop(listCard);

        // 右列：固定操作台（大图标 + 可手动编辑包名 + 2x5 动作宫格）
        inspectorAvatar.setMinSize(40, 40);
        inspectorAvatar.setPrefSize(40, 40);
        inspectorAvatar.setMaxSize(40, 40);
        inspectorAvatar.getChildren().setAll(UiIcons.badge(UiIcons.PACKAGE, 40, 19, "#60a5fa", "rgba(59,130,246,0.16)", 11));

        inspectorName.getStyleClass().add("wb-card-title");
        inspectorState.getStyleClass().add("wb-pill-neutral");
        HBox inspHead = new HBox(10, inspectorAvatar, new VBox(3, inspectorName, inspectorState));
        inspHead.setAlignment(Pos.CENTER_LEFT);

        targetPkgField.setPromptText("目标软件包名（选左侧应用或直接输入）");
        targetPkgField.getStyleClass().add("wb-input");

        GridPane actGrid = twoColGrid(50, 50);
        actGrid.setVgap(7);
        actGrid.add(appActBtn("启动应用", "wb-hw-btn", this::actLaunchApp), 0, 0);
        actGrid.add(appActBtn("强行停止", "wb-hw-btn", this::actForceStop), 1, 0);
        actGrid.add(appActBtn("禁用 / 冻结", "wb-hw-btn-warn", () -> actFreeze(true)), 0, 1);
        actGrid.add(appActBtn("启用 / 解冻", "wb-hw-btn", () -> actFreeze(false)), 1, 1);
        actGrid.add(appActBtn("提取安装包", "wb-hw-btn", this::actExtractApk), 0, 2);
        actGrid.add(appActBtn("软件详情", "wb-hw-btn", this::actShowAppInfo), 1, 2);
        actGrid.add(appActBtn("限制后台", "wb-hw-btn", () -> actBgRestrict(true)), 0, 3);
        actGrid.add(appActBtn("允许后台", "wb-hw-btn", () -> actBgRestrict(false)), 1, 3);
        actGrid.add(appActBtn("清除数据", "wb-hw-btn-warn", this::actClearData), 0, 4);
        actGrid.add(appActBtn("恢复系统应用", "wb-hw-btn", this::actRestoreSys), 1, 4);
        actGrid.add(appActBtn("卸载应用", "wb-hw-btn-danger", () -> actUninstall(false)), 0, 5);
        actGrid.add(appActBtn("保留数据卸载", "wb-hw-btn-danger", () -> actUninstall(true)), 1, 5);

        Label shieldNote = new Label("内置核心系统防变砖护盾，误点系统关键组件会自动拦截保护。");
        shieldNote.getStyleClass().add("wb-hint");
        shieldNote.setWrapText(true);

        VBox inspectorCard = new VBox(10, inspHead, new VBox(4, tinyLabel("目标包名"), targetPkgField), actGrid, shieldNote);
        inspectorCard.getStyleClass().add("wb-card");
        inspectorCard.setMinWidth(0);

        mdGrid.add(listCard, 0, 0);
        mdGrid.add(inspectorCard, 1, 0);
        GridPane.setVgrow(listCard, Priority.ALWAYS);
        GridPane.setVgrow(inspectorCard, Priority.ALWAYS);

        return new VBox(10, radarBar, mdGrid);
    }

    private Button filterPill(AppFilter filter, String label) {
        Button b = new Button(label);
        b.getStyleClass().add("wb-seg-btn");
        b.setStyle("-fx-padding: 4 10 4 10; -fx-font-size: 11.5px;");
        b.setOnAction(e -> selectFilter(filter));
        filterBtns.put(filter, b);
        return b;
    }

    private void selectFilter(AppFilter filter) {
        this.activeFilter = filter;
        for (var e : filterBtns.entrySet()) {
            e.getValue().getStyleClass().remove("wb-seg-btn-active");
            if (e.getKey() == filter) e.getValue().getStyleClass().add("wb-seg-btn-active");
        }
        renderManagedAppList();
    }

    private void selectInspectorApp(DeviceTweaksService.ManagedApp app) {
        this.selectedApp = app;
        inspectorName.setText(app.label());
        targetPkgField.setText(app.packageName());
        inspectorState.setText(app.disabled() ? "已冻结" : (app.systemApp() ? "系统应用" : "第三方应用"));
        inspectorState.getStyleClass().setAll(app.disabled() ? "wb-pill-danger" : (app.systemApp() ? "wb-pill-neutral" : "wb-pill-android"));
        inspectorAvatar.getChildren().setAll(buildAppIconNode(app, 40));
    }

    private void refreshFocusedApp(boolean notify) {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null) return;
        Thread t = new Thread(() -> {
            DeviceTweaksService.FocusedApp f = tweaks.queryFocusedApp(d, adb, hdc);
            Platform.runLater(() -> {
                if (f.valid()) {
                    focusPkgLbl.setText(f.packageName());
                    focusActLbl.setText(f.activity());
                    ovFocusTileSub.setText(f.packageName());
                    if (autoFillFocusCheck.isSelected()) {
                        targetPkgField.setText(f.packageName());
                        inspectorName.setText(AndroidAppMetadataCache.getCachedLabel(f.packageName()) != null
                                ? AndroidAppMetadataCache.getCachedLabel(f.packageName()) : f.packageName());
                        inspectorState.setText("当前前台");
                        inspectorState.getStyleClass().setAll("wb-pill-live");
                    }
                    if (notify) setStatus("已捕获前台应用：" + f.packageName());
                } else if (notify) {
                    setStatus("未检测到前台应用窗口（请点亮手机屏幕）");
                }
            });
        }, "lab-focus-app");
        t.setDaemon(true);
        t.start();
    }

    private void reloadManagedApps() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null) {
            setStatus("请先选择一台在线设备");
            return;
        }
        setStatus("正在读取 " + d.displayName() + " 应用列表…");
        Thread t = new Thread(() -> {
            List<DeviceTweaksService.ManagedApp> apps = d.isAndroid()
                    ? tweaks.listAndroidApps(adb, d.serial())
                    : tweaks.listHarmonyApps(hdc, d.serial());
            Platform.runLater(() -> {
                allManagedApps = apps;
                renderManagedAppList();
                setStatus("已加载 " + apps.size() + " 个应用 · 选中任意应用即可在右侧面板快捷管控");
            });
            if (d.isAndroid()) {
                List<String> pkgs = apps.stream().map(DeviceTweaksService.ManagedApp::packageName).toList();
                AndroidAppMetadataCache.ensureMetadata(adb, d.serial(), pkgs);
                Platform.runLater(appListView::refresh);
            }
        }, "lab-list-apps");
        t.setDaemon(true);
        t.start();
    }

    private void renderManagedAppList() {
        String kw = appSearchField.getText() == null ? "" : appSearchField.getText().trim().toLowerCase();
        List<DeviceTweaksService.ManagedApp> filtered = new ArrayList<>();
        for (DeviceTweaksService.ManagedApp app : allManagedApps) {
            boolean matchFilter = switch (activeFilter) {
                case ALL -> true;
                case USER -> !app.systemApp() && !app.disabled();
                case SYSTEM -> app.systemApp();
                case DISABLED -> app.disabled();
            };
            if (!matchFilter) continue;
            if (!kw.isEmpty() && !app.label().toLowerCase().contains(kw)
                    && !app.packageName().toLowerCase().contains(kw)) continue;
            filtered.add(app);
        }
        appListView.getItems().setAll(filtered);
    }

    private String currentTargetPkg() {
        String p = targetPkgField.getText();
        return p == null ? "" : p.trim();
    }

    private void actLaunchApp() {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || pkg.isEmpty()) { setStatus("请先选择或输入包名"); return; }
        runAsync(() -> tweaks.launchApp(d, adb, hdc, pkg));
    }

    private void actForceStop() {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || !d.isAndroid() || pkg.isEmpty()) { setStatus("请选择 Android 设备及目标包名"); return; }
        runAsync(() -> tweaks.forceStopApp(adb, d.serial(), pkg));
    }

    private void actFreeze(boolean freeze) {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || !d.isAndroid() || pkg.isEmpty()) { setStatus("请选择 Android 设备及目标包名"); return; }
        runAsync(() -> {
            DeviceTweaksService.ActionResult r = freeze
                    ? tweaks.freezePackage(adb, d.serial(), pkg)
                    : tweaks.unfreezePackage(adb, d.serial(), pkg);
            if (r.ok()) Platform.runLater(this::reloadManagedApps);
            return r;
        });
    }

    private void actExtractApk() {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || !d.isAndroid() || pkg.isEmpty()) { setStatus("提取 APK 仅支持 Android 设备"); return; }
        DeviceTweaksService.ManagedApp app = selectedApp != null && selectedApp.packageName().equals(pkg)
                ? selectedApp : new DeviceTweaksService.ManagedApp(pkg, pkg, false, false);
        setStatus("正在提取 " + pkg + " 的 APK 备份…");
        runAsync(() -> tweaks.extractApkBackup(adb, d.serial(), app));
    }

    private void actBgRestrict(boolean restrict) {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || !d.isAndroid() || pkg.isEmpty()) { setStatus("请选择 Android 设备及目标包名"); return; }
        runAsync(() -> tweaks.setAppBackgroundRestricted(adb, d.serial(), pkg, restrict));
    }

    private void actClearData() {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || !d.isAndroid() || pkg.isEmpty()) { setStatus("请选择 Android 设备及目标包名"); return; }
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "将清空「" + pkg + "」的全部本地数据与登录状态，确认继续？", ButtonType.OK, ButtonType.CANCEL);
        a.setHeaderText("确认清除应用数据");
        if (a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        runAsync(() -> tweaks.clearAppData(adb, d.serial(), pkg));
    }

    private void actRestoreSys() {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || !d.isAndroid() || pkg.isEmpty()) { setStatus("请选择 Android 设备及目标包名"); return; }
        runAsync(() -> {
            DeviceTweaksService.ActionResult r = tweaks.restoreSystemApp(adb, d.serial(), pkg);
            if (r.ok()) Platform.runLater(this::reloadManagedApps);
            return r;
        });
    }

    private void actUninstall(boolean keepData) {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || !d.isAndroid() || pkg.isEmpty()) { setStatus("请选择 Android 设备及目标包名"); return; }
        Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                (keepData ? "保留数据卸载（当前用户）：" : "卸载应用：") + pkg, ButtonType.OK, ButtonType.CANCEL);
        a.setHeaderText("确认卸载");
        if (a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        runAsync(() -> {
            DeviceTweaksService.ActionResult r = keepData
                    ? tweaks.uninstallKeepData(adb, d.serial(), pkg)
                    : tweaks.uninstallUserApp(adb, d.serial(),
                            selectedApp != null && selectedApp.packageName().equals(pkg)
                                    ? selectedApp : new DeviceTweaksService.ManagedApp(pkg, pkg, false, false));
            if (r.ok()) Platform.runLater(this::reloadManagedApps);
            return r;
        });
    }

    private void actShowAppInfo() {
        DeviceInfo d = deviceCombo.getValue();
        String pkg = currentTargetPkg();
        if (d == null || pkg.isEmpty()) { setStatus("请先选择或输入包名"); return; }
        setStatus("正在查询 " + pkg + " 详情…");
        Thread t = new Thread(() -> {
            String info = tweaks.queryAppInfo(d, adb, hdc, pkg);
            Platform.runLater(() -> showTextModal("软件详情 · " + pkg, info.isBlank() ? "(无返回信息)" : info));
        }, "lab-app-info");
        t.setDaemon(true);
        t.start();
    }

    private void openGmsDialog() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || !d.isAndroid()) {
            setStatus("Google 套件批量管理仅支持 Android 设备");
            return;
        }
        Stage stage = new Stage();
        stage.initModality(Modality.APPLICATION_MODAL);
        if (getScene() != null) stage.initOwner(getScene().getWindow());
        stage.setTitle("Google 套件 (GMS) 批量管理");

        List<CheckBox> boxes = new ArrayList<>();
        VBox listBox = new VBox(7);
        for (DeviceTweaksService.GmsEntry g : DeviceTweaksService.GMS_PACKAGES) {
            CheckBox cb = new CheckBox(g.name() + "  (" + g.packageName() + ")");
            cb.setUserData(g.packageName());
            cb.setSelected(true);
            boxes.add(cb);
            listBox.getChildren().add(cb);
        }
        CheckBox selectAll = new CheckBox("全选 / 取消全选");
        selectAll.setSelected(true);
        selectAll.setOnAction(e -> boxes.forEach(b -> b.setSelected(selectAll.isSelected())));

        Button disableBtn = new Button("禁用所选");
        disableBtn.getStyleClass().add("wb-btn-danger");
        disableBtn.setOnAction(e -> {
            List<String> pkgs = boxes.stream().filter(CheckBox::isSelected).map(b -> (String) b.getUserData()).toList();
            stage.close();
            runAsync(() -> tweaks.batchSetPackagesEnabled(adb, d.serial(), pkgs, false));
        });
        Button enableBtn = new Button("启用所选");
        enableBtn.getStyleClass().add("wb-btn-emerald");
        enableBtn.setOnAction(e -> {
            List<String> pkgs = boxes.stream().filter(CheckBox::isSelected).map(b -> (String) b.getUserData()).toList();
            stage.close();
            runAsync(() -> tweaks.batchSetPackagesEnabled(adb, d.serial(), pkgs, true));
        });

        HBox foot = new HBox(8, selectAll, new Region(), enableBtn, disableBtn);
        HBox.setHgrow(foot.getChildren().get(1), Priority.ALWAYS);
        foot.setAlignment(Pos.CENTER_LEFT);

        VBox root = new VBox(12, new Label("勾选需要批量启停的 Google 组件（可随时恢复）"), listBox, foot);
        root.setPadding(new Insets(18));
        root.getStyleClass().add("wb-root");
        Scene scene = new Scene(root, 460, 410);
        scene.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl());
        stage.setScene(scene);
        stage.showAndWait();
    }

    private void openHistoryDialog() {
        DeviceInfo d = deviceCombo.getValue();
        Stage stage = new Stage();
        stage.initModality(Modality.APPLICATION_MODAL);
        if (getScene() != null) stage.initOwner(getScene().getWindow());
        stage.setTitle("玩机操作审计与一键回滚");

        ListView<LabOperationLog.Entry> lv = new ListView<>();
        lv.getItems().setAll(tweaks.operationLog().loadRecent(100));
        lv.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(LabOperationLog.Entry e, boolean empty) {
                super.updateItem(e, empty);
                if (empty || e == null) { setGraphic(null); return; }
                Label title = new Label("[" + e.timeText() + "] " + e.title() + " · " + e.target());
                title.getStyleClass().add("wb-row-title");
                title.setStyle("-fx-font-size: 12px;");
                Region sp = new Region();
                HBox.setHgrow(sp, Priority.ALWAYS);
                HBox row = new HBox(8, title, sp);
                row.setAlignment(Pos.CENTER_LEFT);
                if (e.hasUndo() && d != null && d.isAndroid()) {
                    Button undo = new Button("撤销还原");
                    undo.getStyleClass().add("wb-btn-emerald");
                    undo.setStyle("-fx-padding: 3 9 3 9; -fx-font-size: 11px;");
                    undo.setOnAction(ev -> runAsync(() -> {
                        DeviceTweaksService.ActionResult r = tweaks.runUndoCommand(adb, d.serial(), e);
                        Platform.runLater(() -> lv.getItems().setAll(tweaks.operationLog().loadRecent(100)));
                        return r;
                    }));
                    row.getChildren().add(undo);
                }
                setGraphic(row);
            }
        });
        VBox.setVgrow(lv, Priority.ALWAYS);

        Button unfreezeAll = new Button("一键解冻历史冻结包");
        unfreezeAll.getStyleClass().add("wb-btn-emerald");
        unfreezeAll.setOnAction(e -> {
            if (d == null || !d.isAndroid()) return;
            runAsync(() -> tweaks.unfreezeAllRecorded(adb, d.serial()));
        });

        VBox root = new VBox(10, new HBox(8, new Label("本地操作记录（可随时单击撤销）"), new Region(), unfreezeAll), lv);
        HBox.setHgrow(((HBox) root.getChildren().get(0)).getChildren().get(1), Priority.ALWAYS);
        root.setPadding(new Insets(16));
        root.getStyleClass().add("wb-root");
        Scene scene = new Scene(root, 600, 420);
        scene.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl());
        stage.setScene(scene);
        stage.showAndWait();
    }

    private void pickAndInstallPackages() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null) { setStatus("请先选择一台在线设备"); return; }
        FileChooser fc = new FileChooser();
        fc.setTitle("选择安装包（支持多选拆分 APK 或 .hap）");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("安装包 (.apk / .hap)", "*.apk", "*.hap"));
        List<File> files = fc.showOpenMultipleDialog(getScene() != null ? getScene().getWindow() : null);
        if (files != null && !files.isEmpty()) installFiles(files);
    }

    private void enablePackageDrop(Node target) {
        target.setOnDragOver(ev -> {
            if (ev.getDragboard().hasFiles()) ev.acceptTransferModes(TransferMode.COPY);
            ev.consume();
        });
        target.setOnDragDropped(ev -> {
            if (ev.getDragboard().hasFiles()) {
                installFiles(ev.getDragboard().getFiles());
                ev.setDropCompleted(true);
            } else {
                ev.setDropCompleted(false);
            }
            ev.consume();
        });
    }

    private void installFiles(List<File> files) {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null) { setStatus("请先选择一台在线设备"); return; }
        List<Path> apks = files.stream().filter(f -> f.getName().toLowerCase().endsWith(".apk")).map(File::toPath).toList();
        boolean splitInstall = d.isAndroid() && apks.size() > 1
                && apks.stream().anyMatch(p -> p.getFileName().toString().toLowerCase().contains("split")
                || p.getFileName().toString().toLowerCase().contains("config")
                || p.getFileName().toString().equalsIgnoreCase("base.apk"));

        setStatus(splitInstall ? "检测到拆分 APK 组合，正在执行会话安装…" : "正在安装 " + files.size() + " 个安装包…");
        Thread t = new Thread(() -> {
            if (splitInstall) {
                DeviceTweaksService.ActionResult r = tweaks.installSplitApks(d, adb, apks);
                Platform.runLater(() -> { setStatus(r.message()); if (r.ok()) reloadManagedApps(); });
                return;
            }
            StringBuilder msg = new StringBuilder();
            int ok = 0;
            for (File f : files) {
                DeviceTweaksService.ActionResult r = tweaks.installPackage(d, adb, hdc, f.toPath());
                if (r.ok()) ok++;
                msg.append(r.message()).append("  ");
            }
            int finalOk = ok;
            Platform.runLater(() -> {
                setStatus("安装完成 (" + finalOk + "/" + files.size() + ") · " + msg);
                if (finalOk > 0) reloadManagedApps();
            });
        }, "lab-pkg-install");
        t.setDaemon(true);
        t.start();
    }

    // ==================== 3. 显示与按键控制 ====================

    private Node buildDisplayTab() {
        GridPane topGrid = twoColGrid(50, 50);

        // 左卡：屏幕分辨率
        resInfoLbl.getStyleClass().add("wb-body-text");
        resWField.setPromptText("宽 (如 1080)");
        resWField.getStyleClass().add("wb-input");
        resHField.setPromptText("高 (如 2400)");
        resHField.getStyleClass().add("wb-input");
        HBox.setHgrow(resWField, Priority.ALWAYS);
        HBox.setHgrow(resHField, Priority.ALWAYS);

        Button applyResBtn = new Button("修改（10 秒防黑屏守护）");
        applyResBtn.getStyleClass().add("wb-btn-primary");
        applyResBtn.setOnAction(e -> applyResolutionWithRollback());

        Button resetResBtn = new Button("恢复默认");
        resetResBtn.getStyleClass().add("wb-btn-secondary");
        resetResBtn.setOnAction(e -> runAndroidTweak(d -> {
            DeviceTweaksService.ActionResult r = tweaks.resetDisplayOverride(adb, d.serial());
            Platform.runLater(this::refreshDisplayMetrics);
            return r;
        }));

        Button refreshDispBtn = new Button("读取");
        refreshDispBtn.getStyleClass().add("wb-btn-secondary");
        refreshDispBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshDispBtn.setOnAction(e -> refreshDisplayMetrics());

        Region rSp = new Region();
        HBox.setHgrow(rSp, Priority.ALWAYS);
        HBox resHead = new HBox(8,
                UiIcons.badge(UiIcons.MONITOR, 26, 14, "#38bdf8", "rgba(56,189,248,0.16)", 8),
                cardTitle("屏幕分辨率"), rSp, refreshDispBtn);
        resHead.setAlignment(Pos.CENTER_LEFT);

        VBox resCard = new VBox(10, resHead, resInfoLbl,
                new HBox(8, resWField, new Label("×"), resHField),
                new HBox(8, applyResBtn, resetResBtn));
        resCard.getStyleClass().add("wb-card");
        resCard.setMinWidth(0);

        // 右卡：显示密度（DPI / 最小宽度 dp 双单位切换）
        dpiInfoLbl.getStyleClass().add("wb-body-text");
        densityUnitCombo.getItems().setAll("DPI", "最小宽度 dp");
        densityUnitCombo.setValue("DPI");
        densityUnitCombo.setPrefWidth(118);
        densityUnitCombo.setOnAction(e -> {
            if (lastMetrics != null && lastMetrics.activeDpi() > 0 && lastMetrics.activeW() > 0) {
                int dp = (int) Math.round(Math.min(lastMetrics.activeW(), lastMetrics.activeH()) * 160.0 / lastMetrics.activeDpi());
                densityValField.setText("DPI".equals(densityUnitCombo.getValue())
                        ? String.valueOf(lastMetrics.activeDpi()) : String.valueOf(dp));
            }
        });
        densityValField.setPromptText("输入 DPI 或 dp 数值");
        densityValField.getStyleClass().add("wb-input");
        HBox.setHgrow(densityValField, Priority.ALWAYS);

        Button applyDpiBtn = new Button("修改密度");
        applyDpiBtn.getStyleClass().add("wb-btn-primary");
        applyDpiBtn.setOnAction(e -> applyDensityWithRollback());

        Button resetDpiBtn = new Button("恢复默认");
        resetDpiBtn.getStyleClass().add("wb-btn-secondary");
        resetDpiBtn.setOnAction(e -> runAndroidTweak(d -> {
            DeviceTweaksService.ActionResult r = tweaks.resetDisplayOverride(adb, d.serial());
            Platform.runLater(this::refreshDisplayMetrics);
            return r;
        }));

        HBox dpiHead = new HBox(8,
                UiIcons.badge(UiIcons.SLIDERS, 26, 14, "#818cf8", "rgba(99,102,241,0.16)", 8),
                cardTitle("显示密度（DPI / dp）"));
        dpiHead.setAlignment(Pos.CENTER_LEFT);

        VBox dpiCard = new VBox(10, dpiHead, dpiInfoLbl,
                new HBox(8, densityUnitCombo, densityValField),
                new HBox(8, applyDpiBtn, resetDpiBtn));
        dpiCard.getStyleClass().add("wb-card");
        dpiCard.setMinWidth(0);

        topGrid.add(resCard, 0, 0);
        topGrid.add(dpiCard, 1, 0);

        // 下排通栏：4x2 硬件按键与截屏遥控板
        GridPane remoteGrid = new GridPane();
        remoteGrid.setHgap(10);
        remoteGrid.setVgap(10);
        for (int i = 0; i < 4; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(25);
            c.setHgrow(Priority.ALWAYS);
            remoteGrid.getColumnConstraints().add(c);
        }
        remoteGrid.add(remoteKeyBtn("返回", UiIcons.BACK_ARROW, "#94a3b8", 4, 2), 0, 0);
        remoteGrid.add(remoteKeyBtn("主页", UiIcons.CIRCLE, "#60a5fa", 3, 1), 1, 0);
        remoteGrid.add(remoteKeyBtn("多任务", UiIcons.SQUARE, "#a78bfa", 187, 2078), 2, 0);
        Button lockBtn = remoteKeyBtn("锁屏（右键长按）", UiIcons.LOCK, "#fbbf24", 26, 18);
        lockBtn.setOnMouseClicked(ev -> {
            if (ev.getButton() == MouseButton.SECONDARY) {
                sendKey(26, 18, true);
            }
        });
        remoteGrid.add(lockBtn, 3, 0);
        remoteGrid.add(remoteKeyBtn("音量 +", UiIcons.VOLUME_UP, "#34d399", 24, 16), 0, 1);
        remoteGrid.add(remoteKeyBtn("音量 −", UiIcons.VOLUME_DOWN, "#34d399", 25, 17), 1, 1);
        remoteGrid.add(remoteKeyBtn("静音", UiIcons.VOLUME_MUTE, "#f87171", 164, 22), 2, 1);

        Button capBtn = new Button("截屏存 Mac");
        capBtn.getStyleClass().add("wb-btn-emerald");
        capBtn.setGraphic(UiIcons.stroke(UiIcons.CAMERA, 14, "#34d399"));
        capBtn.setMaxWidth(Double.MAX_VALUE);
        capBtn.setStyle("-fx-padding: 10 12 10 12;");
        capBtn.setOnAction(e -> captureScreenshot());
        remoteGrid.add(capBtn, 3, 1);

        HBox remoteHead = new HBox(8,
                UiIcons.badge(UiIcons.SMARTPHONE, 26, 14, "#34d399", "rgba(16,185,129,0.16)", 8),
                cardTitle("物理按键与截屏遥控板（Android & 鸿蒙通用）"));
        remoteHead.setAlignment(Pos.CENTER_LEFT);

        VBox remoteCard = new VBox(11, remoteHead, remoteGrid);
        remoteCard.getStyleClass().add("wb-card");

        VBox content = new VBox(12, topGrid, remoteCard);
        content.setPadding(new Insets(0, 2, 12, 0));
        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("wb-scroll");
        return sp;
    }

    private Button remoteKeyBtn(String title, String svg, String color, int androidCode, int harmonyCode) {
        Button b = new Button(title);
        b.getStyleClass().add("wb-hw-btn");
        b.setGraphic(UiIcons.stroke(svg, 14, color));
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> sendKey(androidCode, harmonyCode, false));
        return b;
    }

    private void sendKey(int androidCode, int harmonyCode, boolean longPress) {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null) { setStatus("请先选择在线设备"); return; }
        runAsync(() -> tweaks.sendKeyEvent(d, adb, hdc, androidCode, harmonyCode, longPress));
    }

    private void captureScreenshot() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null) { setStatus("请先选择在线设备"); return; }
        setStatus("正在截取手机屏幕并拉取到 Mac…");
        runAsync(() -> tweaks.captureScreenshotToMac(d, adb, hdc));
    }

    private void refreshDisplayMetrics() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || !d.isAndroid()) return;
        Thread t = new Thread(() -> {
            DeviceTweaksService.DisplayMetrics m = tweaks.queryDisplayMetrics(adb, d.serial());
            Platform.runLater(() -> {
                lastMetrics = m;
                resInfoLbl.setText("当前分辨率：" + (m.activeW() > 0 ? m.activeW() + " × " + m.activeH() : "—")
                        + (m.overrideW() > 0 ? "（物理 " + m.physicalW() + "×" + m.physicalH() + "）" : ""));
                int dp = m.activeDpi() > 0 && m.activeW() > 0
                        ? (int) Math.round(Math.min(m.activeW(), m.activeH()) * 160.0 / m.activeDpi()) : 0;
                dpiInfoLbl.setText("当前密度：" + (m.activeDpi() > 0 ? m.activeDpi() + " DPI" : "—")
                        + (dp > 0 ? "  ·  最小宽度 " + dp + " dp" : ""));
                if (m.activeW() > 0) resWField.setText(String.valueOf(m.activeW()));
                if (m.activeH() > 0) resHField.setText(String.valueOf(m.activeH()));
                if (m.activeDpi() > 0) {
                    densityValField.setText("DPI".equals(densityUnitCombo.getValue())
                            ? String.valueOf(m.activeDpi()) : String.valueOf(dp));
                }
            });
        }, "lab-display-metrics");
        t.setDaemon(true);
        t.start();
    }

    private void applyResolutionWithRollback() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || !d.isAndroid()) { setStatus("分辨率修改仅支持 Android 设备"); return; }
        try {
            int w = Integer.parseInt(resWField.getText().trim());
            int h = Integer.parseInt(resHField.getText().trim());
            applyDisplayGuarded(d, () -> tweaks.applyDisplayOverride(adb, d.serial(), w, h, 0));
        } catch (NumberFormatException ex) {
            setStatus("请输入有效的宽高整数（如 1080 × 2400）");
        }
    }

    private void applyDensityWithRollback() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || !d.isAndroid()) { setStatus("显示密度修改仅支持 Android 设备"); return; }
        try {
            int v = Integer.parseInt(densityValField.getText().trim());
            boolean isDp = !"DPI".equals(densityUnitCombo.getValue());
            applyDisplayGuarded(d, () -> isDp
                    ? tweaks.applyDisplayDp(adb, d.serial(), v, lastMetrics)
                    : tweaks.applyDisplayOverride(adb, d.serial(), 0, 0, v));
        } catch (NumberFormatException ex) {
            setStatus("请输入有效的 DPI 或 dp 整数");
        }
    }

    private void applyDisplayGuarded(DeviceInfo d, java.util.function.Supplier<DeviceTweaksService.ActionResult> task) {
        Thread t = new Thread(() -> {
            DeviceTweaksService.ActionResult r = task.get();
            Platform.runLater(() -> {
                setStatus(r.message());
                if (r.ok()) {
                    refreshDisplayMetrics();
                    showDisplayRollbackCountdown(d);
                }
            });
        }, "lab-apply-display");
        t.setDaemon(true);
        t.start();
    }

    private void showDisplayRollbackCountdown(DeviceInfo d) {
        Stage dialog = new Stage();
        dialog.initModality(Modality.APPLICATION_MODAL);
        Window owner = getScene() != null ? getScene().getWindow() : null;
        if (owner != null) dialog.initOwner(owner);
        dialog.setTitle("10 秒防黑屏自动回滚守护");

        AtomicInteger left = new AtomicInteger(10);
        AtomicBoolean kept = new AtomicBoolean(false);
        Label msg = new Label("新显示参数已生效！若手机正常请点击「保留」，否则 10 秒后自动恢复默认。");
        msg.setWrapText(true);
        msg.getStyleClass().add("wb-body-text");

        Button keepBtn = new Button("保留新参数");
        keepBtn.getStyleClass().add("wb-btn-emerald");
        Button rollbackBtn = new Button("立即恢复默认");
        rollbackBtn.getStyleClass().add("wb-btn-danger");

        Timeline timer = new Timeline(new KeyFrame(Duration.seconds(1), ev -> {
            int n = left.decrementAndGet();
            if (n <= 0) {
                dialog.close();
            } else {
                msg.setText("新显示参数已生效！若手机正常请点击「保留」，否则 " + n + " 秒后自动恢复默认。");
            }
        }));
        timer.setCycleCount(10);

        keepBtn.setOnAction(e -> { kept.set(true); timer.stop(); dialog.close(); setStatus("✅ 已确认保留当前显示参数"); });
        rollbackBtn.setOnAction(e -> { timer.stop(); dialog.close(); });

        VBox root = new VBox(14, msg, new HBox(10, rollbackBtn, keepBtn));
        root.setPadding(new Insets(18));
        root.getStyleClass().add("wb-root");
        Scene scene = new Scene(root, 430, 145);
        scene.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl());
        dialog.setScene(scene);
        timer.play();
        dialog.showAndWait();
        timer.stop();
        if (!kept.get()) {
            runAndroidTweak(dev -> {
                DeviceTweaksService.ActionResult r = tweaks.resetDisplayOverride(adb, dev.serial());
                Platform.runLater(this::refreshDisplayMetrics);
                return r;
            });
        }
    }

    // ==================== 4. 系统界面与沉浸（左右双列 Bento） ====================

    private Node buildSystemUiTab() {
        GridPane grid = twoColGrid(52, 48);

        // 左列：状态栏图标隐藏 + 排版与系统开关
        String[][] icons = {
                {"wifi", "Wi-Fi"}, {"mobile", "蜂窝信号"}, {"bluetooth", "蓝牙"}, {"alarm_clock", "闹钟"},
                {"nfc", "NFC"}, {"volume", "静音/震动"}, {"location", "定位"}, {"battery", "电池"},
                {"zen", "免打扰"}, {"headset", "耳机"}, {"cast", "投屏"}, {"hotspot", "热点"}
        };
        GridPane iconGrid = new GridPane();
        iconGrid.setHgap(10);
        iconGrid.setVgap(8);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(33.33);
            iconGrid.getColumnConstraints().add(c);
        }
        for (int i = 0; i < icons.length; i++) {
            CheckBox cb = new CheckBox(icons[i][1]);
            statusIconChecks.put(icons[i][0], cb);
            iconGrid.add(cb, i % 3, i / 3);
        }

        Button applyIconsBtn = new Button("应用隐藏");
        applyIconsBtn.getStyleClass().add("wb-btn-primary");
        applyIconsBtn.setOnAction(e -> {
            List<String> hidden = statusIconChecks.entrySet().stream()
                    .filter(en -> en.getValue().isSelected()).map(Map.Entry::getKey).toList();
            runAndroidTweak(d -> tweaks.setStatusBarBlacklist(adb, d.serial(), hidden));
        });
        Button resetIconsBtn = new Button("恢复全部图标");
        resetIconsBtn.getStyleClass().add("wb-btn-secondary");
        resetIconsBtn.setOnAction(e -> {
            statusIconChecks.values().forEach(cb -> cb.setSelected(false));
            runAndroidTweak(d -> tweaks.setStatusBarBlacklist(adb, d.serial(), List.of()));
        });

        VBox iconCard = new VBox(10,
                new HBox(8, UiIcons.badge(UiIcons.EYE_OFF, 24, 13, "#a78bfa", "rgba(139,92,246,0.16)", 7), cardTitle("状态栏图标隐藏")),
                iconGrid,
                new HBox(8, applyIconsBtn, resetIconsBtn));
        iconCard.getStyleClass().add("wb-card");
        iconCard.setMinWidth(0);

        // 左下：排版 + 系统实用开关
        quickTileCombo.getItems().setAll("保持当前", "3", "4", "5", "6", "7", "8", "9");
        quickTileCombo.setValue("保持当前");
        statusPadCombo.getItems().setAll("保持当前", "0", "5", "10", "15", "20", "30");
        statusPadCombo.setValue("保持当前");

        Button applyPadBtn = new Button("应用排版");
        applyPadBtn.getStyleClass().add("wb-btn-soft");
        applyPadBtn.setOnAction(e -> {
            Integer tiles = parseOptionalInt(quickTileCombo.getValue());
            Integer pad = parseOptionalInt(statusPadCombo.getValue());
            runAndroidTweak(d -> tweaks.setQuickTileAndPadding(adb, d.serial(), tiles, pad));
        });
        Button wifiFixBtn = new Button("去除 Wi-Fi × / !");
        wifiFixBtn.getStyleClass().add("wb-btn-emerald");
        wifiFixBtn.setGraphic(UiIcons.stroke(UiIcons.WIFI, 12, "#34d399"));
        wifiFixBtn.setOnAction(e -> runAndroidTweak(d -> tweaks.fixWifiCaptivePortal(adb, d.serial())));

        CheckBox monoCk = new CheckBox("黑白水墨屏模式");
        monoCk.setOnAction(e -> runAndroidTweak(d -> tweaks.setMonochromeMode(adb, d.serial(), monoCk.isSelected())));
        CheckBox revokeCk = new CheckBox("关闭 7 天 ADB 自动过期");
        revokeCk.setOnAction(e -> runAndroidTweak(d -> tweaks.setDisableAdb7DayRevoke(adb, d.serial(), revokeCk.isSelected())));
        CheckBox multiWinCk = new CheckBox("强制全局分屏与小窗");
        multiWinCk.setOnAction(e -> runAndroidTweak(d -> tweaks.setForceMultiWindow(adb, d.serial(), multiWinCk.isSelected())));
        CheckBox hideAdbCk = new CheckBox("隐藏调试常驻通知");
        hideAdbCk.setOnAction(e -> runAndroidTweak(d -> tweaks.setHideAdbNotify(adb, d.serial(), hideAdbCk.isSelected())));

        GridPane swGrid = twoColGrid(50, 50);
        swGrid.setVgap(8);
        swGrid.add(monoCk, 0, 0);
        swGrid.add(revokeCk, 1, 0);
        swGrid.add(multiWinCk, 0, 1);
        swGrid.add(hideAdbCk, 1, 1);

        VBox miscCard = new VBox(10,
                new HBox(8, UiIcons.badge(UiIcons.SPARKLES, 24, 13, "#34d399", "rgba(16,185,129,0.16)", 7), cardTitle("排版与实用开关")),
                new HBox(8, tinyLabel("快捷图标数"), quickTileCombo, tinyLabel("顶边距"), statusPadCombo),
                new HBox(8, applyPadBtn, wifiFixBtn),
                swGrid);
        miscCard.getStyleClass().add("wb-card");
        miscCard.setMinWidth(0);

        VBox leftCol = new VBox(12, iconCard, miscCard);
        leftCol.setMinWidth(0);

        // 右列：双栏自动沉浸 + 一键还原
        GridPane immGrid = twoColGrid(50, 50);
        immGrid.setVgap(8);
        immGrid.add(immBtn("沉浸状态栏", "wb-hw-btn", "status"), 0, 0);
        immGrid.add(immBtn("沉浸导航栏", "wb-hw-btn", "navigation"), 1, 0);
        immGrid.add(immBtn("同时双栏沉浸", "wb-btn-primary", "full"), 0, 1);
        immGrid.add(immBtn("恢复默认显示", "wb-btn-secondary", "reset"), 1, 1);

        immersiveScopeField.setPromptText("留空表示全局 *，例：apps,-com.android.settings");
        immersiveScopeField.getStyleClass().add("wb-input");

        HBox scopePresets = new HBox(6,
                chipBtn("全局 *", () -> immersiveScopeField.setText("*")),
                chipBtn("所有应用", () -> immersiveScopeField.setText("apps")),
                chipBtn("排除设置", () -> immersiveScopeField.setText("apps,-com.android.settings")));

        Label immNote = new Label("范围语法：\n• 仅指定软件：com.android.settings,com.miui.gallery\n• 全部软件排除部分：apps,-com.android.settings");
        immNote.getStyleClass().add("wb-hint");
        immNote.setWrapText(true);

        Button resetAllBtn = new Button("一键还原全部显示 / 界面 / 动画微调");
        resetAllBtn.getStyleClass().add("wb-btn-secondary");
        resetAllBtn.setGraphic(UiIcons.stroke(UiIcons.UNDO, 12, "#94a3b8"));
        resetAllBtn.setMaxWidth(Double.MAX_VALUE);
        resetAllBtn.setOnAction(e -> runAndroidTweak(d -> tweaks.resetAllSafeTweaks(adb, d.serial())));

        VBox rightCard = new VBox(11,
                new HBox(8, UiIcons.badge(UiIcons.LAYERS, 24, 13, "#60a5fa", "rgba(59,130,246,0.16)", 7), cardTitle("双栏自动沉浸")),
                immGrid,
                new VBox(5, tinyLabel("作用软件范围"), immersiveScopeField, scopePresets),
                immNote,
                new Region(),
                resetAllBtn);
        VBox.setVgrow(rightCard.getChildren().get(4), Priority.ALWAYS);
        rightCard.getStyleClass().add("wb-card");
        rightCard.setMinWidth(0);

        grid.add(leftCol, 0, 0);
        grid.add(rightCard, 1, 0);

        VBox content = new VBox(12, grid);
        content.setPadding(new Insets(0, 2, 12, 0));
        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("wb-scroll");
        return sp;
    }

    private Button immBtn(String title, String styleClass, String mode) {
        Button b = new Button(title);
        b.getStyleClass().add(styleClass);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> runAndroidTweak(d -> tweaks.setImmersiveMode(adb, d.serial(), mode, immersiveScopeField.getText())));
        return b;
    }

    // ==================== 6. 无级调节（苹果风滑块流） ====================

    private Node buildTuningTab() {
        // 字体倍率卡
        bindSteplessSlider(fontSlider, fontValLbl, v -> runAndroidTweak(d -> tweaks.setFontScale(adb, d.serial(), v)));
        HBox fontPresets = new HBox(6,
                chipBtn("0.85x 紧凑", () -> setAndApplySlider(fontSlider, 0.85, v -> tweaks.setFontScale(adb, v.serial(), 0.85))),
                chipBtn("1.00x 标准", () -> setAndApplySlider(fontSlider, 1.00, v -> tweaks.setFontScale(adb, v.serial(), 1.00))),
                chipBtn("1.15x 偏大", () -> setAndApplySlider(fontSlider, 1.15, v -> tweaks.setFontScale(adb, v.serial(), 1.15))),
                chipBtn("1.30x 老人模式", () -> setAndApplySlider(fontSlider, 1.30, v -> tweaks.setFontScale(adb, v.serial(), 1.30))));

        Button refreshTuneBtn = new Button("读取当前值");
        refreshTuneBtn.getStyleClass().add("wb-btn-secondary");
        refreshTuneBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshTuneBtn.setOnAction(e -> refreshTuningState());
        Region fSp = new Region();
        HBox.setHgrow(fSp, Priority.ALWAYS);
        HBox fontHead = new HBox(8,
                UiIcons.badge(UiIcons.SLIDERS, 24, 13, "#fbbf24", "rgba(245,158,11,0.16)", 7),
                cardTitle("字体大小倍率（0.20x – 4.00x）"), fSp, refreshTuneBtn);
        fontHead.setAlignment(Pos.CENTER_LEFT);

        VBox fontCard = new VBox(10, fontHead, sliderRow("字体缩放", fontSlider, fontValLbl), fontPresets);
        fontCard.getStyleClass().add("wb-card");

        // 三路动画无级调节卡
        bindSteplessSlider(winAnimSlider, winAnimValLbl,
                v -> runAndroidTweak(d -> tweaks.setSingleAnimationScale(adb, d.serial(), "window_animation_scale", v)));
        bindSteplessSlider(transAnimSlider, transAnimValLbl,
                v -> runAndroidTweak(d -> tweaks.setSingleAnimationScale(adb, d.serial(), "transition_animation_scale", v)));
        bindSteplessSlider(progAnimSlider, progAnimValLbl,
                v -> runAndroidTweak(d -> tweaks.setSingleAnimationScale(adb, d.serial(), "animator_duration_scale", v)));

        HBox animPresets = new HBox(6,
                chipBtn("0x 极速关闭", () -> applyAllAnimScale(0.0)),
                chipBtn("0.5x 丝滑加速", () -> applyAllAnimScale(0.5)),
                chipBtn("1.0x 原生默认", () -> applyAllAnimScale(1.0)),
                chipBtn("1.5x 柔和慢放", () -> applyAllAnimScale(1.5)));

        VBox animCard = new VBox(10,
                new HBox(8, UiIcons.badge(UiIcons.ZAP, 24, 13, "#818cf8", "rgba(99,102,241,0.16)", 7),
                        cardTitle("三路系统动画倍率（拖动松手即生效）")),
                sliderRow("窗口动画", winAnimSlider, winAnimValLbl),
                sliderRow("过渡动画", transAnimSlider, transAnimValLbl),
                sliderRow("程序动画", progAnimSlider, progAnimValLbl),
                animPresets);
        animCard.getStyleClass().add("wb-card");

        // 自动锁屏时间卡
        timeoutCurLbl.getStyleClass().add("wb-pill-neutral");
        timeoutField.setPromptText("输入秒数，如 300");
        timeoutField.setPrefWidth(150);
        timeoutField.getStyleClass().add("wb-input");
        Button applyTimeoutBtn = new Button("应用锁屏时间");
        applyTimeoutBtn.getStyleClass().add("wb-btn-primary");
        applyTimeoutBtn.setOnAction(e -> {
            try {
                int sec = Integer.parseInt(timeoutField.getText().trim());
                applyScreenTimeout(sec);
            } catch (NumberFormatException ex) {
                setStatus("请输入有效的秒数（例如 300）");
            }
        });

        HBox timeoutPresets = new HBox(6,
                chipBtn("30 秒", () -> applyScreenTimeout(30)),
                chipBtn("1 分钟", () -> applyScreenTimeout(60)),
                chipBtn("5 分钟", () -> applyScreenTimeout(300)),
                chipBtn("10 分钟", () -> applyScreenTimeout(600)),
                chipBtn("30 分钟", () -> applyScreenTimeout(1800)));

        Region tSp = new Region();
        HBox.setHgrow(tSp, Priority.ALWAYS);
        HBox timeoutHead = new HBox(8,
                UiIcons.badge(UiIcons.LOCK, 24, 13, "#34d399", "rgba(16,185,129,0.16)", 7),
                cardTitle("自动锁屏时间"), tSp, timeoutCurLbl);
        timeoutHead.setAlignment(Pos.CENTER_LEFT);

        VBox timeoutCard = new VBox(10, timeoutHead,
                new HBox(8, timeoutField, applyTimeoutBtn), timeoutPresets);
        timeoutCard.getStyleClass().add("wb-card");

        VBox content = new VBox(12, fontCard, animCard, timeoutCard);
        content.setPadding(new Insets(0, 2, 12, 0));
        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("wb-scroll");
        return sp;
    }

    private void bindSteplessSlider(Slider s, Label valLbl, java.util.function.DoubleConsumer onCommit) {
        s.setBlockIncrement(0.05);
        s.valueProperty().addListener((o, ov, nv) ->
                valLbl.setText(String.format(Locale.US, "%.2fx", nv.doubleValue())));
        s.valueChangingProperty().addListener((o, was, is) -> {
            if (was && !is && !syncingSliders) {
                onCommit.accept(s.getValue());
            }
        });
        s.setOnMouseReleased(e -> {
            if (!syncingSliders) onCommit.accept(s.getValue());
        });
    }

    private void setAndApplySlider(Slider s, double val,
                                   java.util.function.Function<DeviceInfo, DeviceTweaksService.ActionResult> action) {
        syncingSliders = true;
        s.setValue(val);
        syncingSliders = false;
        runAndroidTweak(action);
    }

    private void applyAllAnimScale(double scale) {
        syncingSliders = true;
        winAnimSlider.setValue(scale);
        transAnimSlider.setValue(scale);
        progAnimSlider.setValue(scale);
        syncingSliders = false;
        runAndroidTweak(d -> tweaks.setAnimationScale(adb, d.serial(), scale));
    }

    private void applyScreenTimeout(int sec) {
        timeoutField.setText(String.valueOf(sec));
        runAndroidTweak(d -> {
            DeviceTweaksService.ActionResult r = tweaks.setScreenTimeoutSeconds(adb, d.serial(), sec);
            if (r.ok()) Platform.runLater(() -> timeoutCurLbl.setText("当前：" + sec + " 秒"));
            return r;
        });
    }

    private void refreshTuningState() {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || !d.isAndroid()) return;
        Thread t = new Thread(() -> {
            DeviceTweaksService.TuningState st = tweaks.queryTuningState(adb, d.serial());
            Platform.runLater(() -> {
                syncingSliders = true;
                fontSlider.setValue(st.fontScale());
                winAnimSlider.setValue(st.windowScale());
                transAnimSlider.setValue(st.transitionScale());
                progAnimSlider.setValue(st.animatorScale());
                timeoutCurLbl.setText("当前：" + st.screenTimeoutSec() + " 秒");
                timeoutField.setText(String.valueOf(st.screenTimeoutSec()));
                syncingSliders = false;
            });
        }, "lab-tuning-load");
        t.setDaemon(true);
        t.start();
    }

    // ==================== 通用组件与工具方法 ====================

    private void runAndroidTweak(java.util.function.Function<DeviceInfo, DeviceTweaksService.ActionResult> action) {
        DeviceInfo d = deviceCombo.getValue();
        if (d == null || !d.isAndroid()) {
            setStatus("该项微调仅支持 Android 设备（当前设备非安卓或未连接）");
            return;
        }
        runAsync(() -> action.apply(d));
    }

    private void runAsync(java.util.function.Supplier<DeviceTweaksService.ActionResult> task) {
        Thread t = new Thread(() -> {
            DeviceTweaksService.ActionResult r = task.get();
            Platform.runLater(() -> setStatus(r.message()));
        }, "lab-action");
        t.setDaemon(true);
        t.start();
    }

    private void showTextModal(String title, String content) {
        Stage stage = new Stage();
        stage.initModality(Modality.APPLICATION_MODAL);
        if (getScene() != null) stage.initOwner(getScene().getWindow());
        stage.setTitle(title);
        TextArea ta = new TextArea(content);
        ta.setEditable(false);
        ta.getStyleClass().add("wb-terminal");
        VBox.setVgrow(ta, Priority.ALWAYS);
        VBox root = new VBox(10, ta);
        root.setPadding(new Insets(14));
        root.getStyleClass().add("wb-root");
        Scene scene = new Scene(root, 560, 380);
        scene.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl());
        stage.setScene(scene);
        stage.showAndWait();
    }

    private void setStatus(String text) {
        statusBanner.setText(text);
    }

    private static Label cardTitle(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("wb-card-title");
        return l;
    }

    private static Label tinyLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("wb-kv-label");
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    private static VBox kvTile(String caption, Label val) {
        Label cap = new Label(caption);
        cap.getStyleClass().add("wb-kv-label");
        val.getStyleClass().add("wb-kv-val");
        val.setWrapText(false);
        VBox box = new VBox(3, cap, val);
        box.getStyleClass().add("wb-kv-tile");
        box.setMinWidth(0);
        return box;
    }

    private static VBox bentoActionTile(String title, Label subLbl, String svg, String iconHex,
                                        String bgRgba, Runnable onClick) {
        Label t = new Label(title);
        t.getStyleClass().add("wb-card-title");
        subLbl.getStyleClass().add("wb-hint");
        VBox tile = new VBox(8,
                UiIcons.badge(svg, 30, 15, iconHex, bgRgba, 9),
                new VBox(2, t, subLbl));
        tile.getStyleClass().add("wb-bento-tile");
        tile.setMinWidth(0);
        tile.setOnMouseClicked(e -> onClick.run());
        return tile;
    }

    private static Button appActBtn(String title, String styleClass, Runnable action) {
        Button b = new Button(title);
        b.getStyleClass().add(styleClass);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setStyle("-fx-padding: 7 8 7 8; -fx-font-size: 11.5px;");
        b.setOnAction(e -> action.run());
        return b;
    }

    private static Button chipBtn(String text, Runnable action) {
        Button b = new Button(text);
        b.getStyleClass().add("wb-btn-secondary");
        b.setStyle("-fx-padding: 4 10 4 10; -fx-font-size: 11px;");
        b.setOnAction(e -> action.run());
        return b;
    }

    private static HBox sliderRow(String label, Slider slider, Label valLbl) {
        Label cap = new Label(label);
        cap.getStyleClass().add("wb-body-text");
        cap.setMinWidth(64);
        HBox.setHgrow(slider, Priority.ALWAYS);
        valLbl.getStyleClass().add("wb-pill-neutral");
        valLbl.setMinWidth(52);
        valLbl.setAlignment(Pos.CENTER);
        HBox row = new HBox(12, cap, slider, valLbl);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static GridPane twoColGrid(double p1, double p2) {
        GridPane g = new GridPane();
        g.setHgap(12);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setPercentWidth(p1);
        c1.setHgrow(Priority.ALWAYS);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setPercentWidth(p2);
        c2.setHgrow(Priority.ALWAYS);
        g.getColumnConstraints().addAll(c1, c2);
        return g;
    }

    private static Integer parseOptionalInt(String s) {
        if (s == null || s.isBlank() || s.startsWith("保持")) return null;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Node buildAppIconNode(DeviceTweaksService.ManagedApp app, double size) {
        Image realIcon = AndroidAppMetadataCache.getCachedIcon(app.packageName());
        if (realIcon != null) {
            ImageView iv = new ImageView(realIcon);
            iv.setFitWidth(size);
            iv.setFitHeight(size);
            iv.setPreserveRatio(true);
            iv.setSmooth(true);
            Rectangle clip = new Rectangle(size, size);
            clip.setArcWidth(size * 0.28);
            clip.setArcHeight(size * 0.28);
            iv.setClip(clip);
            return iv;
        }
        String color = AVATAR_COLORS[Math.abs(app.packageName().hashCode()) % AVATAR_COLORS.length];
        Label av = new Label(app.shortInitial());
        av.setMinSize(size, size);
        av.setPrefSize(size, size);
        av.setAlignment(Pos.CENTER);
        av.setStyle("-fx-background-color: " + color + "; -fx-text-fill: white; "
                + "-fx-font-weight: bold; -fx-font-size: " + Math.round(size * 0.42) + "px; "
                + "-fx-background-radius: " + Math.round(size * 0.28) + ";");
        return av;
    }

    private final class ManagedAppCell extends ListCell<DeviceTweaksService.ManagedApp> {
        @Override
        protected void updateItem(DeviceTweaksService.ManagedApp app, boolean empty) {
            super.updateItem(app, empty);
            if (empty || app == null) {
                setGraphic(null);
                setStyle("-fx-background-color: transparent;");
                return;
            }
            Node icon = buildAppIconNode(app, 32);
            Label name = new Label(app.label());
            name.getStyleClass().add("wb-row-title");
            name.setStyle("-fx-font-size: 12.5px;");
            Label pkg = new Label(app.packageName());
            pkg.getStyleClass().add("wb-mono-sub");
            VBox meta = new VBox(1, name, pkg);
            meta.setMinWidth(0);
            HBox.setHgrow(meta, Priority.ALWAYS);

            HBox row = new HBox(10, icon, meta);
            row.setAlignment(Pos.CENTER_LEFT);
            if (app.disabled()) {
                Label pill = new Label("已冻结");
                pill.getStyleClass().add("wb-pill-danger");
                row.getChildren().add(pill);
            } else if (app.systemApp()) {
                Label pill = new Label("系统");
                pill.getStyleClass().add("wb-pill-neutral");
                row.getChildren().add(pill);
            }
            setGraphic(row);
            setStyle("-fx-padding: 6 10 6 10; -fx-background-radius: 9;");
        }
    }
}
