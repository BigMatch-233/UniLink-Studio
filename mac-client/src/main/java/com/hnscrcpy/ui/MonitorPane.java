package com.hnscrcpy.ui;

import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.monitor.HardwareMonitorService;
import com.hnscrcpy.monitor.HardwareSnapshot;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Sensei / iStat Menus 7 级硬件与实时性能遥测中心（支持 1/2/5/10Hz 预设与 0.5–20Hz 自定义流式刷新率）。
 */
public final class MonitorPane extends VBox {

    @FunctionalInterface
    public interface StreamStarter {
        AutoCloseable start(DeviceInfo device, double refreshHz, Consumer<HardwareSnapshot> onSnapshot);
    }

    private static final String PRESET_1HZ = "1 Hz · 省电";
    private static final String PRESET_2HZ = "2 Hz · 均衡";
    private static final String PRESET_5HZ = "5 Hz · 流畅";
    private static final String PRESET_10HZ = "10 Hz · 极速";
    private static final String PRESET_CUSTOM = "自定义 Hz…";
    private static final double CORE_BAR_WIDTH = 148.0;

    private final StreamStarter streamStarter;
    private final ComboBox<DeviceInfo> deviceCombo = new ComboBox<>();
    private final ComboBox<String> rateCombo = new ComboBox<>();
    private final TextField customHzField = new TextField("8");
    private final HBox customHzBox = new HBox(5);
    private final Button toggleBtn = new Button("暂停");
    private final Label livePill = new Label("等待设备");
    private final Label socBadge = new Label();

    // 4 个 Bento 遥测英雄卡
    private final Label cpuVal = new Label("—");
    private final Label cpuSub = new Label("等待采样");
    private final Region cpuMiniBar = new Region();
    private final Label gpuVal = new Label("—");
    private final Label gpuSub = new Label("等待采样");
    private final Region gpuMiniBar = new Region();
    private final Label battVal = new Label("—");
    private final Label battSub = new Label("等待采样");
    private final Region battMiniBar = new Region();
    private final Label memVal = new Label("—");
    private final Label memSub = new Label("等待采样");
    private final Region memMiniBar = new Region();

    // 双高对比实时曲线图
    private final RealtimeChartCanvas loadChart = new RealtimeChartCanvas(
            "CPU / GPU 实时负载 (%)", 0, 100, false,
            new RealtimeChartCanvas.SeriesSpec("CPU", Color.web("#818cf8"), "%"),
            new RealtimeChartCanvas.SeriesSpec("GPU", Color.web("#34d399"), "%"));

    private final RealtimeChartCanvas tempFpsChart = new RealtimeChartCanvas(
            "SoC 热区温度 (°C) & 屏幕帧率", 0, 100, true,
            new RealtimeChartCanvas.SeriesSpec("CPU温", Color.web("#fb923c"), "°C"),
            new RealtimeChartCanvas.SeriesSpec("电池温", Color.web("#c084fc"), "°C"),
            new RealtimeChartCanvas.SeriesSpec("FPS", Color.web("#38bdf8"), ""));

    private final FlowPane coreGrid = new FlowPane(10, 10);
    private final Label coreSectionHint = new Label("连接设备后实时呈现每一颗物理核心的频率与负载");
    private final Map<Integer, CoreChip> coreChips = new LinkedHashMap<>();

    private volatile AutoCloseable activeStream;
    private volatile String streamingSerial;
    private volatile double streamingHz = -1;
    private volatile double selectedHz = 5.0;
    private volatile boolean pageVisible;
    private volatile boolean paused;

