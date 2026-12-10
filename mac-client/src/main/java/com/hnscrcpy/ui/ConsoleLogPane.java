package com.hnscrcpy.ui;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 极客命令台（交互式 ADB/HDC Shell）+ 实时分级着色 Logcat / Hilog 日志工作台。
 */
public final class ConsoleLogPane extends VBox {

    private static final int MAX_LOG_LINES = 600;

    private final Supplier<DeviceInfo> deviceSupplier;
    private final AdbClient adb;
    private final HdcClient hdc;

    private final Label platformPill = new Label("ADB / HDC");
    private final List<QuickCmdSlot> quickSlots = new ArrayList<>();
    private final TextField cmdField = new TextField();
    private final TextArea consoleOut = new TextArea();
    private final List<String> cmdHistory = new ArrayList<>();
    private int historyIdx = -1;

    private record QuickCmdSlot(Button button, String androidTitle, String harmonyTitle,
                                String androidCmd, String harmonyCmd) {
        void updateFor(boolean harmony) {
            button.setText(harmony ? harmonyTitle : androidTitle);
            button.setTooltip(new Tooltip(harmony ? harmonyCmd : androidCmd));
        }

        String commandFor(boolean harmony) {
            return harmony ? harmonyCmd : androidCmd;
        }
    }

    private final Button logToggleBtn = new Button("开始抓取");
    private final ComboBox<String> levelFilter = new ComboBox<>();
    private final TextField keywordFilter = new TextField();
    private final ObservableList<LogEntry> logItems = FXCollections.observableArrayList();
    private final ListView<LogEntry> logList = new ListView<>(logItems);
    private final AtomicBoolean logRunning = new AtomicBoolean(false);
    private volatile Process logProcess;

    private record LogEntry(char level, String text) {
        static LogEntry parse(String line) {
            char lvl = 'I';
            if (line.contains(" E/") || line.contains(" F/") || line.contains(" E ") || line.contains(" F ")) lvl = 'E';
            else if (line.contains(" W/") || line.contains(" W ")) lvl = 'W';
            else if (line.contains(" D/") || line.contains(" D ")) lvl = 'D';
            else if (line.contains(" V/") || line.contains(" V ")) lvl = 'V';
            return new LogEntry(lvl, line);
        }

        String colorHex() {
            return switch (level) {
                case 'E' -> "#f87171";
                case 'W' -> "#fbbf24";
                case 'I' -> "#60a5fa";
                case 'D' -> "#34d399";
                default -> "#94a3b8";
            };
        }
    }

