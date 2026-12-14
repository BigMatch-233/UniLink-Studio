package com.hnscrcpy.ui;

import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.monitor.HardwareMonitorService;
import com.hnscrcpy.monitor.HardwareSnapshot;
import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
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
 * Orion 风格硬件与实时性能遥测中心（支持 1/3/5Hz 快捷分段与 0.5–20Hz 自定义刷新率）。
 */
public final class MonitorPane extends VBox {

    @FunctionalInterface
    public interface StreamStarter {
        AutoCloseable start(DeviceInfo device, double refreshHz, Consumer<HardwareSnapshot> onSnapshot);
    }

    private static final int CORE_COLUMNS = 4;

    private final StreamStarter streamStarter;
    private final Label pageSubtitle = new Label("Real-time Telemetry");
    private final ComboBox<DeviceInfo> deviceCombo = new ComboBox<>();
    private final Button hz1Btn = new Button("1Hz");
    private final Button hz3Btn = new Button("3Hz");
    private final Button hz5Btn = new Button("5Hz");
    private final Button hzCustomBtn = new Button("自定义");
    private final TextField customHzField = new TextField("10");
    private final HBox customHzBox = new HBox(5);
    private final Button toggleBtn = new Button("暂停");
    private final Label livePill = new Label("等待设备");

    // 4 列 Orion 遥测英雄 KPI（位于同一 Bento 卡片顶部）
    private final Label cpuVal = new Label("—");
    private final Label cpuBadge = new Label("待采样");
    private final Label cpuSub = new Label("等待连接");

    private final Label gpuVal = new Label("—");
    private final Label gpuSub = new Label("等待采样");

    private final Label tempVal = new Label("—");
    private final Label tempSub = new Label("等待采样");

    private final Label powerCaption = new Label("快充功率");
    private final Label powerVal = new Label("—");
    private final Label powerBadge = new Label("等待采样");

    // 单一全宽 Orion 流光分层曲线图（嵌入 Hero 卡片下半部）
    private final RealtimeChartCanvas heroChart = new RealtimeChartCanvas(
            "", true,
            new RealtimeChartCanvas.SeriesSpec(
                    "GPU Active", Color.web("#38bdf8"), Color.web("#6366f1"), "%", 0, 100, false),
            new RealtimeChartCanvas.SeriesSpec(
                    "CPU Load", Color.web("#818cf8"), Color.web("#6366f1"), "%", 0, 100, true),
            new RealtimeChartCanvas.SeriesSpec(
                    "Core Temp", Color.web("#f97316"), Color.web("#ef4444"), "°C", 15, 75, true));

    // 底部无边框 4×2 物理核心矩阵
    private final Label coreTitle = new Label("CPU 全物理核心矩阵");
    private final Label coreSectionHint = new Label("连接设备后实时呈现每核频率与独立负载");
    private final GridPane coreGrid = equalColumnsGrid(CORE_COLUMNS, 26, 16);
    private final Map<Integer, CoreCell> coreCells = new LinkedHashMap<>();

    private volatile AutoCloseable activeStream;
    private volatile String streamingSerial;
    private volatile double streamingHz = -1;
    private volatile double selectedHz = 5.0;
    private volatile boolean customMode;
    private volatile boolean pageVisible;
    private volatile boolean paused;