    private record CoreChip(VBox root, Label pctLabel, Region fillBar, Label freqLabel) {
        void update(HardwareSnapshot.CoreStat c) {
            String fillCss;
            String textHex;
            if (c.usagePercent() >= 80) {
                fillCss = "linear-gradient(to right, #f97316, #ef4444)";
                textHex = "#f87171";
            } else if (c.usagePercent() >= 45) {
                fillCss = "linear-gradient(to right, #eab308, #f59e0b)";
                textHex = "#fbbf24";
            } else {
                fillCss = "linear-gradient(to right, #6366f1, #8b5cf6)";
                textHex = "#818cf8";
            }
            double frac = Math.max(0.0, Math.min(1.0, c.usagePercent() / 100.0));
            double fillW = frac <= 0.005 ? 0.0 : Math.max(4.0, CORE_BAR_WIDTH * frac);
            pctLabel.setText(String.format("%.0f%%", c.usagePercent()));
            pctLabel.setStyle("-fx-font-family: 'SF Mono', 'Menlo', monospace; -fx-font-size: 12px; "
                    + "-fx-font-weight: bold; -fx-text-fill: " + textHex + ";");
            fillBar.setPrefWidth(fillW);
            fillBar.setMaxWidth(fillW);
            fillBar.setStyle("-fx-background-color: " + fillCss + "; -fx-background-radius: 4;");
            freqLabel.setText(c.freqText());
        }
    }

    public MonitorPane(StreamStarter streamStarter) {
        this.streamStarter = streamStarter;
        setSpacing(14);
        setPadding(new Insets(22, 26, 18, 26));

        Label title = new Label("性能监控");
        title.getStyleClass().add("wb-page-title");
        Label sub = new Label("零开销内核直读遥测 · 每核频率与负载矩阵 · GPU 显存与热区曲线 · 多档刷新率调节");
        sub.getStyleClass().add("wb-page-sub");

        socBadge.getStyleClass().add("wb-mono-sub");
        Region headSp = new Region();
        HBox.setHgrow(headSp, Priority.ALWAYS);
        HBox titleRow = new HBox(12, new VBox(3, title, sub), headSp, socBadge);
        titleRow.setAlignment(Pos.CENTER_LEFT);

        deviceCombo.setPromptText("选择监控设备");
        deviceCombo.setPrefWidth(220);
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
        deviceCombo.setOnAction(e -> onDeviceSwitched());

        rateCombo.getItems().setAll(PRESET_1HZ, PRESET_2HZ, PRESET_5HZ, PRESET_10HZ, PRESET_CUSTOM);
        rateCombo.setValue(PRESET_5HZ);
        rateCombo.setPrefWidth(128);
        rateCombo.setOnAction(e -> onRatePresetChanged());

        customHzField.setPromptText("0.5-20");
        customHzField.setPrefWidth(58);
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
        toggleBtn.setGraphic(UiIcons.stroke(UiIcons.PAUSE, 12, "#94a3b8"));
        toggleBtn.setMinWidth(Region.USE_PREF_SIZE);
        toggleBtn.setOnAction(e -> {
            paused = !paused;
            toggleBtn.setText(paused ? "继续" : "暂停");
            toggleBtn.setGraphic(UiIcons.stroke(paused ? UiIcons.PLAY : UiIcons.PAUSE, 12, "#94a3b8"));
            updateStreamState();
        });

        livePill.getStyleClass().add("wb-pill-live");
        livePill.setMinWidth(Region.USE_PREF_SIZE);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox bar = new HBox(8, deviceCombo, rateCombo, customHzBox, toggleBtn, sp, livePill);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("wb-card-compact");

        GridPane kpiRow = equalColumnsGrid(4, 12);
        kpiRow.add(kpiCard("CPU 总负载", cpuVal, cpuSub, cpuMiniBar,
                UiIcons.CPU, "#818cf8", "rgba(99,102,241,0.16)"), 0, 0);
        kpiRow.add(kpiCard("GPU 引擎 / 显存", gpuVal, gpuSub, gpuMiniBar,
                UiIcons.GPU, "#34d399", "rgba(16,185,129,0.16)"), 1, 0);
        kpiRow.add(kpiCard("电池与充放功率", battVal, battSub, battMiniBar,
                UiIcons.ZAP, "#fbbf24", "rgba(245,158,11,0.16)"), 2, 0);
        kpiRow.add(kpiCard("运行内存与帧率", memVal, memSub, memMiniBar,
                UiIcons.GAUGE, "#c084fc", "rgba(192,132,252,0.16)"), 3, 0);

        GridPane chartRow = equalColumnsGrid(2, 12);
        chartRow.add(loadChart, 0, 0);
        chartRow.add(tempFpsChart, 1, 0);

        Label coreTitle = new Label("CPU 物理核心实时矩阵");
        coreTitle.getStyleClass().add("wb-card-title");
        coreSectionHint.getStyleClass().add("wb-hint");
        HBox coreHeader = new HBox(10,
                UiIcons.badge(UiIcons.CPU, 24, 13, "#818cf8", "rgba(99,102,241,0.16)", 7),
                coreTitle, coreSectionHint);
        coreHeader.setAlignment(Pos.CENTER_LEFT);

        coreGrid.setPrefWrapLength(700);
        VBox coreCard = new VBox(12, coreHeader, coreGrid);
        coreCard.getStyleClass().add("wb-card");
        coreCard.setMinWidth(0);

        VBox scrollContent = new VBox(13, kpiRow, chartRow, coreCard);
        scrollContent.setPadding(new Insets(0, 2, 14, 0));
        scrollContent.setMinWidth(0);
        ScrollPane scroll = new ScrollPane(scrollContent);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        getChildren().addAll(titleRow, bar, scroll);
    }

