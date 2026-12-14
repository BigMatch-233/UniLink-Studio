package com.hnscrcpy.ui;

import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.monitor.HardwareMonitorService;
import com.hnscrcpy.monitor.HardwareSnapshot;
import com.hnscrcpy.monitor.PerfAnalytics;
import com.hnscrcpy.monitor.PerfReportExporter;
import com.hnscrcpy.monitor.PerfReportStore;
import com.hnscrcpy.monitor.PerfSession;
import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.util.StringConverter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * UniLink Studio 专业性能监控与评测报告中心（PerfDog / Scene / Orion 融合架构）：
 * <ul>
 *   <li>实时遥测：4 列大字 KPI + 专业流畅度条（FPS / 1% Low / 帧耗时 / Jank / App PSS / 网速 / 温控降频）+ 4 视角流光曲线 + 无边框 4×2 物理核心矩阵；</li>
 *   <li>专业录制：一键开始/停止录制、手动打标、手动/BigJank 掉帧自动抓拍、双电芯倍率校准（×1 / ×2）；</li>
 *   <li>进程榜单：锁定前台 App 内存剖析（PSS / Native / Graphics）+ 实时 Top 高负载进程表；</li>
 *   <li>历史报告库 & A/B 横向对比：本地归档、一键导出交互式 HTML 报告 / 一图流 PNG 长图 / CSV、双会话 A/B 对比分析。</li>
 * </ul>
 */
public final class MonitorPane extends VBox {

    @FunctionalInterface
    public interface StreamStarter {
        AutoCloseable start(DeviceInfo device, double refreshHz, Consumer<HardwareSnapshot> onSnapshot);
    }

    private enum MainTab { LIVE, PROCESSES, REPORTS, COMPARE }

    private enum ChartLens { OVERVIEW, FLUENCY, POWER_TEMP, NET_MEM }

    private static final int CORE_COLUMNS = 4;

    private final StreamStarter streamStarter;
    private final Function<DeviceInfo, byte[]> screenCapturer;
    private final PerfReportStore reportStore = new PerfReportStore();

    // 顶栏
    private final Label pageSubtitle = new Label("Real-time Telemetry");
    private final ComboBox<DeviceInfo> deviceCombo = new ComboBox<>();
    private final Map<MainTab, Button> mainTabButtons = new LinkedHashMap<>();
    private final StackPane tabBodyStack = new StackPane();
    private final Label livePill = new Label("等待设备");
    private MainTab activeMainTab = MainTab.LIVE;

    // 录制 & 校准控制栏
    private final Button recordBtn = new Button("● 开始录制");
    private final Button markBtn = new Button("打标");
    private final Button snapBtn = new Button("抓拍");
    private final CheckBox autoJankSnapCheck = new CheckBox("掉帧自动抓拍");
    private final Button cellMultBtn = new Button("单电芯 ×1");
    private final Button hz1Btn = new Button("1Hz");
    private final Button hz3Btn = new Button("3Hz");
    private final Button hz5Btn = new Button("5Hz");
    private final Button hzCustomBtn = new Button("自定义");
    private final TextField customHzField = new TextField("10");
    private final HBox customHzBox = new HBox(5);
    private final Button toggleBtn = new Button();
    private final Label recordStatusBanner = new Label();

    // 4 列 Orion 遥测英雄 KPI
    private final Label cpuVal = new Label("—");
    private final Label cpuBadge = new Label("待采样");
    private final Label cpuSub = new Label("等待连接");
    private final Label gpuVal = new Label("—");
    private final Label gpuSub = new Label("等待采样");
    private final Label tempVal = new Label("—");
    private final Label tempSub = new Label("等待采样");
    private final Label powerCaption = new Label("实时功耗");
    private final Label powerVal = new Label("—");
    private final Label powerBadge = new Label("等待采样");

    // 专业流畅度遥测条（FPS / 1% Low / 帧耗时 / Jank / App PSS / 网速 / 降频）
    private final Label fluencyFpsLbl = new Label("FPS —");
    private final Label fluencyLow1Lbl = new Label("1% Low —");
    private final Label fluencyFtLbl = new Label("帧耗时 —");
    private final Label fluencyJankLbl = new Label("Jank 0/0");
    private final Label fluencyAppLbl = new Label("前台 App —");
    private final Label fluencyNetLbl = new Label("网速 —");
    private final Label throttlePill = new Label("🔥 温控降频");

    // 4 视角流光曲线图（同步写入历史，切换零延迟）
    private final Map<ChartLens, Button> lensButtons = new LinkedHashMap<>();
    private final StackPane chartLensStack = new StackPane();
    private final RealtimeChartCanvas overviewChart = new RealtimeChartCanvas(
            "", true,
            new RealtimeChartCanvas.SeriesSpec("GPU Active", Color.web("#38bdf8"), Color.web("#6366f1"), "%", 0, 100, false),
            new RealtimeChartCanvas.SeriesSpec("CPU Load", Color.web("#818cf8"), Color.web("#6366f1"), "%", 0, 100, true),
            new RealtimeChartCanvas.SeriesSpec("Core Temp", Color.web("#f97316"), Color.web("#ef4444"), "°C", 15, 75, true));
    private final RealtimeChartCanvas fluencyChart = new RealtimeChartCanvas(
            "", true,
            new RealtimeChartCanvas.SeriesSpec("FrameTime", Color.web("#f97316"), Color.web("#ef4444"), "ms", 0, 60, true),
            new RealtimeChartCanvas.SeriesSpec("FPS", Color.web("#10b981"), Color.web("#34d399"), "", 0, 120, true));
    private final RealtimeChartCanvas powerTempChart = new RealtimeChartCanvas(
            "", true,
            new RealtimeChartCanvas.SeriesSpec("电池温", Color.web("#a78bfa"), Color.web("#8b5cf6"), "°C", 15, 60, false),
            new RealtimeChartCanvas.SeriesSpec("核心温", Color.web("#ef4444"), Color.web("#f97316"), "°C", 15, 80, true),
            new RealtimeChartCanvas.SeriesSpec("功耗", Color.web("#f59e0b"), Color.web("#fbbf24"), "W", 0, 20, true));
    private final RealtimeChartCanvas netMemChart = new RealtimeChartCanvas(
            "", true,
            new RealtimeChartCanvas.SeriesSpec("内存占用", Color.web("#a78bfa"), Color.web("#6366f1"), "%", 0, 100, false),
            new RealtimeChartCanvas.SeriesSpec("上行", Color.web("#f59e0b"), Color.web("#fb923c"), "KB/s", 0, 2000, false),
            new RealtimeChartCanvas.SeriesSpec("下行", Color.web("#38bdf8"), Color.web("#0ea5e9"), "KB/s", 0, 4000, true));

    // 底部 4×2 物理核心矩阵
    private final Label coreTitle = new Label("CPU 全物理核心矩阵");
    private final Label coreSectionHint = new Label("连接设备后实时呈现每核频率与独立负载");
    private final GridPane coreGrid = equalColumnsGrid(CORE_COLUMNS, 26, 16);
    private final Map<Integer, CoreCell> coreCells = new LinkedHashMap<>();

    // Tab 2: 进程榜单
    private final Label fgPkgVal = new Label("—");
    private final Label fgPssVal = new Label("—");
    private final Label fgNativeVal = new Label("—");
    private final Label fgGraphicsVal = new Label("—");
    private final Label fgNetVal = new Label("—");
    private final ObservableList<HardwareSnapshot.ProcessStat> topProcessItems = FXCollections.observableArrayList();

    // Tab 3: 历史报告库
    private final VBox reportsListBox = new VBox(10);
    private final Label reportsCountHint = new Label("本地尚未录制性能报告");
    private List<PerfSession> cachedReports = List.of();

    // Tab 4: A/B 对比
    private final ComboBox<PerfSession> compareACombo = new ComboBox<>();
    private final ComboBox<PerfSession> compareBCombo = new ComboBox<>();
    private final Label compareVerdictBanner = new Label("请在上方选择两份已录制的性能报告进行 A/B 横向对比");
    private final GridPane compareDeltaGrid = equalColumnsGrid(3, 12, 12);
    private final Button exportCompareHtmlBtn = new Button("导出 A/B 对比 HTML 报告");