    public ConsoleLogPane(Supplier<DeviceInfo> deviceSupplier, AdbClient adb, HdcClient hdc) {
        this.deviceSupplier = deviceSupplier;
        this.adb = adb;
        this.hdc = hdc;
        setSpacing(10);

        // ---- 上半区：交互式 Shell 命令台 ----
        Label shellTitle = new Label("交互式 ADB / HDC Shell 终端");
        shellTitle.getStyleClass().add("wb-card-title");
        platformPill.getStyleClass().addAll("wb-pill", "wb-pill-neutral");
        Region shellSp = new Region();
        HBox.setHgrow(shellSp, Priority.ALWAYS);
        HBox shellHead = new HBox(8,
                UiIcons.badge(UiIcons.TERMINAL, 24, 13, "#818cf8", "rgba(99,102,241,0.16)", 7),
                shellTitle, shellSp, platformPill);
        shellHead.setAlignment(Pos.CENTER_LEFT);

        HBox quickRow = new HBox(6,
                quickCmdBtn("机型属性", "机型属性",
                        "getprop ro.product.model; getprop ro.build.version.release",
                        "param get const.product.name; param get const.product.model; param get const.product.software.version; param get const.ohos.apiversion"),
                quickCmdBtn("分辨率/DPI", "屏幕与刷新率",
                        "wm size; wm density",
                        "hidumper -s RenderService -a screen"),
                quickCmdBtn("电池状态", "电池状态",
                        "dumpsys battery | head -n 16",
                        "hidumper -s 3302 -a -i"),
                quickCmdBtn("第三方应用", "已装应用",
                        "pm list packages -3 | head -n 40",
                        "bm dump -a | head -n 40"),
                quickCmdBtn("无线网卡 IP", "无线网卡 IP",
                        "ip -4 addr show wlan0 | grep inet",
                        "ifconfig wlan0 | grep 'inet '"));
        quickRow.setAlignment(Pos.CENTER_LEFT);
        refreshDevicePlatform();

        cmdField.setPromptText("输入设备 shell 命令回车执行（支持 ↑/↓ 调取历史命令）…");
        cmdField.getStyleClass().add("wb-input");
        HBox.setHgrow(cmdField, Priority.ALWAYS);
        cmdField.setOnAction(e -> runCommand());
        cmdField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.UP && !cmdHistory.isEmpty()) {
                historyIdx = Math.max(0, historyIdx < 0 ? cmdHistory.size() - 1 : historyIdx - 1);
                cmdField.setText(cmdHistory.get(historyIdx));
                cmdField.positionCaret(cmdField.getText().length());
                e.consume();
            } else if (e.getCode() == KeyCode.DOWN && !cmdHistory.isEmpty()) {
                if (historyIdx >= 0 && historyIdx < cmdHistory.size() - 1) {
                    historyIdx++;
                    cmdField.setText(cmdHistory.get(historyIdx));
                } else {
                    historyIdx = -1;
                    cmdField.clear();
                }
                e.consume();
            }
        });

        Button runBtn = new Button("执行");
        runBtn.getStyleClass().add("wb-btn-primary");
        runBtn.setMinWidth(Region.USE_PREF_SIZE);
        runBtn.setOnAction(e -> runCommand());

        Button copyOutBtn = new Button("复制");
        copyOutBtn.getStyleClass().add("wb-btn-secondary");
        copyOutBtn.setMinWidth(Region.USE_PREF_SIZE);
        copyOutBtn.setOnAction(e -> {
            ClipboardContent cc = new ClipboardContent();
            cc.putString(consoleOut.getText());
            Clipboard.getSystemClipboard().setContent(cc);
        });

        Button clearOutBtn = new Button("清屏");
        clearOutBtn.getStyleClass().add("wb-btn-secondary");
        clearOutBtn.setMinWidth(Region.USE_PREF_SIZE);
        clearOutBtn.setOnAction(e -> consoleOut.clear());

        HBox inputRow = new HBox(8, cmdField, runBtn, copyOutBtn, clearOutBtn);
        inputRow.setAlignment(Pos.CENTER_LEFT);

        consoleOut.setEditable(false);
        consoleOut.setWrapText(true);
        consoleOut.setPrefRowCount(6);
        consoleOut.getStyleClass().add("wb-terminal");
        VBox.setVgrow(consoleOut, Priority.ALWAYS);

        VBox shellBox = new VBox(8, shellHead, quickRow, inputRow, consoleOut);
        shellBox.getStyleClass().add("wb-card");

        // ---- 下半区：实时彩色 Logcat / Hilog ----
        Label logTitle = new Label("实时彩色 Logcat / Hilog 流");
        logTitle.getStyleClass().add("wb-card-title");
        HBox logHead = new HBox(8,
                UiIcons.badge(UiIcons.ACTIVITY, 24, 13, "#34d399", "rgba(16,185,129,0.16)", 7),
                logTitle);
        logHead.setAlignment(Pos.CENTER_LEFT);

        logToggleBtn.getStyleClass().add("wb-btn-emerald");
        logToggleBtn.setGraphic(UiIcons.stroke(UiIcons.PLAY, 11.5, "#34d399"));
        logToggleBtn.setMinWidth(Region.USE_PREF_SIZE);
        logToggleBtn.setOnAction(e -> toggleLogStream());

        levelFilter.getItems().setAll("全部级别", "E (错误)", "W (警告+)", "I (信息+)", "D (调试+)");
        levelFilter.setValue("全部级别");
        levelFilter.setPrefWidth(112);

        keywordFilter.setPromptText("按关键词 / 包名实时过滤…");
        keywordFilter.getStyleClass().add("wb-input");
        HBox.setHgrow(keywordFilter, Priority.ALWAYS);

        Button clearLogBtn = new Button("清空");
        clearLogBtn.getStyleClass().add("wb-btn-secondary");
        clearLogBtn.setMinWidth(Region.USE_PREF_SIZE);
        clearLogBtn.setOnAction(e -> logItems.clear());

        Button exportLogBtn = new Button("导出 .log");
        exportLogBtn.getStyleClass().add("wb-btn-soft");
        exportLogBtn.setMinWidth(Region.USE_PREF_SIZE);
        exportLogBtn.setOnAction(e -> exportLogs());

        HBox logBar = new HBox(8, logToggleBtn, levelFilter, keywordFilter, clearLogBtn, exportLogBtn);
        logBar.setAlignment(Pos.CENTER_LEFT);

        logList.getStyleClass().add("wb-terminal");
        Label ph = new Label("点击「开始抓取」实时流式呈现 Android Logcat 或 HarmonyOS Hilog");
        ph.setStyle("-fx-text-fill: #64748b; -fx-font-size: 12px;");
        logList.setPlaceholder(ph);
        logList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(LogEntry item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("-fx-background-color: transparent;");
                    return;
                }
                setText(item.text());
                setStyle("-fx-font-family: 'SF Mono', 'Menlo', monospace; -fx-font-size: 11px; "
                        + "-fx-text-fill: " + item.colorHex() + "; -fx-background-color: transparent; -fx-padding: 1 6 1 6;");
            }
        });
        VBox.setVgrow(logList, Priority.ALWAYS);

        VBox logBox = new VBox(8, logHead, logBar, logList);
        logBox.getStyleClass().add("wb-card");

        SplitPane split = new SplitPane(shellBox, logBox);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        split.setDividerPositions(0.46);
        VBox.setVgrow(split, Priority.ALWAYS);

        getChildren().add(split);
    }

    private Button quickCmdBtn(String androidTitle, String harmonyTitle,
                               String androidCmd, String harmonyCmd) {
        Button b = new Button(androidTitle);
        b.getStyleClass().add("wb-btn-secondary");
        b.setMinWidth(Region.USE_PREF_SIZE);
        QuickCmdSlot slot = new QuickCmdSlot(b, androidTitle, harmonyTitle, androidCmd, harmonyCmd);
        quickSlots.add(slot);
        b.setOnAction(e -> {
            DeviceInfo d = deviceSupplier.get();
            boolean harmony = d != null && !d.isAndroid();
            cmdField.setText(slot.commandFor(harmony));
            runCommand();
        });
        return b;
    }

    /** 根据当前选中设备的平台切换快捷命令标签、提示与通道徽章。 */
    public void refreshDevicePlatform() {
        DeviceInfo d = deviceSupplier.get();
        boolean harmony = d != null && !d.isAndroid();
        for (QuickCmdSlot slot : quickSlots) {
            slot.updateFor(harmony);
        }
        platformPill.getStyleClass().removeAll("wb-pill-neutral", "wb-pill-android", "wb-pill-harmony");
        if (d == null) {
            platformPill.setText("未选设备");
            platformPill.getStyleClass().add("wb-pill-neutral");
            cmdField.setPromptText("输入设备 shell 命令回车执行（支持 ↑/↓ 调取历史命令）…");
        } else if (harmony) {
            platformPill.setText("HDC · 鸿蒙 Shell");
            platformPill.getStyleClass().add("wb-pill-harmony");
            cmdField.setPromptText("输入鸿蒙 HDC shell 命令回车执行（如 param / hidumper / bm / ifconfig，↑/↓ 历史）…");
        } else {
            platformPill.setText("ADB · 安卓 Shell");
            platformPill.getStyleClass().add("wb-pill-android");
            cmdField.setPromptText("输入安卓 ADB shell 命令回车执行（如 getprop / wm / pm / dumpsys，↑/↓ 历史）…");
        }
    }

    private void runCommand() {
        DeviceInfo d = deviceSupplier.get();
        String cmd = cmdField.getText() == null ? "" : cmdField.getText().trim();
        if (d == null) {
            consoleOut.appendText("! 请先在上方选择一台在线设备\n");
            return;
        }
        if (cmd.isEmpty()) {
            return;
        }
        cmdHistory.add(cmd);
        historyIdx = -1;
        cmdField.clear();
        consoleOut.appendText("$ [" + d.platform().label() + "] " + cmd + "\n");

        Thread t = new Thread(() -> {
            String out;
            try {
                if (d.isAndroid()) {
                    out = adb != null ? adb.shell(d.serial(), cmd, 20) : "ADB 不可用";
                } else {
                    out = hdc != null ? hdc.shell(d.serial(), cmd, 20) : "HDC 不可用";
                }
            } catch (Exception ex) {
                out = "执行异常: " + ex.getMessage();
            }
            String finalOut = out == null || out.isBlank() ? "(无输出)" : out;
            Platform.runLater(() -> {
                consoleOut.appendText(finalOut + "\n\n");
                consoleOut.setScrollTop(Double.MAX_VALUE);
            });
        }, "lab-shell-cmd");
        t.setDaemon(true);
        t.start();
    }

    private void toggleLogStream() {
        if (logRunning.get()) {
            stopLogStream();
            return;
        }
        DeviceInfo d = deviceSupplier.get();
        if (d == null) {
            logItems.add(new LogEntry('W', "请先接入并选择一台设备"));
            return;
        }
        logRunning.set(true);
        logToggleBtn.setText("停止抓取");
        logToggleBtn.setGraphic(UiIcons.stroke(UiIcons.PAUSE, 11.5, "#34d399"));
        Thread worker = new Thread(() -> {
            Process proc = null;
            try {
                if (d.isAndroid()) {
                    if (adb == null) return;
                    proc = adb.startShellProcess(d.serial(), "logcat -v time -T 50");
                } else {
                    if (hdc == null) return;
                    proc = hdc.startShellProcess(d.serial(), "hilog");
                }
                logProcess = proc;
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8), 8192)) {
                    String line;
                    while (logRunning.get() && (line = br.readLine()) != null) {
                        LogEntry entry = LogEntry.parse(line);
                        if (!matchesFilter(entry)) {
                            continue;
                        }
                        Platform.runLater(() -> {
                            logItems.add(entry);
                            while (logItems.size() > MAX_LOG_LINES) {
                                logItems.remove(0);
                            }
                            logList.scrollTo(logItems.size() - 1);
                        });
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (proc != null) proc.destroyForcibly();
                logProcess = null;
                logRunning.set(false);
                Platform.runLater(() -> {
                    logToggleBtn.setText("开始抓取");
                    logToggleBtn.setGraphic(UiIcons.stroke(UiIcons.PLAY, 11.5, "#34d399"));
                });
            }
        }, "lab-logcat-stream");
        worker.setDaemon(true);
        worker.start();
    }

    private boolean matchesFilter(LogEntry entry) {
        String lvl = levelFilter.getValue();
        if (lvl != null && !lvl.startsWith("全部")) {
            char min = lvl.charAt(0);
            if (levelRank(entry.level()) < levelRank(min)) {
                return false;
            }
        }
        String kw = keywordFilter.getText();
        if (kw != null && !kw.isBlank()) {
            return entry.text().toLowerCase().contains(kw.trim().toLowerCase());
        }
        return true;
    }

    private static int levelRank(char c) {
        return switch (c) {
            case 'E' -> 4;
            case 'W' -> 3;
            case 'I' -> 2;
            case 'D' -> 1;
            default -> 0;
        };
    }

    private void exportLogs() {
        if (logItems.isEmpty()) return;
        FileChooser fc = new FileChooser();
        fc.setTitle("导出设备日志");
        fc.setInitialFileName("unilink-device-log.log");
        File chosen = fc.showSaveDialog(getScene() != null ? getScene().getWindow() : null);
        if (chosen == null) return;
        StringBuilder sb = new StringBuilder();
        for (LogEntry e : logItems) {
            sb.append(e.text()).append('\n');
        }
        try {
            Files.writeString(chosen.toPath(), sb.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    public void stopLogStream() {
        logRunning.set(false);
        Process p = logProcess;
        logProcess = null;
        if (p != null) {
            p.destroyForcibly();
        }
        Platform.runLater(() -> {
            logToggleBtn.setText("开始抓取");
            logToggleBtn.setGraphic(UiIcons.stroke(UiIcons.PLAY, 11.5, "#34d399"));
        });
    }
}