    private static GridPane equalColumnsGrid(int cols, double hgap) {
        GridPane gp = new GridPane();
        gp.setHgap(hgap);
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

    private VBox kpiCard(String caption, Label big, Label detail, Region miniFill,
                         String iconSvg, String accentHex, String badgeBg) {
        Label cap = new Label(caption);
        cap.getStyleClass().add("wb-kpi-caption");
        StackPane iconBadge = UiIcons.badge(iconSvg, 28, 14.5, accentHex, badgeBg, 8);
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(6, cap, sp, iconBadge);
        top.setAlignment(Pos.CENTER_LEFT);

        big.setStyle("-fx-font-size: 23px; -fx-font-weight: 800; -fx-text-fill: " + accentHex + ";");

        miniFill.setMinHeight(4);
        miniFill.setPrefHeight(4);
        miniFill.setMaxHeight(4);
        miniFill.setPrefWidth(0);
        miniFill.setMaxWidth(0);
        miniFill.setStyle("-fx-background-color: " + accentHex + "; -fx-background-radius: 2;");
        StackPane miniTrack = new StackPane(miniFill);
        miniTrack.setAlignment(Pos.CENTER_LEFT);
        miniTrack.setMinSize(0, 4);
        miniTrack.setPrefSize(0, 4);
        miniTrack.setMaxSize(Double.MAX_VALUE, 4);
        miniTrack.getStyleClass().add("wb-core-track");

        detail.getStyleClass().add("wb-kpi-detail");
        detail.setWrapText(true);

        VBox card = new VBox(7, top, big, miniTrack, detail);
        card.getStyleClass().add("wb-card");
        card.setMinWidth(0);
        card.setPrefWidth(0);
        card.setMaxWidth(Double.MAX_VALUE);
        return card;
    }

    private static void setMiniProgress(Region miniFill, double fraction) {
        double trackW = miniFill.getParent() instanceof Region p && p.getWidth() > 10 ? p.getWidth() : 0.0;
        if (trackW <= 0) {
            return;
        }
        double clamped = Math.max(0.0, Math.min(1.0, fraction));
        double w = clamped <= 0.005 ? 0.0 : Math.min(trackW, Math.max(4.0, trackW * clamped));
        miniFill.setMinWidth(0);
        miniFill.setPrefWidth(w);
        miniFill.setMaxWidth(w);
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
        }
        updateStreamState();
    }

    public void setPageVisible(boolean visible) {
        this.pageVisible = visible;
        updateStreamState();
    }

    public void stop() {
        pageVisible = false;
        stopStream();
    }

    private void onDeviceSwitched() {
        DeviceInfo d = deviceCombo.getValue();
        String sn = d == null ? null : d.serial();
        if (sn == null || !sn.equals(streamingSerial)) {
            stopStream();
            loadChart.clear();
            tempFpsChart.clear();
            coreGrid.getChildren().clear();
            coreChips.clear();
        }
        updateStreamState();
    }