    // 滚动窗口：用于实时估算近 300 帧的 1% Low FPS & 会话 Jank 累计
    private final Deque<Double> recentFrameTimes = new ArrayDeque<>(320);
    private final Deque<Double> recentFpsWindow = new ArrayDeque<>(90);
    private int liveSessionJanks;
    private int liveSessionBigJanks;

    // 录制与状态
    private volatile AutoCloseable activeStream;
    private volatile String streamingSerial;
    private volatile double streamingHz = -1;
    private volatile double selectedHz = 5.0;
    private volatile double powerMultiplier = 1.0;
    private volatile boolean customMode;
    private volatile boolean pageVisible;
    private volatile boolean paused;
    private volatile PerfSession.Recorder activeRecorder;
    private volatile long lastAutoSnapMs;

    private final Map<MainTab, Node> mainTabViews = new LinkedHashMap<>();

    private record CoreCell(VBox root, Label pctLabel, Region fillBar, DoubleProperty progress, Label freqLabel) {
        void update(HardwareSnapshot.CoreStat c) {
            String fillCss;
            String pctColorStyle;
            if (c.isThrottled()) {
                fillCss = "linear-gradient(to right, #f59e0b, #ef4444)";
                pctColorStyle = "-fx-text-fill: #f87171;";
            } else if (c.usagePercent() >= 80) {
                fillCss = "linear-gradient(to right, #f97316, #ef4444)";
                pctColorStyle = "-fx-text-fill: #f87171;";
            } else if (c.usagePercent() >= 55) {
                fillCss = "linear-gradient(to right, #f59e0b, #fb923c)";
                pctColorStyle = "-fx-text-fill: #fbbf24;";
            } else {
                fillCss = "linear-gradient(to right, #6366f1, #38bdf8)";
                pctColorStyle = "";
            }
            double frac = Math.max(0.0, Math.min(1.0, c.usagePercent() / 100.0));
            progress.set(frac <= 0.005 ? 0.0 : Math.max(0.03, frac));
            pctLabel.setText(String.format("%.0f%%", c.usagePercent()));
            pctLabel.setStyle(pctColorStyle);
            fillBar.setStyle("-fx-background-color: " + fillCss + "; -fx-background-radius: 99;");
            freqLabel.setText(c.freqText());
        }
    }

    public MonitorPane(StreamStarter streamStarter) {
        this(streamStarter, d -> null);
    }