    private record CoreCell(VBox root, Label pctLabel, Region fillBar, DoubleProperty progress, Label freqLabel) {
        void update(HardwareSnapshot.CoreStat c) {
            String fillCss;
            String pctColorStyle;
            if (c.usagePercent() >= 80) {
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
        this.streamStarter = streamStarter;
        setSpacing(16);
        setPadding(new Insets(22, 26, 18, 26));

        // 1. 极简 Orion 顶部 Header（左标题 + 右设备选择/分段刷新率/暂停/LIVE 胶囊）
        Label title = new Label("性能监控");
        title.getStyleClass().add("wb-page-title");
        pageSubtitle.getStyleClass().add("wb-page-sub");
        pageSubtitle.setMinWidth(0);
        VBox titleBox = new VBox(2, title, pageSubtitle);
        titleBox.setMinWidth(0);

        deviceCombo.setPromptText("选择监控设备");
        deviceCombo.setMinWidth(130);
        deviceCombo.setPrefWidth(196);
        deviceCombo.setMaxWidth(220);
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

        styleSegBtn(hz1Btn, () -> selectPresetHz(1.0, false));
        styleSegBtn(hz3Btn, () -> selectPresetHz(3.0, false));
        styleSegBtn(hz5Btn, () -> selectPresetHz(5.0, false));
        styleSegBtn(hzCustomBtn, () -> selectPresetHz(selectedHz, true));
        HBox rateSeg = new HBox(2, hz1Btn, hz3Btn, hz5Btn, hzCustomBtn);
        rateSeg.getStyleClass().add("wb-seg-bar");
        rateSeg.setAlignment(Pos.CENTER_LEFT);
        refreshRateButtons();

        customHzField.setPromptText("0.5-20");
        customHzField.setPrefWidth(54);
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

        toggleBtn.setText("");
        toggleBtn.getStyleClass().add("wb-btn-secondary");
        toggleBtn.setGraphic(UiIcons.stroke(UiIcons.PAUSE, 13, "#8a94a6"));
        toggleBtn.setTooltip(new javafx.scene.control.Tooltip("暂停 / 继续实时采样"));
        toggleBtn.setMinSize(34, 30);
        toggleBtn.setPrefSize(34, 30);
        toggleBtn.setOnAction(e -> {
            paused = !paused;
            toggleBtn.setGraphic(UiIcons.stroke(paused ? UiIcons.PLAY : UiIcons.PAUSE, 13,
                    paused ? "#34d399" : "#8a94a6"));
            updateStreamState();
        });

        livePill.getStyleClass().add("wb-pill-live-idle");
        livePill.setMinWidth(Region.USE_PREF_SIZE);

        Region headSp = new Region();
        HBox.setHgrow(headSp, Priority.ALWAYS);
        HBox controls = new HBox(8, deviceCombo, rateSeg, customHzBox, toggleBtn, livePill);
        controls.setAlignment(Pos.CENTER_RIGHT);

        HBox headerRow = new HBox(12, titleBox, headSp, controls);
        headerRow.setAlignment(Pos.CENTER_LEFT);

        // 2. Orion Hero Bento 卡片（4 列大号 KPI + 全宽流光曲线图）
        GridPane kpiStrip = equalColumnsGrid(4, 0, 0);

        cpuVal.getStyleClass().add("wb-orion-kpi-value");
        cpuBadge.getStyleClass().add("wb-orion-delta-neutral");
        cpuSub.getStyleClass().add("wb-orion-kpi-sub");
        HBox cpuMeta = new HBox(8, cpuBadge, cpuSub);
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

        VBox heroCard = new VBox(14, kpiStrip, heroChart);
        heroCard.getStyleClass().add("wb-card");
        heroCard.setMinWidth(0);

        // 3. 底部无边框 4×2 CPU 全物理核心矩阵卡片
        coreTitle.getStyleClass().add("wb-card-title");
        coreSectionHint.getStyleClass().add("wb-hint");
        Region coreSp = new Region();
        HBox.setHgrow(coreSp, Priority.ALWAYS);
        HBox coreHeader = new HBox(10, coreTitle, coreSp, coreSectionHint);
        coreHeader.setAlignment(Pos.CENTER_LEFT);

        VBox coreCard = new VBox(18, coreHeader, coreGrid);
        coreCard.getStyleClass().add("wb-card");
        coreCard.setMinWidth(0);

        VBox scrollContent = new VBox(16, heroCard, coreCard);
        scrollContent.setPadding(new Insets(0, 2, 16, 0));
        scrollContent.setMinWidth(0);
        ScrollPane scroll = new ScrollPane(scrollContent);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        getChildren().addAll(headerRow, scroll);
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
        if (active) {
            btn.getStyleClass().add("wb-seg-btn-active");
        }
    }

    private static VBox buildKpiColumn(Label caption, Label value, javafx.scene.Node footer, boolean withDivider) {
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
            heroChart.clear();
            coreGrid.getChildren().clear();
            coreCells.clear();
            coreTitle.setText("CPU 全物理核心矩阵");
            pageSubtitle.setText("Real-time Telemetry");
        }
        updateStreamState();
    }

