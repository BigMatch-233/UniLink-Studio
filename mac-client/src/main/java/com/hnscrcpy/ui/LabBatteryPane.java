package com.hnscrcpy.ui;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.lab.DeviceTweaksService;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 玩机实验室 — 电池诊断、参数模拟与定时统计 CSV 导出面板。
 */
public final class LabBatteryPane extends ScrollPane {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private final Supplier<DeviceInfo> deviceSupplier;
    private final DeviceTweaksService tweaks;
    private final AdbClient adb;
    private final HdcClient hdc;
    private final Consumer<String> statusSink;

    private final Label levelVal = new Label("—");
    private final Label voltVal = new Label("—");
    private final Label tempVal = new Label("—");
    private final Label stateVal = new Label("—");
    private final TextArea rawArea = new TextArea("点击右上角刷新读取实时电池信息");

    private final TextField simTempField = new TextField();
    private final TextField simLevelField = new TextField();

    private final ComboBox<String> intervalCombo = new ComboBox<>();
    private final CheckBox powerCheck = new CheckBox("记录功率 (W)");
    private final Button statToggleBtn = new Button("开始统计");
    private final TextArea statArea = new TextArea();
    private final List<String> csvRows = new ArrayList<>();

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "lab-battery-stat");
        t.setDaemon(true);
        return t;
    });
    private volatile ScheduledFuture<?> statFuture;

    public LabBatteryPane(Supplier<DeviceInfo> deviceSupplier, DeviceTweaksService tweaks,
                          AdbClient adb, HdcClient hdc, Consumer<String> statusSink) {
        this.deviceSupplier = deviceSupplier;
        this.tweaks = tweaks;
        this.adb = adb;
        this.hdc = hdc;
        this.statusSink = statusSink;

        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        getStyleClass().add("wb-scroll");

        // ---- 上排左右 50% / 50% Bento 卡片 ----
        GridPane topGrid = twoColGrid(50, 50);

        // 左卡：电池全景信息
        Label infoTitle = new Label("电池全景信息");
        infoTitle.getStyleClass().add("wb-card-title");
        Button refreshBtn = new Button("刷新");
        refreshBtn.getStyleClass().add("wb-btn-secondary");
        refreshBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshBtn.setMinWidth(Region.USE_PREF_SIZE);
        refreshBtn.setOnAction(e -> refreshNow());
        Region sp1 = new Region();
        HBox.setHgrow(sp1, Priority.ALWAYS);
        HBox infoHead = new HBox(8,
                UiIcons.badge(UiIcons.BATTERY, 26, 14, "#34d399", "rgba(16,185,129,0.16)", 8),
                infoTitle, sp1, refreshBtn);
        infoHead.setAlignment(Pos.CENTER_LEFT);

        GridPane kpiStrip = new GridPane();
        kpiStrip.setHgap(8);
        for (int i = 0; i < 4; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(25);
            cc.setHgrow(Priority.ALWAYS);
            kpiStrip.getColumnConstraints().add(cc);
        }
        kpiStrip.add(miniKv("电量", levelVal, "#34d399"), 0, 0);
        kpiStrip.add(miniKv("电压", voltVal, "#60a5fa"), 1, 0);
        kpiStrip.add(miniKv("温度", tempVal, "#fb923c"), 2, 0);
        kpiStrip.add(miniKv("状态", stateVal, "#c084fc"), 3, 0);

        rawArea.setEditable(false);
        rawArea.setWrapText(false);
        rawArea.setPrefRowCount(8);
        rawArea.getStyleClass().add("wb-terminal");

        VBox infoCard = new VBox(10, infoHead, kpiStrip, rawArea);
        infoCard.getStyleClass().add("wb-card");
        infoCard.setMinWidth(0);

        // 右卡：电池参数模拟（Android）
        Label simTitle = new Label("电池参数模拟（调试专用）");
        simTitle.getStyleClass().add("wb-card-title");
        Label simSub = new Label("临时覆盖系统上报的电量、温度与充电态，拔线或点下方恢复即还原真实硬件值（仅 Android）");
        simSub.getStyleClass().add("wb-hint");
        simSub.setWrapText(true);
        HBox simHead = new HBox(8,
                UiIcons.badge(UiIcons.ZAP, 26, 14, "#fbbf24", "rgba(245,158,11,0.16)", 8),
                simTitle);
        simHead.setAlignment(Pos.CENTER_LEFT);

        simTempField.setPromptText("温度 ℃，如 28.5");
        simTempField.getStyleClass().add("wb-input");
        HBox.setHgrow(simTempField, Priority.ALWAYS);
        Button applyTempBtn = new Button("应用温度");
        applyTempBtn.getStyleClass().add("wb-btn-soft");
        applyTempBtn.setMinWidth(Region.USE_PREF_SIZE);
        applyTempBtn.setOnAction(e -> applySimTemp());
        HBox tempRow = new HBox(8, simTempField, applyTempBtn);
        tempRow.setAlignment(Pos.CENTER_LEFT);

        simLevelField.setPromptText("电量 %，0 ~ 100");
        simLevelField.getStyleClass().add("wb-input");
        HBox.setHgrow(simLevelField, Priority.ALWAYS);
        Button applyLvlBtn = new Button("应用电量");
        applyLvlBtn.getStyleClass().add("wb-btn-soft");
        applyLvlBtn.setMinWidth(Region.USE_PREF_SIZE);
        applyLvlBtn.setOnAction(e -> applySimLevel());
        HBox lvlRow = new HBox(8, simLevelField, applyLvlBtn);
        lvlRow.setAlignment(Pos.CENTER_LEFT);

        GridPane plugGrid = twoColGrid(50, 50);
        plugGrid.setVgap(8);
        plugGrid.add(simPlugBtn("模拟未充电", "unplugged"), 0, 0);
        plugGrid.add(simPlugBtn("模拟 USB 充电", "usb"), 1, 0);
        plugGrid.add(simPlugBtn("模拟 AC 直流", "ac"), 0, 1);
        plugGrid.add(simPlugBtn("模拟无线充电", "wireless"), 1, 1);

        Button resetBatBtn = new Button("恢复真实电池参数");
        resetBatBtn.getStyleClass().add("wb-btn-emerald");
        resetBatBtn.setGraphic(UiIcons.stroke(UiIcons.UNDO, 12.5, "#34d399"));
        resetBatBtn.setMaxWidth(Double.MAX_VALUE);
        resetBatBtn.setOnAction(e -> runAndroidAction(d -> tweaks.resetBatterySimulation(adb, d.serial())));

        VBox simCard = new VBox(10, simHead, simSub, tempRow, lvlRow, plugGrid, resetBatBtn);
        simCard.getStyleClass().add("wb-card");
        simCard.setMinWidth(0);

        topGrid.add(infoCard, 0, 0);
        topGrid.add(simCard, 1, 0);

        // ---- 下排通栏：定时自动统计 & CSV 导出 ----
        Label statTitle = new Label("定时自动统计 & CSV 导出");
        statTitle.getStyleClass().add("wb-card-title");
        HBox statHead = new HBox(8,
                UiIcons.badge(UiIcons.ACTIVITY, 26, 14, "#818cf8", "rgba(99,102,241,0.16)", 8),
                statTitle);
        statHead.setAlignment(Pos.CENTER_LEFT);

        intervalCombo.getItems().setAll("1 秒", "2 秒", "3 秒", "5 秒", "10 秒", "30 秒", "60 秒");
        intervalCombo.setValue("3 秒");
        intervalCombo.setPrefWidth(92);

        powerCheck.setSelected(true);

        statToggleBtn.getStyleClass().add("wb-btn-primary");
        statToggleBtn.setGraphic(UiIcons.stroke(UiIcons.PLAY, 11.5, "#ffffff"));
        statToggleBtn.setMinWidth(Region.USE_PREF_SIZE);
        statToggleBtn.setOnAction(e -> toggleStat());

        Button exportCsvBtn = new Button("导出 CSV");
        exportCsvBtn.getStyleClass().add("wb-btn-soft");
        exportCsvBtn.setGraphic(UiIcons.stroke(UiIcons.DOWNLOAD, 12, "#818cf8"));
        exportCsvBtn.setMinWidth(Region.USE_PREF_SIZE);
        exportCsvBtn.setOnAction(e -> exportCsv());

        Button clearStatBtn = new Button("清空记录");
        clearStatBtn.getStyleClass().add("wb-btn-secondary");
        clearStatBtn.setMinWidth(Region.USE_PREF_SIZE);
        clearStatBtn.setOnAction(e -> {
            csvRows.clear();
            statArea.clear();
        });

        HBox statBar = new HBox(8, new Label("间隔"), intervalCombo, powerCheck, statToggleBtn, exportCsvBtn, clearStatBtn);
        statBar.setAlignment(Pos.CENTER_LEFT);

        statArea.setEditable(false);
        statArea.setPrefRowCount(6);
        statArea.getStyleClass().add("wb-terminal");
        statArea.setText("时间, 电量(%), 温度(℃), 电压(V), 功率(W)\n");

        VBox statCard = new VBox(10, statHead, statBar, statArea);
        statCard.getStyleClass().add("wb-card");

        VBox content = new VBox(12, topGrid, statCard);
        content.setPadding(new javafx.geometry.Insets(0, 2, 12, 0));
        setContent(content);
    }

    public void refreshNow() {
        DeviceInfo d = deviceSupplier.get();
        if (d == null) return;
        Thread t = new Thread(() -> {
            DeviceTweaksService.BatteryDetails b = tweaks.queryBatteryDetails(d, adb, hdc);
            Platform.runLater(() -> applySnapshot(b));
        }, "lab-bat-refresh");
        t.setDaemon(true);
        t.start();
    }

    private void applySnapshot(DeviceTweaksService.BatteryDetails b) {
        levelVal.setText(b.level() >= 0 ? b.level() + "%" : "—");
        voltVal.setText(b.voltageV() > 0 ? String.format(Locale.US, "%.2fV", b.voltageV()) : "—");
        tempVal.setText(b.tempC() != 0 ? String.format(Locale.US, "%.1f℃", b.tempC()) : "—");
        stateVal.setText(b.statusText());
        rawArea.setText(b.rawText());
    }

    private void applySimTemp() {
        try {
            double c = Double.parseDouble(simTempField.getText().trim());
            runAndroidAction(d -> tweaks.simulateBatteryTemp(adb, d.serial(), c));
        } catch (NumberFormatException ex) {
            statusSink.accept("请输入有效的温度数字，例如 28.5");
        }
    }

    private void applySimLevel() {
        try {
            int l = Integer.parseInt(simLevelField.getText().trim());
            runAndroidAction(d -> tweaks.simulateBatteryLevel(adb, d.serial(), l));
        } catch (NumberFormatException ex) {
            statusSink.accept("请输入 0 ~ 100 的整数电量");
        }
    }

    private Button simPlugBtn(String title, String mode) {
        Button b = new Button(title);
        b.getStyleClass().add("wb-hw-btn");
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> runAndroidAction(d -> tweaks.simulateBatteryPlugged(adb, d.serial(), mode)));
        return b;
    }

    private void runAndroidAction(java.util.function.Function<DeviceInfo, DeviceTweaksService.ActionResult> action) {
        DeviceInfo d = deviceSupplier.get();
        if (d == null || !d.isAndroid()) {
            statusSink.accept("电池参数模拟仅支持 Android 设备");
            return;
        }
        Thread t = new Thread(() -> {
            DeviceTweaksService.ActionResult r = action.apply(d);
            DeviceTweaksService.BatteryDetails latest = tweaks.queryBatteryDetails(d, adb, hdc);
            Platform.runLater(() -> {
                statusSink.accept(r.message());
                applySnapshot(latest);
            });
        }, "lab-bat-sim");
        t.setDaemon(true);
        t.start();
    }

    private void toggleStat() {
        if (statFuture != null && !statFuture.isDone()) {
            stopRecording();
            return;
        }
        DeviceInfo d = deviceSupplier.get();
        if (d == null) {
            statusSink.accept("请先选择一台在线设备");
            return;
        }
        int sec = parseIntervalSec(intervalCombo.getValue());
        boolean recordPower = powerCheck.isSelected();
        if (csvRows.isEmpty()) {
            String header = recordPower ? "时间,电量(%),温度(℃),电压(V),功率(W)" : "时间,电量(%),温度(℃),电压(V)";
            csvRows.add(header);
            statArea.setText(header + "\n");
        }
        statToggleBtn.setText("停止统计");
        statToggleBtn.setGraphic(UiIcons.stroke(UiIcons.PAUSE, 11.5, "#ffffff"));
        statFuture = scheduler.scheduleAtFixedRate(() -> {
            DeviceInfo cur = deviceSupplier.get();
            if (cur == null) return;
            DeviceTweaksService.BatteryDetails b = tweaks.queryBatteryDetails(cur, adb, hdc);
            String ts = LocalTime.now().format(TIME_FMT);
            String row = recordPower
                    ? String.format(Locale.US, "%s,%d,%.1f,%.2f,%.2f", ts, b.level(), b.tempC(), b.voltageV(), Math.abs(b.powerW()))
                    : String.format(Locale.US, "%s,%d,%.1f,%.2f", ts, b.level(), b.tempC(), b.voltageV());
            Platform.runLater(() -> {
                applySnapshot(b);
                csvRows.add(row);
                statArea.appendText(row + "\n");
                statArea.setScrollTop(Double.MAX_VALUE);
            });
        }, 0, sec, TimeUnit.SECONDS);
        statusSink.accept("已启动电池定时统计（每 " + sec + " 秒采样一次）");
    }

    public void stopRecording() {
        ScheduledFuture<?> f = statFuture;
        statFuture = null;
        if (f != null) f.cancel(false);
        Platform.runLater(() -> {
            statToggleBtn.setText("开始统计");
            statToggleBtn.setGraphic(UiIcons.stroke(UiIcons.PLAY, 11.5, "#ffffff"));
        });
    }

    private void exportCsv() {
        if (csvRows.size() <= 1) {
            statusSink.accept("暂无统计数据可导出，请先点击「开始统计」");
            return;
        }
        DeviceInfo d = deviceSupplier.get();
        String name = d != null ? d.displayName().replaceAll("[\\\\/:*?\"<>|\\s]+", "_") : "device";
        FileChooser fc = new FileChooser();
        fc.setTitle("导出电池统计 CSV");
        fc.setInitialFileName(name + "_" + LocalDateTime.now().format(FILE_TS) + ".csv");
        File out = fc.showSaveDialog(getScene() != null ? getScene().getWindow() : null);
        if (out == null) return;
        try {
            String content = "\uFEFF" + String.join("\n", csvRows) + "\n";
            Files.writeString(out.toPath(), content, StandardCharsets.UTF_8);
            statusSink.accept("✅ 电池统计已导出至 " + out.getAbsolutePath());
        } catch (Exception ex) {
            statusSink.accept("导出 CSV 失败: " + ex.getMessage());
        }
    }

    private static int parseIntervalSec(String val) {
        if (val == null) return 3;
        String digits = val.replaceAll("\\D+", "");
        try {
            return Math.max(1, Integer.parseInt(digits));
        } catch (NumberFormatException e) {
            return 3;
        }
    }

    private static VBox miniKv(String caption, Label val, String accentHex) {
        Label cap = new Label(caption);
        cap.getStyleClass().add("wb-kv-label");
        val.setStyle("-fx-font-size: 16px; -fx-font-weight: 800; -fx-text-fill: " + accentHex + ";");
        VBox box = new VBox(3, cap, val);
        box.getStyleClass().add("wb-kv-tile");
        box.setMinWidth(0);
        return box;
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
}