    public MonitorPane(StreamStarter streamStarter, Function<DeviceInfo, byte[]> screenCapturer) {
        this.streamStarter = streamStarter;
        this.screenCapturer = screenCapturer != null ? screenCapturer : d -> null;
        setSpacing(12);
        setPadding(new Insets(20, 24, 16, 24));
        setMinSize(0, 0);

        // 1. 顶部 Header（标题 + 设备选择 + 4 模式分段栏 + LIVE 胶囊）
        Label title = new Label("性能监控");
        title.getStyleClass().add("wb-page-title");
        pageSubtitle.getStyleClass().add("wb-page-sub");
        pageSubtitle.setMinWidth(0);
        VBox titleBox = new VBox(2, title, pageSubtitle);
        titleBox.setMinWidth(0);
        HBox.setHgrow(titleBox, Priority.ALWAYS);

        deviceCombo.setPromptText("选择监控设备");
        deviceCombo.setMinWidth(130);
        deviceCombo.setPrefWidth(182);
        deviceCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(DeviceInfo d) {
                return d == null ? "" : d.displayName() + " · " + d.platform().label();
            }

            @Override
            public DeviceInfo fromString(String s) {
                return null;
            }
        });
        deviceCombo.setOnAction(e -> onDeviceSwitched());

        HBox mainTabBar = new HBox(2,
                makeMainTabBtn(MainTab.LIVE, "实时遥测"),
                makeMainTabBtn(MainTab.PROCESSES, "进程榜单"),
                makeMainTabBtn(MainTab.REPORTS, "历史报告"),
                makeMainTabBtn(MainTab.COMPARE, "A/B 对比"));
        mainTabBar.getStyleClass().add("wb-seg-bar");
        mainTabBar.setMinWidth(Region.USE_PREF_SIZE);

        livePill.getStyleClass().add("wb-pill-live-idle");
        livePill.setMinWidth(Region.USE_PREF_SIZE);

        HBox headerRow = new HBox(10, titleBox, deviceCombo, mainTabBar, livePill);
        headerRow.setAlignment(Pos.CENTER_LEFT);
        headerRow.setMinWidth(0);

        // 2. 构建 4 个子页面
        mainTabViews.put(MainTab.LIVE, buildLiveTab());
        mainTabViews.put(MainTab.PROCESSES, buildProcessesTab());
        mainTabViews.put(MainTab.REPORTS, buildReportsTab());
        mainTabViews.put(MainTab.COMPARE, buildCompareTab());

        tabBodyStack.setMinSize(0, 0);
        VBox.setVgrow(tabBodyStack, Priority.ALWAYS);

        getChildren().addAll(headerRow, tabBodyStack);
        refreshSavedReportsAsync();
        switchMainTab(MainTab.LIVE);
    }

    private Button makeMainTabBtn(MainTab tab, String text) {
        Button b = new Button(text);
        b.getStyleClass().add("wb-seg-btn");
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setOnAction(e -> switchMainTab(tab));
        mainTabButtons.put(tab, b);
        return b;
    }

    private void switchMainTab(MainTab tab) {
        this.activeMainTab = tab;
        for (var e : mainTabButtons.entrySet()) {
            e.getValue().getStyleClass().remove("wb-seg-btn-active");
            if (e.getKey() == tab) {
                e.getValue().getStyleClass().add("wb-seg-btn-active");
            }
        }
        tabBodyStack.getChildren().setAll(mainTabViews.get(tab));
        if (tab == MainTab.REPORTS || tab == MainTab.COMPARE) {
            refreshSavedReportsAsync();
        }
    }

    // ==================== Tab 1: 实时遥测 + 录制 ====================

    private Node buildLiveTab() {
        // 录制、打标、抓拍、电芯倍率、刷新率紧凑控制条（FlowPane 永不遮挡）
        recordBtn.getStyleClass().add("wb-btn-primary");
        recordBtn.setMinWidth(Region.USE_PREF_SIZE);
        recordBtn.setTooltip(new Tooltip("录制全维度性能会话，停止后自动归档并可导出交互 HTML / PNG 长图 / CSV"));
        recordBtn.setOnAction(e -> toggleRecording());

        markBtn.getStyleClass().add("wb-btn-secondary");
        markBtn.setGraphic(UiIcons.stroke(UiIcons.SPARKLES, 12, "#a5b4fc"));
        markBtn.setMinWidth(Region.USE_PREF_SIZE);
        markBtn.setDisable(true);
        markBtn.setOnAction(e -> promptAddManualMarker());

        snapBtn.getStyleClass().add("wb-btn-secondary");
        snapBtn.setGraphic(UiIcons.stroke(UiIcons.CAMERA, 12, "#38bdf8"));
        snapBtn.setMinWidth(Region.USE_PREF_SIZE);
        snapBtn.setDisable(true);
        snapBtn.setOnAction(e -> captureScreenshotMarkerAsync("SCREENSHOT", "手动抓拍", "用户手动记录当前画面"));

        autoJankSnapCheck.setSelected(true);
        autoJankSnapCheck.setTooltip(new Tooltip("录制期间遇到 BigJank 严重卡顿时自动抓拍手机画面（6 秒冷却防干扰）"));

        cellMultBtn.getStyleClass().add("wb-btn-soft");
        cellMultBtn.setMinWidth(Region.USE_PREF_SIZE);
        cellMultBtn.setTooltip(new Tooltip("串联双电芯手机（部分小米/OPPO/vivo 快充旗舰）请切为 ×2 以校准真实功耗"));
        cellMultBtn.setOnAction(e -> {
            powerMultiplier = powerMultiplier < 1.5 ? 2.0 : 1.0;
            cellMultBtn.setText(powerMultiplier > 1.5 ? "双电芯 ×2" : "单电芯 ×1");
            PerfSession.Recorder rec = activeRecorder;
            if (rec != null) {
                rec.setPowerMultiplier(powerMultiplier);
            }
        });

        styleSegBtn(hz1Btn, () -> selectPresetHz(1.0, false));
        styleSegBtn(hz3Btn, () -> selectPresetHz(3.0, false));
        styleSegBtn(hz5Btn, () -> selectPresetHz(5.0, false));
        styleSegBtn(hzCustomBtn, () -> selectPresetHz(selectedHz, true));
        HBox rateSeg = new HBox(2, hz1Btn, hz3Btn, hz5Btn, hzCustomBtn);
        rateSeg.getStyleClass().add("wb-seg-bar");
        rateSeg.setAlignment(Pos.CENTER_LEFT);
        refreshRateButtons();

        customHzField.setPromptText("0.5-20");
        customHzField.setPrefWidth(52);
        customHzField.getStyleClass().add("wb-input");
        customHzField.setOnAction(e -> applyCustomHz());
        Label hzUnit = new Label("Hz");
        hzUnit.getStyleClass().add("wb-hint");
        Button applyHzBtn = new Button("应用");
        applyHzBtn.getStyleClass().add("wb-btn-soft");
        applyHzBtn.setMinWidth(Region.USE_PREF_SIZE);
        applyHzBtn.setOnAction(e -> applyCustomHz());
        customHzBox.getChildren().setAll(customHzField, hzUnit, applyHzBtn);
        customHzBox.setAlignment(Pos.CENTER_LEFT);
        customHzBox.setVisible(false);
        customHzBox.setManaged(false);

        toggleBtn.getStyleClass().add("wb-btn-secondary");
        toggleBtn.setGraphic(UiIcons.stroke(UiIcons.PAUSE, 13, "#8a94a6"));
        toggleBtn.setTooltip(new Tooltip("暂停 / 继续实时采样"));
        toggleBtn.setMinSize(32, 30);
        toggleBtn.setPrefSize(32, 30);
        toggleBtn.setOnAction(e -> {
            paused = !paused;
            toggleBtn.setGraphic(UiIcons.stroke(paused ? UiIcons.PLAY : UiIcons.PAUSE, 13,
                    paused ? "#34d399" : "#8a94a6"));
            updateStreamState();
        });

        FlowPane controlBar = new FlowPane(8, 8,
                recordBtn, markBtn, snapBtn, autoJankSnapCheck, cellMultBtn, rateSeg, customHzBox, toggleBtn);
        controlBar.setAlignment(Pos.CENTER_LEFT);
        controlBar.getStyleClass().add("wb-card-compact");
        controlBar.setMinWidth(0);

        recordStatusBanner.getStyleClass().add("wb-status-banner");
        recordStatusBanner.setMaxWidth(Double.MAX_VALUE);
        recordStatusBanner.setWrapText(true);
        recordStatusBanner.setVisible(false);
        recordStatusBanner.setManaged(false);

        // Hero Bento Card: 4 列 KPI + 专业流畅度遥测条 + 4 视角流光曲线图
        GridPane kpiStrip = equalColumnsGrid(4, 0, 0);

        cpuVal.getStyleClass().add("wb-orion-kpi-value");
        cpuBadge.getStyleClass().add("wb-orion-delta-neutral");
        cpuSub.getStyleClass().add("wb-orion-kpi-sub");
        HBox cpuMeta = new HBox(7, cpuBadge, cpuSub);
        cpuMeta.setAlignment(Pos.CENTER_LEFT);
        kpiStrip.add(buildKpiColumn(new Label("CPU 总负载"), cpuVal, cpuMeta, false), 0, 0);

        gpuVal.getStyleClass().add("wb-orion-kpi-value");
        gpuSub.getStyleClass().add("wb-orion-kpi-sub");
        kpiStrip.add(buildKpiColumn(new Label("GPU 占用"), gpuVal, gpuSub, true), 1, 0);

        tempVal.getStyleClass().add("wb-orion-kpi-value");
        tempSub.getStyleClass().add("wb-orion-kpi-sub");
        kpiStrip.add(buildKpiColumn(new Label("核心温度"), tempVal, tempSub, true), 2, 0);

        powerVal.getStyleClass().add("wb-orion-kpi-value");
        powerBadge.getStyleClass().add("wb-orion-delta-neutral");
        kpiStrip.add(buildKpiColumn(powerCaption, powerVal, powerBadge, true), 3, 0);

        // 专业流畅度与进程摘要条
        for (Label l : List.of(fluencyFpsLbl, fluencyLow1Lbl, fluencyFtLbl, fluencyJankLbl, fluencyAppLbl, fluencyNetLbl)) {
            l.getStyleClass().add("wb-mono-sub");
            l.setStyle("-fx-font-size: 11.5px;");
        }
        throttlePill.getStyleClass().add("wb-orion-delta-hot");
        throttlePill.setVisible(false);
        throttlePill.setManaged(false);

        FlowPane fluencyStrip = new FlowPane(16, 6,
                fluencyFpsLbl, fluencyLow1Lbl, fluencyFtLbl, fluencyJankLbl, fluencyAppLbl, fluencyNetLbl, throttlePill);
        fluencyStrip.setAlignment(Pos.CENTER_LEFT);
        fluencyStrip.setPadding(new Insets(10, 4, 2, 4));
        fluencyStrip.setStyle("-fx-border-color: rgba(148,163,184,0.14) transparent transparent transparent; -fx-border-width: 1 0 0 0;");

        // 4 视角曲线切换
        HBox lensBar = new HBox(2,
                makeLensBtn(ChartLens.OVERVIEW, "综合流光"),
                makeLensBtn(ChartLens.FLUENCY, "帧率 & 耗时"),
                makeLensBtn(ChartLens.POWER_TEMP, "功耗 & 温度"),
                makeLensBtn(ChartLens.NET_MEM, "网络 & 内存"));
        lensBar.getStyleClass().add("wb-seg-bar");
        lensBar.setMaxWidth(Region.USE_PREF_SIZE);

        chartLensStack.getChildren().setAll(overviewChart);
        chartLensStack.setMinSize(0, 232);
        switchChartLens(ChartLens.OVERVIEW);

        VBox heroCard = new VBox(10, kpiStrip, fluencyStrip, lensBar, chartLensStack);
        heroCard.getStyleClass().add("wb-card");
        heroCard.setMinWidth(0);

        // 底部无边框 4×2 物理核心矩阵
        coreTitle.getStyleClass().add("wb-card-title");
        coreSectionHint.getStyleClass().add("wb-hint");
        Region coreSp = new Region();
        HBox.setHgrow(coreSp, Priority.ALWAYS);
        HBox coreHeader = new HBox(10, coreTitle, coreSp, coreSectionHint);
        coreHeader.setAlignment(Pos.CENTER_LEFT);

        VBox coreCard = new VBox(16, coreHeader, coreGrid);
        coreCard.getStyleClass().add("wb-card");
        coreCard.setMinWidth(0);

        VBox scrollContent = new VBox(13, controlBar, recordStatusBanner, heroCard, coreCard);
        scrollContent.setPadding(new Insets(0, 2, 16, 0));
        scrollContent.setMinWidth(0);
        ScrollPane scroll = new ScrollPane(scrollContent);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("wb-scroll");
        return scroll;
    }

    private Button makeLensBtn(ChartLens lens, String text) {
        Button b = new Button(text);
        b.getStyleClass().add("wb-seg-btn");
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setOnAction(e -> switchChartLens(lens));
        lensButtons.put(lens, b);
        return b;
    }

    private void switchChartLens(ChartLens lens) {
        for (var e : lensButtons.entrySet()) {
            e.getValue().getStyleClass().remove("wb-seg-btn-active");
            if (e.getKey() == lens) {
                e.getValue().getStyleClass().add("wb-seg-btn-active");
            }
        }
        RealtimeChartCanvas target = switch (lens) {
            case FLUENCY -> fluencyChart;
            case POWER_TEMP -> powerTempChart;
            case NET_MEM -> netMemChart;
            default -> overviewChart;
        };
        chartLensStack.getChildren().setAll(target);
    }

    // ==================== Tab 2: 前台应用深度剖析 & Top 进程榜单 ====================

    private Node buildProcessesTab() {
        Label fgTitle = new Label("前台目标应用深度剖析（Android 自动追踪）");
        fgTitle.getStyleClass().add("wb-card-title");
        GridPane fgGrid = equalColumnsGrid(5, 10, 6);
        fgGrid.add(miniKvTile("当前前台包名", fgPkgVal), 0, 0);
        fgGrid.add(miniKvTile("总物理内存 (PSS)", fgPssVal), 1, 0);
        fgGrid.add(miniKvTile("Native Heap", fgNativeVal), 2, 0);
        fgGrid.add(miniKvTile("Graphics 显存", fgGraphicsVal), 3, 0);
        fgGrid.add(miniKvTile("整机实时网速", fgNetVal), 4, 0);

        VBox fgCard = new VBox(12, fgTitle, fgGrid);
        fgCard.getStyleClass().add("wb-card");

        Label topTitle = new Label("实时高负载进程 Top 10（每 3 秒低开销刷新）");
        topTitle.getStyleClass().add("wb-card-title");

        TableView<HardwareSnapshot.ProcessStat> procTable = new TableView<>(topProcessItems);
        procTable.getStyleClass().add("wb-orion-table");
        procTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        procTable.setPlaceholder(new Label("等待 Android 设备上报实时进程列表…"));
        VBox.setVgrow(procTable, Priority.ALWAYS);

        TableColumn<HardwareSnapshot.ProcessStat, String> pidCol = new TableColumn<>("PID");
        pidCol.setPrefWidth(80);
        pidCol.setMaxWidth(95);
        pidCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().pid())));

        TableColumn<HardwareSnapshot.ProcessStat, String> nameCol = new TableColumn<>("进程 / 应用包名");
        nameCol.setPrefWidth(360);
        nameCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().name()));

        TableColumn<HardwareSnapshot.ProcessStat, String> cpuCol = new TableColumn<>("CPU 占用");
        cpuCol.setPrefWidth(110);
        cpuCol.setStyle("-fx-alignment: CENTER-RIGHT;");
        cpuCol.setCellValueFactory(c -> new SimpleStringProperty(String.format("%.1f%%", c.getValue().cpuPercent())));

        TableColumn<HardwareSnapshot.ProcessStat, String> rssCol = new TableColumn<>("物理内存 (RSS)");
        rssCol.setPrefWidth(130);
        rssCol.setStyle("-fx-alignment: CENTER-RIGHT;");
        rssCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().rssText()));

        procTable.getColumns().setAll(List.of(pidCol, nameCol, cpuCol, rssCol));

        VBox procCard = new VBox(12, topTitle, procTable);
        procCard.getStyleClass().add("wb-card");
        VBox.setVgrow(procCard, Priority.ALWAYS);

        VBox root = new VBox(14, fgCard, procCard);
        root.setMinSize(0, 0);
        return root;
    }

    private VBox miniKvTile(String caption, Label valLbl) {
        Label cap = new Label(caption);
        cap.getStyleClass().add("wb-kv-label");
        valLbl.getStyleClass().add("wb-kv-val");
        valLbl.setMinWidth(0);
        VBox tile = new VBox(4, cap, valLbl);
        tile.getStyleClass().add("wb-kv-tile");
        tile.setMinWidth(0);
        return tile;
    }

    // ==================== Tab 3: 历史评测报告库 ====================

    private Node buildReportsTab() {
        reportsCountHint.getStyleClass().add("wb-card-title");
        Button refreshBtn = new Button("刷新列表");
        refreshBtn.getStyleClass().add("wb-btn-secondary");
        refreshBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshBtn.setMinWidth(Region.USE_PREF_SIZE);
        refreshBtn.setOnAction(e -> refreshSavedReportsAsync());

        Button openDirBtn = new Button("打开归档目录");
        openDirBtn.getStyleClass().add("wb-btn-soft");
        openDirBtn.setGraphic(UiIcons.stroke(UiIcons.EXTERNAL, 12, "#a5b4fc"));
        openDirBtn.setMinWidth(Region.USE_PREF_SIZE);
        openDirBtn.setOnAction(e -> openLocalPath(reportStore.directory()));

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(10, reportsCountHint, sp, refreshBtn, openDirBtn);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("wb-card-compact");

        reportsListBox.setPadding(new Insets(2, 2, 16, 0));
        ScrollPane scroll = new ScrollPane(reportsListBox);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        return new VBox(12, top, scroll);
    }

    private void refreshSavedReportsAsync() {
        Thread t = new Thread(() -> {
            List<PerfSession> list = reportStore.listAll();
            Platform.runLater(() -> {
                cachedReports = list;
                Button rTab = mainTabButtons.get(MainTab.REPORTS);
                if (rTab != null) {
                    rTab.setText(list.isEmpty() ? "历史报告" : "历史报告 (" + list.size() + ")");
                }
                renderReportsList();
                refreshCompareCombos();
            });
        }, "load-perf-reports");
        t.setDaemon(true);
        t.start();
    }

    private void renderReportsList() {
        reportsListBox.getChildren().clear();
        reportsCountHint.setText(cachedReports.isEmpty()
                ? "暂无历史评测报告 · 请在「实时遥测」点击「● 开始录制」生成专业报告"
                : "共归档 " + cachedReports.size() + " 份性能评测报告（点击即可导出交互 HTML / 评测长图 / CSV 或做 A/B 对比）");

        if (cachedReports.isEmpty()) {
            Label empty = new Label("录制一次游戏或日常使用过程，即可自动计算 Avg FPS、1% Low、Jank、每瓦能效与温控降频，并生成离线交互式 HTML 报告与一图流评测长图。");
            empty.getStyleClass().add("wb-hint");
            empty.setWrapText(true);
            VBox card = new VBox(empty);
            card.getStyleClass().add("wb-card");
            reportsListBox.getChildren().add(card);
            return;
        }

        for (PerfSession session : cachedReports) {
            PerfAnalytics.PerfSummary sum = PerfAnalytics.summarize(session);

            Label gradeLbl = new Label(sum.grade());
            gradeLbl.setStyle("-fx-font-size: 20px; -fx-font-weight: 900; -fx-text-fill: #a5b4fc; "
                    + "-fx-background-color: rgba(99,102,241,0.20); -fx-border-color: rgba(129,140,248,0.36); "
                    + "-fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 6 12 6 12;");
            gradeLbl.setMinWidth(Region.USE_PREF_SIZE);

            Label titleLbl = new Label(session.title());
            titleLbl.getStyleClass().add("wb-device-name");
            Label metaLbl = new Label(session.deviceName() + " · " + session.socInfo()
                    + " · 时长 " + String.format("%.0fs", sum.durationSec()) + " · " + session.formattedStartTime());
            metaLbl.getStyleClass().add("wb-mono-sub");
            Label verdictLbl = new Label(sum.verdict());
            verdictLbl.getStyleClass().add("wb-body-text");
            verdictLbl.setWrapText(true);

            VBox infoCol = new VBox(3, titleLbl, metaLbl, verdictLbl);
            infoCol.setMinWidth(0);
            HBox.setHgrow(infoCol, Priority.ALWAYS);

            HBox topRow = new HBox(14, gradeLbl, infoCol);
            topRow.setAlignment(Pos.CENTER_LEFT);

            FlowPane pills = new FlowPane(8, 6,
                    statPill("均帧 " + fmtStat(sum.avgFps(), " FPS"), "wb-orion-delta-good"),
                    statPill("1% Low " + fmtStat(sum.fps1PercentLow(), " FPS"), "wb-pill-harmony"),
                    statPill("Jank " + sum.jankCount() + "/" + sum.bigJankCount(),
                            sum.bigJankCount() > 0 ? "wb-orion-delta-hot" : "wb-orion-delta-neutral"),
                    statPill("功耗 " + fmtStat(sum.avgPowerWatts(), " W"), "wb-orion-delta-warn"),
                    statPill("能效 " + fmtStat(sum.fpsPerWatt(), " FPS/W"), "wb-orion-delta-neutral"),
                    statPill("峰值 " + fmtStat(sum.peakCpuTempC(), "°C"), "wb-orion-delta-neutral"));

            Button htmlBtn = new Button("交互 HTML 报告");
            htmlBtn.getStyleClass().add("wb-btn-primary");
            htmlBtn.setMinWidth(Region.USE_PREF_SIZE);
            htmlBtn.setOnAction(e -> exportAndOpen(session, "html"));

            Button pngBtn = new Button("生成评测长图");
            pngBtn.getStyleClass().add("wb-btn-soft");
            pngBtn.setMinWidth(Region.USE_PREF_SIZE);
            pngBtn.setOnAction(e -> exportAndOpen(session, "png"));

            Button csvBtn = new Button("导出 CSV");
            csvBtn.getStyleClass().add("wb-btn-secondary");
            csvBtn.setMinWidth(Region.USE_PREF_SIZE);
            csvBtn.setOnAction(e -> exportAndOpen(session, "csv"));

            Button cmpABtn = new Button("设为对比 A");
            cmpABtn.getStyleClass().add("wb-btn-secondary");
            cmpABtn.setMinWidth(Region.USE_PREF_SIZE);
            cmpABtn.setOnAction(e -> {
                compareACombo.setValue(session);
                switchMainTab(MainTab.COMPARE);
                renderCompareView();
            });

            Button cmpBBtn = new Button("设为对比 B");
            cmpBBtn.getStyleClass().add("wb-btn-secondary");
            cmpBBtn.setMinWidth(Region.USE_PREF_SIZE);
            cmpBBtn.setOnAction(e -> {
                compareBCombo.setValue(session);
                switchMainTab(MainTab.COMPARE);
                renderCompareView();
            });

            Button delBtn = new Button("删除");
            delBtn.getStyleClass().add("wb-btn-danger");
            delBtn.setMinWidth(Region.USE_PREF_SIZE);
            delBtn.setOnAction(e -> {
                reportStore.delete(session.id());
                refreshSavedReportsAsync();
            });

            FlowPane actionRow = new FlowPane(8, 8, htmlBtn, pngBtn, csvBtn, cmpABtn, cmpBBtn, delBtn);

            VBox card = new VBox(10, topRow, pills, actionRow);
            card.getStyleClass().add("wb-card");
            reportsListBox.getChildren().add(card);
        }
    }

    private Label statPill(String text, String styleClass) {
        Label l = new Label(text);
        l.getStyleClass().add(styleClass);
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    private void exportAndOpen(PerfSession session, String format) {
        Thread t = new Thread(() -> {
            try {
                Path exportDir = Path.of(System.getProperty("user.home"), "Downloads", "UniLink", "Reports");
                String base = session.id();
                Path out = switch (format) {
                    case "png" -> PerfReportExporter.exportSummaryPng(session, exportDir.resolve(base + ".png"));
                    case "csv" -> PerfReportExporter.exportCsv(session, exportDir.resolve(base + ".csv"));
                    default -> PerfReportExporter.exportHtml(session, exportDir.resolve(base + ".html"));
                };
                Platform.runLater(() -> showRecordBanner("已生成报告并打开：" + out));
                openLocalPath(out);
            } catch (Exception ex) {
                Platform.runLater(() -> showRecordBanner("导出报告失败：" + ex.getMessage()));
            }
        }, "export-perf-report");
        t.setDaemon(true);
        t.start();
    }

    // ==================== Tab 4: A/B 双报告横向对比 ====================

    private Node buildCompareTab() {
        StringConverter<PerfSession> conv = new StringConverter<>() {
            @Override
            public String toString(PerfSession s) {
                return s == null ? "" : s.title() + " (" + s.formattedStartTime() + ")";
            }

            @Override
            public PerfSession fromString(String s) {
                return null;
            }
        };
        compareACombo.setPromptText("选择基线报告 A");
        compareACombo.setPrefWidth(250);
        compareACombo.setConverter(conv);
        compareACombo.setOnAction(e -> renderCompareView());

        compareBCombo.setPromptText("选择对比报告 B");
        compareBCombo.setPrefWidth(250);
        compareBCombo.setConverter(conv);
        compareBCombo.setOnAction(e -> renderCompareView());

        exportCompareHtmlBtn.getStyleClass().add("wb-btn-primary");
        exportCompareHtmlBtn.setMinWidth(Region.USE_PREF_SIZE);
        exportCompareHtmlBtn.setDisable(true);
        exportCompareHtmlBtn.setOnAction(e -> exportCompareHtmlAsync());

        Label vsLbl = new Label("VS");
        vsLbl.getStyleClass().add("wb-card-title");
        FlowPane pickerBar = new FlowPane(10, 8, compareACombo, vsLbl, compareBCombo, exportCompareHtmlBtn);
        pickerBar.setAlignment(Pos.CENTER_LEFT);
        pickerBar.getStyleClass().add("wb-card-compact");

        compareVerdictBanner.getStyleClass().add("wb-status-banner");
        compareVerdictBanner.setMaxWidth(Double.MAX_VALUE);
        compareVerdictBanner.setWrapText(true);

        VBox content = new VBox(12, pickerBar, compareVerdictBanner, compareDeltaGrid);
        content.setPadding(new Insets(0, 2, 16, 0));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("wb-scroll");
        return scroll;
    }

    private void refreshCompareCombos() {
        PerfSession prevA = compareACombo.getValue();
        PerfSession prevB = compareBCombo.getValue();
        compareACombo.getItems().setAll(cachedReports);
        compareBCombo.getItems().setAll(cachedReports);
        if (prevA != null) {
            cachedReports.stream().filter(r -> r.id().equals(prevA.id())).findFirst().ifPresent(compareACombo::setValue);
        } else if (cachedReports.size() >= 2) {
            compareACombo.setValue(cachedReports.get(1));
        }
        if (prevB != null) {
            cachedReports.stream().filter(r -> r.id().equals(prevB.id())).findFirst().ifPresent(compareBCombo::setValue);
        } else if (!cachedReports.isEmpty()) {
            compareBCombo.setValue(cachedReports.get(0));
        }
        renderCompareView();
    }

    private void renderCompareView() {
        compareDeltaGrid.getChildren().clear();
        PerfSession a = compareACombo.getValue();
        PerfSession b = compareBCombo.getValue();
        boolean ready = a != null && b != null;
        exportCompareHtmlBtn.setDisable(!ready);
        if (!ready) {
            compareVerdictBanner.setText("请先在「实时遥测」至少录制 2 次测试会话，然后在上方选择基线 A 与对比 B 进行横向对比。");
            return;
        }
        PerfAnalytics.CompareResult cmp = PerfAnalytics.compare(a, b);
        compareVerdictBanner.setText("🏆 " + cmp.headlineVerdict());

        List<PerfAnalytics.MetricDelta> list = cmp.deltas();
        for (int i = 0; i < list.size(); i++) {
            PerfAnalytics.MetricDelta d = list.get(i);
            Label cap = new Label(d.metricName());
            cap.getStyleClass().add("wb-orion-kpi-label");

            String valLine = fmtStat(d.valueA(), d.unit()) + "  →  " + fmtStat(d.valueB(), d.unit());
            Label vals = new Label(valLine);
            vals.getStyleClass().add("wb-card-title");
            vals.setStyle("-fx-font-size: 16px;");

            Label deltaPill = new Label(d.formattedDelta());
            if (Double.isNaN(d.delta()) || Math.abs(d.delta()) < 0.05) {
                deltaPill.getStyleClass().add("wb-orion-delta-neutral");
            } else {
                deltaPill.getStyleClass().add(d.improved() ? "wb-orion-delta-good" : "wb-orion-delta-hot");
            }

            VBox card = new VBox(8, cap, vals, deltaPill);
            card.getStyleClass().add("wb-card");
            card.setMinWidth(0);
            compareDeltaGrid.add(card, i % 3, i / 3);
        }
    }

    private void exportCompareHtmlAsync() {
        PerfSession a = compareACombo.getValue();
        PerfSession b = compareBCombo.getValue();
        if (a == null || b == null) return;
        Thread t = new Thread(() -> {
            try {
                Path exportDir = Path.of(System.getProperty("user.home"), "Downloads", "UniLink", "Reports");
                Path out = PerfReportExporter.exportCompareHtml(a, b,
                        exportDir.resolve("compare_" + System.currentTimeMillis() + ".html"));
                Platform.runLater(() -> compareVerdictBanner.setText("已导出 A/B 对比 HTML 报告并打开：" + out));
                openLocalPath(out);
            } catch (Exception ex) {
                Platform.runLater(() -> compareVerdictBanner.setText("导出对比报告失败：" + ex.getMessage()));
            }
        }, "export-compare-html");
        t.setDaemon(true);
        t.start();
    }

    // ==================== 录制工作流 ====================

    private void toggleRecording() {
        PerfSession.Recorder existing = activeRecorder;
        if (existing == null) {
            DeviceInfo d = deviceCombo.getValue();
            if (d == null) {
                showRecordBanner("请先连接并选择一台设备后再开始录制");
                return;
            }
            if (paused) {
                paused = false;
                toggleBtn.setGraphic(UiIcons.stroke(UiIcons.PAUSE, 13, "#8a94a6"));
                updateStreamState();
            }
            activeRecorder = new PerfSession.Recorder(
                    d.displayName(), d.serial(), d.platform().name(), selectedHz, powerMultiplier);
            liveSessionJanks = 0;
            liveSessionBigJanks = 0;
            recordBtn.getStyleClass().remove("wb-btn-primary");
            recordBtn.getStyleClass().add("wb-btn-danger");
            recordBtn.setText("■ 停止并出报告 · 00:00");
            markBtn.setDisable(false);
            snapBtn.setDisable(false);
            showRecordBanner("● 正在录制性能评测会话（" + d.displayName() + "）· 过程中可随时点击「打标」或「抓拍」，停止后自动生成专业报告");
        } else {
            activeRecorder = null;
            recordBtn.getStyleClass().remove("wb-btn-danger");
            recordBtn.getStyleClass().add("wb-btn-primary");
            recordBtn.setText("● 开始录制");
            markBtn.setDisable(true);
            snapBtn.setDisable(true);

            PerfSession session = existing.finish(null);
            Thread saveThread = new Thread(() -> {
                try {
                    reportStore.save(session);
                    PerfAnalytics.PerfSummary sum = PerfAnalytics.summarize(session);
                    Platform.runLater(() -> {
                        showRecordBanner("✅ 录制完成（评分 " + sum.grade() + " · " + sum.verdict()
                                + "）· 已归档至「历史报告」，支持导出 HTML / PNG / CSV");
                        refreshSavedReportsAsync();
                        promptOpenFinishedReport(session, sum);
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> showRecordBanner("保存性能报告失败：" + ex.getMessage()));
                }
            }, "save-perf-session");
            saveThread.setDaemon(true);
            saveThread.start();
        }
    }

    private void promptOpenFinishedReport(PerfSession session, PerfAnalytics.PerfSummary sum) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        if (getScene() != null && getScene().getWindow() != null) {
            alert.initOwner(getScene().getWindow());
        }
        alert.setTitle("性能评测报告已生成");
        alert.setHeaderText("综合评级：" + sum.grade() + "  ·  " + session.title());
        alert.setContentText(sum.verdict() + "\n\n是否立即在浏览器打开交互式 HTML 专业报告？");
        ButtonType openHtml = new ButtonType("打开 HTML 报告");
        ButtonType openPng = new ButtonType("生成评测长图 PNG");
        ButtonType later = ButtonType.CLOSE;
        alert.getButtonTypes().setAll(openHtml, openPng, later);
        Optional<ButtonType> res = alert.showAndWait();
        if (res.isPresent()) {
            if (res.get() == openHtml) exportAndOpen(session, "html");
            else if (res.get() == openPng) exportAndOpen(session, "png");
        }
    }

    private void promptAddManualMarker() {
        PerfSession.Recorder rec = activeRecorder;
        if (rec == null) return;
        TextInputDialog dlg = new TextInputDialog("团战开始");
        if (getScene() != null && getScene().getWindow() != null) {
            dlg.initOwner(getScene().getWindow());
        }
        dlg.setTitle("添加时间轴事件标签");
        dlg.setHeaderText("在录制第 " + String.format("%.1f", rec.elapsedSec()) + " 秒插入标签");
        dlg.setContentText("标签名称:");
        dlg.showAndWait().ifPresent(txt -> {
            if (!txt.isBlank()) {
                rec.addMarker("MANUAL", txt.trim(), "用户手动打标", "");
                showRecordBanner("🏷 已打标 [" + txt.trim() + "] @ " + String.format("%.1fs", rec.elapsedSec()));
            }
        });
    }

    private void captureScreenshotMarkerAsync(String type, String label, String detail) {
        PerfSession.Recorder rec = activeRecorder;
        DeviceInfo d = deviceCombo.getValue();
        if (rec == null || d == null) return;
        Thread t = new Thread(() -> {
            byte[] jpg = screenCapturer.apply(d);
            String b64 = (jpg != null && jpg.length > 0) ? Base64.getEncoder().encodeToString(jpg) : "";
            rec.addMarker(type, label, detail, b64);
            Platform.runLater(() -> showRecordBanner(
                    ("BIG_JANK".equals(type) ? "⚡ 检测到严重卡顿并已自动抓拍画面" : "📷 已抓拍当前画面并挂入报告时间轴")
                            + " @ " + String.format("%.1fs", rec.elapsedSec())));
        }, "perf-snap-marker");
        t.setDaemon(true);
        t.start();
    }

    private void showRecordBanner(String msg) {
        recordStatusBanner.setText(msg);
        recordStatusBanner.setVisible(true);
        recordStatusBanner.setManaged(true);
    }

    // ==================== 实时采样渲染 ====================

    private void renderSnapshot(HardwareSnapshot s) {
        String soc = s.socInfo() == null ? "" : s.socInfo().trim();
        String fgShort = s.foregroundPackage().isBlank() ? ""
                : " · 前台: " + s.foregroundPackage().substring(s.foregroundPackage().lastIndexOf('.') + 1);
        pageSubtitle.setText((soc.isEmpty() ? "Real-time Telemetry" : "Real-time Telemetry · " + soc) + fgShort);

        // 若正在录制，写入会话并检测 BigJank 自动抓拍
        PerfSession.Recorder rec = activeRecorder;
        if (rec != null) {
            boolean hitBigJank = rec.record(s);
            int sec = (int) Math.round(rec.elapsedSec());
            recordBtn.setText(String.format("■ 停止并出报告 · %02d:%02d", sec / 60, sec % 60));
            if (hitBigJank && autoJankSnapCheck.isSelected()) {
                long now = System.currentTimeMillis();
                if (now - lastAutoSnapMs > 6_000) {
                    lastAutoSnapMs = now;
                    captureScreenshotMarkerAsync("BIG_JANK", "严重卡顿 BigJank",
                            String.format("单帧峰值 %.1f ms · FPS %.1f", s.frameTimeMaxMs(), s.fps()));
                }
            }
        }

        // 维护近期滚动帧耗时窗口（实时算 1% Low）
        for (Double ft : s.frameTimesMs()) {
            recentFrameTimes.addLast(ft);
            while (recentFrameTimes.size() > 300) recentFrameTimes.removeFirst();
        }
        if (s.fps() > 0) {
            recentFpsWindow.addLast(s.fps());
            while (recentFpsWindow.size() > 80) recentFpsWindow.removeFirst();
        }
        liveSessionJanks += s.jankCount();
        liveSessionBigJanks += s.bigJankCount();

        // 1. CPU 总负载 + 温控降频提示
        double cpu = s.totalCpuPercent();
        cpuVal.setText(String.format("%.1f%%", cpu));
        if (s.thermalThrottled()) {
            cpuBadge.setText("🔥 温控限频");
            setDeltaTone(cpuBadge, "wb-orion-delta-hot");
        } else if (cpu >= 80) {
            cpuBadge.setText("↑ 高负载");
            setDeltaTone(cpuBadge, "wb-orion-delta-hot");
        } else if (cpu >= 50) {
            cpuBadge.setText("↗ 中载");
            setDeltaTone(cpuBadge, "wb-orion-delta-warn");
        } else {
            cpuBadge.setText("↓ 正常");
            setDeltaTone(cpuBadge, "wb-orion-delta-good");
        }
        int peakMhz = s.peakCoreFreqMhz();
        cpuSub.setText(s.cores().size() + " 核" + (peakMhz > 0 ? String.format(" · %.2f GHz", peakMhz / 1000.0) : ""));

        // 2. GPU 占用
        if (s.gpuPercent() >= 0) {
            gpuVal.setText(String.format("%.1f%%", s.gpuPercent()));
        } else if (s.gpuMemBytes() > 0) {
            gpuVal.setText(String.format("%.0f MB", s.gpuMemBytes() / (1024.0 * 1024.0)));
        } else {
            gpuVal.setText(s.platform().name().equals("HARMONY") ? "未开放" : "—");
        }
        StringBuilder gSub = new StringBuilder();
        if (s.gpuMemBytes() > 0) gSub.append(String.format("显存 %.2f GB", s.gpuMemBytes() / (1024.0 * 1024.0 * 1024.0)));
        if (s.gpuFreqMhz() > 0) {
            if (!gSub.isEmpty()) gSub.append(" · ");
            gSub.append(s.gpuFreqMhz()).append(" MHz");
        }
        if (!Double.isNaN(s.gpuTempC())) {
            if (!gSub.isEmpty()) gSub.append(" · ");
            gSub.append(String.format("%.1f°C", s.gpuTempC()));
        }
        gpuSub.setText(gSub.isEmpty()
                ? (s.platform().name().equals("HARMONY") ? "鸿蒙未开放 GPU 节点" : "受系统权限限制") : gSub.toString());

        // 3. 核心温度 & 内存
        if (!Double.isNaN(s.cpuTempC())) tempVal.setText(String.format("%.1f°C", s.cpuTempC()));
        else if (!Double.isNaN(s.batteryTempC())) tempVal.setText(String.format("%.1f°C", s.batteryTempC()));
        else tempVal.setText("—");
        StringBuilder tSub = new StringBuilder();
        if (!Double.isNaN(s.batteryTempC())) tSub.append(String.format("电池 %.1f°C", s.batteryTempC()));
        if (s.memTotalKb() > 0) {
            if (!tSub.isEmpty()) tSub.append(" · ");
            tSub.append(String.format("内存 %.1f/%.1f GB", s.memUsedGb(), s.memTotalGb()));
        }
        tempSub.setText(tSub.isEmpty() ? "热区传感器待就绪" : tSub.toString());

        // 4. 功耗（应用双电芯校准倍率）& 能效
        double watts = Double.isNaN(s.powerWatts()) ? Double.NaN : Math.abs(s.powerWatts()) * powerMultiplier;
        String chargeState = s.chargeStateLabel() == null ? "" : s.chargeStateLabel();
        boolean charging = chargeState.contains("充");
        powerCaption.setText(charging ? "快充功率" : "整机功耗");
        if (!Double.isNaN(watts) && watts >= 0.05) {
            powerVal.setText(String.format("%.2f W", watts));
        } else if (s.batteryLevel() >= 0) {
            powerVal.setText(s.batteryLevel() + "%");
        } else {
            powerVal.setText("—");
        }
        StringBuilder pBadge = new StringBuilder();
        if (!charging && s.fps() > 0 && !Double.isNaN(watts) && watts > 0.2) {
            pBadge.append(String.format("⚡ %.1f FPS/W", s.fps() / watts));
            if (s.batteryLevel() >= 0) pBadge.append(" · ").append(s.batteryLevel()).append("%");
        } else {
            pBadge.append(charging ? "⚡ " : "● ").append(chargeState.isEmpty() ? "供电" : chargeState);
            if (s.batteryLevel() >= 0) pBadge.append(" ").append(s.batteryLevel()).append("%");
            if (!Double.isNaN(s.voltageV())) pBadge.append(String.format(" · %.2fV", s.voltageV()));
        }
        powerBadge.setText(pBadge.toString());
        setDeltaTone(powerBadge, charging ? "wb-orion-delta-good"
                : (s.batteryLevel() >= 0 && s.batteryLevel() <= 20 ? "wb-orion-delta-hot" : "wb-orion-delta-neutral"));

        // 5. 专业流畅度遥测条
        double liveLow1 = computeQuickLow1();
        fluencyFpsLbl.setText(s.fps() >= 0 ? String.format("FPS %.1f", s.fps()) : "FPS —");
        fluencyLow1Lbl.setText(!Double.isNaN(liveLow1) ? String.format("1%% Low %.1f", liveLow1) : "1% Low —");
        fluencyFtLbl.setText(s.frameTimeAvgMs() > 0
                ? String.format("帧耗时 %.1fms (峰 %.1f)", s.frameTimeAvgMs(), s.frameTimeMaxMs()) : "帧耗时 —");
        fluencyJankLbl.setText("Jank " + liveSessionJanks + " / Big " + liveSessionBigJanks);
        fluencyAppLbl.setText(s.appPssMb() > 0
                ? String.format("App PSS %.0f MB", s.appPssMb())
                : (s.foregroundPackage().isBlank() ? "前台 App —" : "App " + shortPkg(s.foregroundPackage())));
        fluencyNetLbl.setText(s.netRxKbps() >= 0
                ? String.format("网速 ↓%.0f / ↑%.0f KB/s", s.netRxKbps(), Math.max(0, s.netTxKbps())) : "网速 —");
        throttlePill.setVisible(s.thermalThrottled());
        throttlePill.setManaged(s.thermalThrottled());
        if (s.thermalThrottled()) {
            throttlePill.setText("🔥 " + s.thermalThrottleDetail());
        }

        // 6. 同步推送 4 个视角的流光曲线图
        String fpsBadge = s.fps() >= 0 ? String.format("%.0f FPS", s.fps())
                : (s.refreshRateHz() > 0 ? s.refreshRateHz() + " Hz" : "");
        overviewChart.setRightBadgeText(fpsBadge);
        double tempForChart = !Double.isNaN(s.cpuTempC()) ? s.cpuTempC() : s.batteryTempC();
        overviewChart.push(s.gpuPercent() >= 0 ? s.gpuPercent() : Double.NaN, cpu, tempForChart);

        fluencyChart.setRightBadgeText(!Double.isNaN(liveLow1) ? String.format("1%%L %.0f", liveLow1) : fpsBadge);
        fluencyChart.push(s.frameTimeAvgMs() > 0 ? s.frameTimeAvgMs() : Double.NaN, s.fps() >= 0 ? s.fps() : Double.NaN);

        powerTempChart.setRightBadgeText(!Double.isNaN(watts) ? String.format("%.1f W", watts) : "");
        powerTempChart.push(s.batteryTempC(), s.cpuTempC(), watts);

        netMemChart.setRightBadgeText(s.memTotalKb() > 0 ? String.format("%.1f GB", s.memUsedGb()) : "");
        netMemChart.push(s.memUsagePercent(),
                s.netTxKbps() >= 0 ? s.netTxKbps() : Double.NaN,
                s.netRxKbps() >= 0 ? s.netRxKbps() : Double.NaN);

        // 7. 无边框 4×2 物理核心矩阵
        int coreCount = s.cores().size();
        coreTitle.setText(coreCount > 0 ? "CPU 全物理核心矩阵 (" + coreCount + " Cores)" : "CPU 全物理核心矩阵");
        coreSectionHint.setText(s.thermalThrottled()
                ? "⚠️ 检测到温控限频：" + s.thermalThrottleDetail()
                : (coreCount > 0 ? "每核实时频率与独立负载" : "暂未读取到核心数据"));
        for (int idx = 0; idx < coreCount; idx++) {
            HardwareSnapshot.CoreStat c = s.cores().get(idx);
            CoreCell cell = coreCells.get(c.index());
            if (cell == null) {
                cell = createCoreCell(c.index());
                coreCells.put(c.index(), cell);
                coreGrid.add(cell.root(), idx % CORE_COLUMNS, idx / CORE_COLUMNS);
            }
            cell.update(c);
        }

        // 8. 刷新「进程榜单」Tab 数据
        fgPkgVal.setText(s.foregroundPackage().isBlank() ? "—" : s.foregroundPackage());
        fgPssVal.setText(s.appPssMb() > 0 ? String.format("%.1f MB", s.appPssMb()) : "—");
        fgNativeVal.setText(s.appNativeKb() > 0 ? String.format("%.1f MB", s.appNativeKb() / 1024.0) : "—");
        fgGraphicsVal.setText(s.appGraphicsKb() > 0 ? String.format("%.1f MB", s.appGraphicsKb() / 1024.0) : "—");
        fgNetVal.setText(s.netRxKbps() >= 0
                ? String.format("↓%.0f / ↑%.0f KB/s", s.netRxKbps(), Math.max(0, s.netTxKbps())) : "—");
        if (!s.topProcesses().isEmpty()) {
            topProcessItems.setAll(s.topProcesses());
        }
    }

    private double computeQuickLow1() {
        if (recentFrameTimes.size() >= 10) {
            List<Double> desc = new ArrayList<>(recentFrameTimes);
            desc.sort(java.util.Comparator.reverseOrder());
            int cnt = Math.max(1, (int) Math.ceil(desc.size() * 0.01));
            double sum = 0;
            for (int i = 0; i < cnt; i++) sum += desc.get(i);
            return sum > 0 ? Math.min(240.0, 1000.0 / (sum / cnt)) : Double.NaN;
        }
        if (!recentFpsWindow.isEmpty()) {
            List<Double> asc = new ArrayList<>(recentFpsWindow);
            asc.sort(java.util.Comparator.naturalOrder());
            return asc.get(0);
        }
        return Double.NaN;
    }

    // ==================== 公共生命周期与工具方法 ====================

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
        }
        updateStreamState();
    }

    public void setPageVisible(boolean visible) {
        this.pageVisible = visible;
        updateStreamState();
    }

    public void stop() {
        pageVisible = false;
        activeRecorder = null;
        stopStream();
    }

    private void onDeviceSwitched() {
        DeviceInfo d = deviceCombo.getValue();
        String sn = d == null ? null : d.serial();
        if (sn == null || !sn.equals(streamingSerial)) {
            stopStream();
            overviewChart.clear();
            fluencyChart.clear();
            powerTempChart.clear();
            netMemChart.clear();
            recentFrameTimes.clear();
            recentFpsWindow.clear();
            liveSessionJanks = 0;
            liveSessionBigJanks = 0;
            topProcessItems.clear();
            coreGrid.getChildren().clear();
            coreCells.clear();
            coreTitle.setText("CPU 全物理核心矩阵");
            pageSubtitle.setText("Real-time Telemetry");
        }
        updateStreamState();
    }

    private void styleSegBtn(Button btn, Runnable action) {
        btn.getStyleClass().add("wb-seg-btn");
        btn.setMinWidth(Region.USE_PREF_SIZE);
        btn.setOnAction(e -> action.run());
    }

    private void selectPresetHz(double hz, boolean isCustom) {
        this.customMode = isCustom;
        customHzBox.setVisible(isCustom);
        customHzBox.setManaged(isCustom);
        if (isCustom) {
            refreshRateButtons();
            customHzField.requestFocus();
            customHzField.selectAll();
            return;
        }
        this.selectedHz = hz;
        refreshRateButtons();
        updateStreamState();
    }

    private void refreshRateButtons() {
        setSegActive(hz1Btn, !customMode && Math.abs(selectedHz - 1.0) < 0.01);
        setSegActive(hz3Btn, !customMode && Math.abs(selectedHz - 3.0) < 0.01);
        setSegActive(hz5Btn, !customMode && Math.abs(selectedHz - 5.0) < 0.01);
        setSegActive(hzCustomBtn, customMode);
    }

    private static void setSegActive(Button btn, boolean active) {
        btn.getStyleClass().remove("wb-seg-btn-active");
        if (active) btn.getStyleClass().add("wb-seg-btn-active");
    }

    private void applyCustomHz() {
        String raw = customHzField.getText() == null ? "" : customHzField.getText().trim();
        try {
            double clamped = HardwareMonitorService.clampRefreshHz(Double.parseDouble(raw));
            selectedHz = clamped;
            customHzField.setText(formatHzNumber(clamped));
            hzCustomBtn.setText(formatHzNumber(clamped) + "Hz");
            updateStreamState();
        } catch (NumberFormatException ignored) {
            customHzField.setText(formatHzNumber(selectedHz));
        }
    }

    private void updateStreamState() {
        DeviceInfo d = deviceCombo.getValue();
        // 只要正在录制，即使切到其他标签也保持后台采样不中断！
        boolean shouldRun = (pageVisible || activeRecorder != null) && !paused && d != null;
        if (!shouldRun) {
            stopStream();
            if (d == null) setLiveState(false, "未连接设备");
            else if (paused) setLiveState(false, "已暂停");
            return;
        }
        if (activeStream != null && d.serial().equals(streamingSerial)
                && Math.abs(streamingHz - selectedHz) < 0.01) {
            return;
        }
        stopStream();
        streamingSerial = d.serial();
        streamingHz = selectedHz;
        setLiveState(true, "● LIVE · " + formatHzNumber(selectedHz) + "Hz");
        activeStream = streamStarter.start(d, selectedHz, snap -> Platform.runLater(() -> {
            if ((pageVisible || activeRecorder != null) && !paused && d.serial().equals(streamingSerial)) {
                renderSnapshot(snap);
            }
        }));
    }

    private void stopStream() {
        AutoCloseable s = activeStream;
        activeStream = null;
        streamingSerial = null;
        streamingHz = -1;
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private CoreCell createCoreCell(int index) {
        Label name = new Label("CORE " + index);
        name.getStyleClass().add("wb-orion-core-name");
        Label pct = new Label("0%");
        pct.getStyleClass().add("wb-orion-core-pct");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(6, name, sp, pct);
        top.setAlignment(Pos.CENTER_LEFT);

        DoubleProperty progress = new SimpleDoubleProperty(0.0);
        Region fill = new Region();
        fill.setMinHeight(6);
        fill.setPrefHeight(6);
        fill.setMaxHeight(6);
        fill.setMinWidth(0);

        StackPane track = new StackPane(fill);
        track.setAlignment(Pos.CENTER_LEFT);
        track.setMinSize(0, 6);
        track.setPrefSize(0, 6);
        track.setMaxSize(Double.MAX_VALUE, 6);
        track.getStyleClass().add("wb-orion-core-track");
        fill.prefWidthProperty().bind(track.widthProperty().multiply(progress));
        fill.maxWidthProperty().bind(track.widthProperty().multiply(progress));

        Label freq = new Label("—");
        freq.getStyleClass().add("wb-mono-sub");

        VBox box = new VBox(7, top, track, freq);
        box.setMinWidth(0);
        box.setMaxWidth(Double.MAX_VALUE);
        return new CoreCell(box, pct, fill, progress, freq);
    }

    private static VBox buildKpiColumn(Label caption, Label value, Node footer, boolean withDivider) {
        caption.getStyleClass().add("wb-orion-kpi-label");
        VBox col = new VBox(5, caption, value, footer);
        col.getStyleClass().add(withDivider ? "wb-orion-kpi-col-div" : "wb-orion-kpi-col");
        col.setMinWidth(0);
        col.setMaxWidth(Double.MAX_VALUE);
        return col;
    }

    private static GridPane equalColumnsGrid(int cols, double hgap, double vgap) {
        GridPane gp = new GridPane();
        gp.setHgap(hgap);
        gp.setVgap(vgap);
        gp.setMinWidth(0);
        gp.setMaxWidth(Double.MAX_VALUE);
        for (int i = 0; i < cols; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(100.0 / cols);
            cc.setFillWidth(true);
            cc.setHgrow(Priority.ALWAYS);
            gp.getColumnConstraints().add(cc);
        }
        return gp;
    }

    private static void setDeltaTone(Label pill, String toneClass) {
        pill.getStyleClass().removeAll(
                "wb-orion-delta-good", "wb-orion-delta-warn",
                "wb-orion-delta-hot", "wb-orion-delta-neutral");
        pill.getStyleClass().add(toneClass);
    }

    private void setLiveState(boolean live, String text) {
        livePill.getStyleClass().removeAll("wb-pill-live", "wb-pill-live-idle");
        livePill.getStyleClass().add(live ? "wb-pill-live" : "wb-pill-live-idle");
        livePill.setText(text);
    }

    private static String formatHzNumber(double hz) {
        return Math.abs(hz - Math.rint(hz)) < 0.01 ? String.format("%.0f", hz) : String.format("%.1f", hz);
    }

    private static String fmtStat(double v, String unit) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "—" : String.format(Locale.US, "%.1f%s", v, unit);
    }

    private static String shortPkg(String pkg) {
        int dot = pkg.lastIndexOf('.');
        return dot >= 0 && dot < pkg.length() - 1 ? pkg.substring(dot + 1) : pkg;
    }

    private static void openLocalPath(Path path) {
        try {
            if (Files.isDirectory(path) || !Files.exists(path)) {
                Files.createDirectories(path);
            }
            String cmd = com.hnscrcpy.util.Platform.isMac() ? "open"
                    : (com.hnscrcpy.util.Platform.isWindows() ? "explorer" : "xdg-open");
            new ProcessBuilder(cmd, path.toAbsolutePath().toString()).start();
        } catch (Exception ignored) {
        }
    }
}