    private void applyCustomHz() {
        String raw = customHzField.getText() == null ? "" : customHzField.getText().trim();
        try {
            double v = Double.parseDouble(raw);
            double clamped = HardwareMonitorService.clampRefreshHz(v);
            selectedHz = clamped;
            customHzField.setText(formatHzNumber(clamped));
            hzCustomBtn.setText(formatHzNumber(clamped) + "Hz");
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
                setLiveState(false, "未连接设备");
            } else if (paused) {
                setLiveState(false, "已暂停");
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
        setLiveState(true, "● LIVE · " + formatHzNumber(selectedHz) + "Hz");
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
        String soc = s.socInfo() == null ? "" : s.socInfo().trim();
        pageSubtitle.setText(soc.isEmpty() ? "Real-time Telemetry" : "Real-time Telemetry · " + soc);

        // 1. CPU 总负载
        double cpu = s.totalCpuPercent();
        cpuVal.setText(String.format("%.1f%%", cpu));
        if (cpu >= 80) {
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
        String cpuMetaText = s.cores().size() + " 核"
                + (peakMhz > 0 ? String.format(" · %.2f GHz", peakMhz / 1000.0) : "");
        cpuSub.setText(cpuMetaText);

        // 2. GPU 占用
        if (s.gpuPercent() >= 0) {
            gpuVal.setText(String.format("%.1f%%", s.gpuPercent()));
        } else if (s.gpuMemBytes() > 0) {
            gpuVal.setText(String.format("%.0f MB", s.gpuMemBytes() / (1024.0 * 1024.0)));
        } else {
            gpuVal.setText(s.platform().name().equals("HARMONY") ? "未开放" : "—");
        }
        StringBuilder gSub = new StringBuilder();
        if (s.gpuMemBytes() > 0) {
            gSub.append(String.format("显存 %.2f GB", s.gpuMemBytes() / (1024.0 * 1024.0 * 1024.0)));
        }
        if (s.gpuFreqMhz() > 0) {
            if (!gSub.isEmpty()) gSub.append(" · ");
            gSub.append(s.gpuFreqMhz()).append(" MHz");
        }
        if (!Double.isNaN(s.gpuTempC())) {
            if (!gSub.isEmpty()) gSub.append(" · ");
            gSub.append(String.format("%.1f°C", s.gpuTempC()));
        }
        gpuSub.setText(gSub.isEmpty()
                ? (s.platform().name().equals("HARMONY") ? "鸿蒙未开放 GPU 节点" : "受系统权限限制")
                : gSub.toString());

        // 3. 核心温度（附带电池温 + 内存用量，不丢任何信息）
        if (!Double.isNaN(s.cpuTempC())) {
            tempVal.setText(String.format("%.1f°C", s.cpuTempC()));
        } else if (!Double.isNaN(s.batteryTempC())) {
            tempVal.setText(String.format("%.1f°C", s.batteryTempC()));
        } else {
            tempVal.setText("—");
        }
        StringBuilder tSub = new StringBuilder();
        if (!Double.isNaN(s.batteryTempC())) {
            tSub.append(String.format("电池 %.1f°C", s.batteryTempC()));
        }
        if (s.memTotalKb() > 0) {
            if (!tSub.isEmpty()) tSub.append(" · ");
            tSub.append(String.format("内存 %.1f/%.1f GB", s.memUsedGb(), s.memTotalGb()));
        }
        tempSub.setText(tSub.isEmpty() ? "热区传感器待就绪" : tSub.toString());

        // 4. 快充功率 / 电池状态
        String chargeState = s.chargeStateLabel() == null ? "" : s.chargeStateLabel();
        boolean charging = chargeState.contains("充");
        powerCaption.setText(charging ? "快充功率" : "电池与功耗");
        if (!Double.isNaN(s.powerWatts()) && Math.abs(s.powerWatts()) >= 0.1) {
            powerVal.setText(String.format("%.1f W", Math.abs(s.powerWatts())));
        } else if (s.batteryLevel() >= 0) {
            powerVal.setText(s.batteryLevel() + "%");
        } else {
            powerVal.setText("—");
        }
        StringBuilder pBadge = new StringBuilder();
        pBadge.append(charging ? "⚡ " : "● ");
        pBadge.append(chargeState.isEmpty() ? "供电" : chargeState);
        if (s.batteryLevel() >= 0) {
            pBadge.append(" ").append(s.batteryLevel()).append("%");
        }
        if (!Double.isNaN(s.voltageV())) {
            pBadge.append(String.format(" · %.2fV", s.voltageV()));
        }
        powerBadge.setText(pBadge.toString());
        setDeltaTone(powerBadge, charging
                ? "wb-orion-delta-good"
                : (s.batteryLevel() >= 0 && s.batteryLevel() <= 20
                        ? "wb-orion-delta-hot" : "wb-orion-delta-neutral"));

        // 5. 推送至 Orion 流光分层曲线图 + 右侧 FPS/刷新率锚点
        if (s.fps() >= 0) {
            heroChart.setRightBadgeText(String.format("%.0f FPS", s.fps()));
        } else if (s.refreshRateHz() > 0) {
            heroChart.setRightBadgeText(s.refreshRateHz() + " Hz");
        }
        double tempForChart = !Double.isNaN(s.cpuTempC()) ? s.cpuTempC() : s.batteryTempC();
        heroChart.push(
                s.gpuPercent() >= 0 ? s.gpuPercent() : Double.NaN,
                cpu,
                tempForChart);

        // 6. 无边框 4×2 CPU 全物理核心矩阵
        int coreCount = s.cores().size();
        coreTitle.setText(coreCount > 0 ? "CPU 全物理核心矩阵 (" + coreCount + " Cores)" : "CPU 全物理核心矩阵");
        coreSectionHint.setText(coreCount > 0 ? "每核实时频率与独立负载" : "暂未读取到核心数据");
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

        // 响应式绑定进度条宽度到轨道实时宽度，永不溢出或消失
        fill.prefWidthProperty().bind(track.widthProperty().multiply(progress));
        fill.maxWidthProperty().bind(track.widthProperty().multiply(progress));

        Label freq = new Label("—");
        freq.getStyleClass().add("wb-mono-sub");

        VBox box = new VBox(7, top, track, freq);
        box.setMinWidth(0);
        box.setMaxWidth(Double.MAX_VALUE);
        return new CoreCell(box, pct, fill, progress, freq);
    }
}