    private void onRatePresetChanged() {
        String sel = rateCombo.getValue();
        boolean isCustom = PRESET_CUSTOM.equals(sel);
        customHzBox.setVisible(isCustom);
        customHzBox.setManaged(isCustom);
        if (isCustom) {
            customHzField.requestFocus();
            customHzField.selectAll();
            return;
        }
        selectedHz = switch (sel != null ? sel : PRESET_5HZ) {
            case PRESET_1HZ -> 1.0;
            case PRESET_2HZ -> 2.0;
            case PRESET_10HZ -> 10.0;
            default -> 5.0;
        };
        updateStreamState();
    }

    private void applyCustomHz() {
        String raw = customHzField.getText() == null ? "" : customHzField.getText().trim();
        try {
            double v = Double.parseDouble(raw);
            double clamped = HardwareMonitorService.clampRefreshHz(v);
            selectedHz = clamped;
            customHzField.setText(formatHzNumber(clamped));
            updateStreamState();
        } catch (NumberFormatException ignored) {
            customHzField.setText(formatHzNumber(selectedHz));
        }
    }

    private static String formatHzNumber(double hz) {
        return Math.abs(hz - Math.rint(hz)) < 0.01
                ? String.format("%.0f", hz)
                : String.format("%.1f", hz);
    }

    private void updateStreamState() {
        DeviceInfo d = deviceCombo.getValue();
        if (!pageVisible || paused || d == null) {
            stopStream();
            if (d == null) {
                livePill.setText("未连接设备");
            } else if (paused) {
                livePill.setText("已暂停");
            }
            return;
        }
        if (activeStream != null && d.serial().equals(streamingSerial)
                && Math.abs(streamingHz - selectedHz) < 0.01) {
            return;
        }
        stopStream();
        streamingSerial = d.serial();
        streamingHz = selectedHz;
        livePill.setText("● LIVE · " + formatHzNumber(selectedHz) + "Hz");
        activeStream = streamStarter.start(d, selectedHz, snap -> Platform.runLater(() -> {
            if (pageVisible && !paused && d.serial().equals(streamingSerial)) {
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

    private void renderSnapshot(HardwareSnapshot s) {
        socBadge.setText(s.socInfo());

        // 1. CPU
        cpuVal.setText(String.format("%.1f%%", s.totalCpuPercent()));
        setMiniProgress(cpuMiniBar, s.totalCpuPercent() / 100.0);
        int peakMhz = s.peakCoreFreqMhz();
        String cpuExtra = s.cores().size() + " 核";
        if (peakMhz > 0) {
            cpuExtra += String.format(" · 峰值 %.2f GHz", peakMhz / 1000.0);
        }
        if (!Double.isNaN(s.cpuTempC())) {
            cpuExtra += String.format(" · %.1f°C", s.cpuTempC());
        }
        cpuSub.setText(cpuExtra);

        // 2. GPU
        if (s.gpuPercent() >= 0) {
            gpuVal.setText(String.format("%.1f%%", s.gpuPercent()));
            setMiniProgress(gpuMiniBar, s.gpuPercent() / 100.0);
        } else if (s.gpuMemBytes() > 0) {
            gpuVal.setText(String.format("%.0f MB", s.gpuMemBytes() / (1024.0 * 1024.0)));
            setMiniProgress(gpuMiniBar, 0.35);
        } else {
            gpuVal.setText(s.platform().name().equals("HARMONY") ? "未开放" : "—");
            setMiniProgress(gpuMiniBar, 0.0);
        }
        StringBuilder gSub = new StringBuilder();
        if (s.gpuFreqMhz() > 0) {
            gSub.append(s.gpuFreqMhz()).append(" MHz");
        }
        if (s.gpuMemBytes() > 0) {
            if (!gSub.isEmpty()) gSub.append(" · ");
            gSub.append(String.format("显存 %.2f GB", s.gpuMemBytes() / (1024.0 * 1024.0 * 1024.0)));
        }
        if (!Double.isNaN(s.gpuTempC())) {
            if (!gSub.isEmpty()) gSub.append(" · ");
            gSub.append(String.format("%.1f°C", s.gpuTempC()));
        }
        gpuSub.setText(gSub.isEmpty()
                ? (s.platform().name().equals("HARMONY") ? "鸿蒙系统未开放 GPU 节点" : "受系统权限限制")
                : gSub.toString());

        // 3. Battery & Power
        String battHeadline = s.batteryLevel() >= 0 ? s.batteryLevel() + "%" : "—";
        if (!Double.isNaN(s.powerWatts())) {
            battHeadline += String.format(" · %.1fW", s.powerWatts());
        }
        battVal.setText(battHeadline);
        setMiniProgress(battMiniBar, s.batteryLevel() >= 0 ? s.batteryLevel() / 100.0 : 0.0);
        StringBuilder bSub = new StringBuilder(s.chargeStateLabel());
        if (!Double.isNaN(s.voltageV())) {
            bSub.append(String.format(" · %.2fV", s.voltageV()));
        }
        if (!Double.isNaN(s.currentMa())) {
            bSub.append(String.format(" · %.0fmA", Math.abs(s.currentMa())));
        }
        if (!Double.isNaN(s.batteryTempC())) {
            bSub.append(String.format(" · %.1f°C", s.batteryTempC()));
        }
        battSub.setText(bSub.toString());

        // 4. Memory & FPS
        if (s.memTotalKb() > 0) {
            memVal.setText(String.format("%.1f / %.1f GB", s.memUsedGb(), s.memTotalGb()));
            setMiniProgress(memMiniBar, s.memUsagePercent() / 100.0);
        } else {
            memVal.setText("—");
            setMiniProgress(memMiniBar, 0.0);
        }
        StringBuilder mSub = new StringBuilder(String.format("占用 %.0f%%", s.memUsagePercent()));
        if (s.fps() >= 0) {
            mSub.append(String.format(" · %.0f FPS", s.fps()));
        }
        if (s.refreshRateHz() > 0) {
            mSub.append(" · ").append(s.refreshRateHz()).append("Hz");
        }
        memSub.setText(mSub.toString());

        loadChart.push(s.totalCpuPercent(), s.gpuPercent() >= 0 ? s.gpuPercent() : Double.NaN);
        tempFpsChart.push(s.cpuTempC(), s.batteryTempC(), s.fps() >= 0 ? s.fps() : Double.NaN);

        coreSectionHint.setText(s.cores().isEmpty()
                ? "暂未读取到核心数据"
                : "共 " + s.cores().size() + " 颗物理核心 · 实时频率与独立负载");
        for (HardwareSnapshot.CoreStat c : s.cores()) {
            CoreChip chip = coreChips.get(c.index());
            if (chip == null) {
                chip = createCoreChip(c.index());
                coreChips.put(c.index(), chip);
                coreGrid.getChildren().add(chip.root());
            }
            chip.update(c);
        }
    }

    private CoreChip createCoreChip(int index) {
        Label idx = new Label("CORE " + index);
        idx.getStyleClass().add("wb-kpi-caption");
        Label pct = new Label("0%");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(4, idx, sp, pct);
        top.setAlignment(Pos.CENTER_LEFT);

        Region fill = new Region();
        fill.setMinHeight(6.5);
        fill.setPrefHeight(6.5);
        fill.setMaxHeight(6.5);
        fill.setPrefWidth(0);
        fill.setMaxWidth(0);

        StackPane track = new StackPane(fill);
        track.setAlignment(Pos.CENTER_LEFT);
        track.setMinSize(CORE_BAR_WIDTH, 6.5);
        track.setPrefSize(CORE_BAR_WIDTH, 6.5);
        track.setMaxSize(CORE_BAR_WIDTH, 6.5);
        track.getStyleClass().add("wb-core-track");

        Label freq = new Label("—");
        freq.getStyleClass().add("wb-mono-sub");

        VBox box = new VBox(6, top, track, freq);
        box.setPrefWidth(172);
        box.getStyleClass().add("wb-core-card");
        return new CoreChip(box, pct, fill, freq);
    }
}
