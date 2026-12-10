package com.hnscrcpy.ui;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.lab.LabScriptRunner;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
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
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 玩机实验室 — 三栏轻量自动化控机脚本工作台（脚本库 | 代码与输出 | 积木插入与运行控制）。
 */
public final class LabScriptPane extends GridPane {

    private final Supplier<DeviceInfo> deviceSupplier;
    private final AdbClient adb;
    private final HdcClient hdc;
    private final Consumer<String> statusSink;
    private final LabScriptRunner runner = new LabScriptRunner();

    private final ListView<String> scriptList = new ListView<>();
    private final Label editingTitle = new Label("未命名脚本");
    private final Label statePill = new Label("就绪");
    private final TextArea editor = new TextArea();
    private final TextArea outputArea = new TextArea();
    private final Button runBtn = new Button("保存并运行");
    private final Button stopBtn = new Button("停止");
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile boolean running = false;

    public LabScriptPane(Supplier<DeviceInfo> deviceSupplier, AdbClient adb, HdcClient hdc,
                         Consumer<String> statusSink) {
        this.deviceSupplier = deviceSupplier;
        this.adb = adb;
        this.hdc = hdc;
        this.statusSink = statusSink;

        setHgap(12);
        ColumnConstraints leftCol = new ColumnConstraints();
        leftCol.setPercentWidth(22);
        leftCol.setHgrow(Priority.ALWAYS);
        ColumnConstraints midCol = new ColumnConstraints();
        midCol.setPercentWidth(54);
        midCol.setHgrow(Priority.ALWAYS);
        ColumnConstraints rightCol = new ColumnConstraints();
        rightCol.setPercentWidth(24);
        rightCol.setHgrow(Priority.ALWAYS);
        getColumnConstraints().addAll(leftCol, midCol, rightCol);

        // ---- 左列：脚本库 ----
        Label listTitle = new Label("本地脚本库");
        listTitle.getStyleClass().add("wb-card-title");
        HBox listHead = new HBox(7,
                UiIcons.badge(UiIcons.FOLDER, 24, 13, "#38bdf8", "rgba(56,189,248,0.16)", 7),
                listTitle);
        listHead.setAlignment(Pos.CENTER_LEFT);

        scriptList.setStyle("-fx-background-color: transparent;");
        VBox.setVgrow(scriptList, Priority.ALWAYS);
        scriptList.getSelectionModel().selectedItemProperty().addListener((o, ov, nv) -> {
            if (nv != null) {
                editingTitle.setText(nv);
                editor.setText(runner.loadScript(nv));
            }
        });

        Button newBtn = smallBtn("新建", UiIcons.PLUS, "#818cf8", "wb-btn-soft", this::createNewScript);
        Button delBtn = smallBtn("删除", UiIcons.TRASH, "#f87171", "wb-btn-danger", this::deleteSelected);
        Button impBtn = smallBtn("导入", UiIcons.UPLOAD, "#94a3b8", "wb-btn-secondary", this::importScript);
        Button expBtn = smallBtn("导出", UiIcons.DOWNLOAD, "#94a3b8", "wb-btn-secondary", this::exportScript);
        GridPane listActions = new GridPane();
        listActions.setHgap(6);
        listActions.setVgap(6);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(50);
            c.setHgrow(Priority.ALWAYS);
            listActions.getColumnConstraints().add(c);
        }
        newBtn.setMaxWidth(Double.MAX_VALUE);
        delBtn.setMaxWidth(Double.MAX_VALUE);
        impBtn.setMaxWidth(Double.MAX_VALUE);
        expBtn.setMaxWidth(Double.MAX_VALUE);
        listActions.add(newBtn, 0, 0);
        listActions.add(delBtn, 1, 0);
        listActions.add(impBtn, 0, 1);
        listActions.add(expBtn, 1, 1);

        VBox leftCard = new VBox(8, listHead, scriptList, listActions);
        leftCard.getStyleClass().add("wb-card");
        leftCard.setMinWidth(0);

        // ---- 中列：代码编辑器 + 实时输出 ----
        editingTitle.getStyleClass().add("wb-card-title");
        statePill.getStyleClass().add("wb-pill-neutral");
        Region midSp = new Region();
        HBox.setHgrow(midSp, Priority.ALWAYS);
        Button saveBtn = smallBtn("保存", UiIcons.SAVE, "#94a3b8", "wb-btn-secondary", this::saveCurrent);
        HBox editHead = new HBox(8,
                UiIcons.badge(UiIcons.CODE, 24, 13, "#a78bfa", "rgba(139,92,246,0.16)", 7),
                editingTitle, midSp, statePill, saveBtn);
        editHead.setAlignment(Pos.CENTER_LEFT);

        editor.setPromptText("# 支持 adb shell / hdc shell / 裸命令 / echo / set / sleep / repeat N ... end / for /l\n"
                + "echo 返回桌面\ninput keyevent 3\nsleep 1");
        editor.getStyleClass().add("wb-code-editor");
        VBox.setVgrow(editor, Priority.ALWAYS);

        Label outLbl = new Label("执行输出");
        outLbl.getStyleClass().add("wb-kv-label");
        Button clearOut = new Button("清空");
        clearOut.getStyleClass().add("wb-btn-secondary");
        clearOut.setStyle("-fx-padding: 2 8 2 8; -fx-font-size: 11px;");
        clearOut.setOnAction(e -> outputArea.clear());
        Region outSp = new Region();
        HBox.setHgrow(outSp, Priority.ALWAYS);
        HBox outHead = new HBox(6, outLbl, outSp, clearOut);
        outHead.setAlignment(Pos.CENTER_LEFT);

        outputArea.setEditable(false);
        outputArea.setWrapText(true);
        outputArea.setPrefRowCount(5);
        outputArea.setMaxHeight(135);
        outputArea.getStyleClass().add("wb-terminal");

        VBox midCard = new VBox(8, editHead, editor, outHead, outputArea);
        midCard.getStyleClass().add("wb-card");
        midCard.setMinWidth(0);

        // ---- 右列：指令积木 & 运行控制 ----
        Label blockTitle = new Label("指令积木 & 运行");
        blockTitle.getStyleClass().add("wb-card-title");
        HBox blockHead = new HBox(7,
                UiIcons.badge(UiIcons.PLAY, 24, 13, "#34d399", "rgba(16,185,129,0.16)", 7),
                blockTitle);
        blockHead.setAlignment(Pos.CENTER_LEFT);

        runBtn.getStyleClass().add("wb-btn-primary");
        runBtn.setGraphic(UiIcons.stroke(UiIcons.PLAY, 12, "#ffffff"));
        runBtn.setMaxWidth(Double.MAX_VALUE);
        runBtn.setOnAction(e -> runCurrentScript());

        stopBtn.getStyleClass().add("wb-btn-danger");
        stopBtn.setGraphic(UiIcons.stroke(UiIcons.STOP_CIRCLE, 12, "#f87171"));
        stopBtn.setMaxWidth(Double.MAX_VALUE);
        stopBtn.setDisable(true);
        stopBtn.setOnAction(e -> stopScript());

        Label insertLbl = new Label("一键插入指令模板");
        insertLbl.getStyleClass().add("wb-kv-label");

        VBox blocks = new VBox(6,
                snippetBtn("触摸点击 (tap)", "input tap 540 1200"),
                snippetBtn("屏幕滑动 (swipe)", "input swipe 540 1600 540 600 300"),
                snippetBtn("返回 / 主页按键", "input keyevent 4\nsleep 0.5\ninput keyevent 3"),
                snippetBtn("输入英文文本", "input text hello"),
                snippetBtn("延时等待 1 秒", "sleep 1"),
                snippetBtn("循环执行 3 次", "repeat 3\n  echo 第 %ITER% 次执行\n  sleep 1\nend"),
                snippetBtn("读取机型与电量", "echo 读取设备状态\ngetprop ro.product.model\ndumpsys battery | head -n 8"));

        Label tip = new Label("自动按当前所选设备路由到 ADB 或 HDC Shell，支持导入常见 .bat 脚本。");
        tip.getStyleClass().add("wb-hint");
        tip.setWrapText(true);

        VBox rightCard = new VBox(9, blockHead, runBtn, stopBtn, insertLbl, blocks, tip);
        rightCard.getStyleClass().add("wb-card");
        rightCard.setMinWidth(0);

        add(leftCard, 0, 0);
        add(midCard, 1, 0);
        add(rightCard, 2, 0);
        GridPane.setVgrow(leftCard, Priority.ALWAYS);
        GridPane.setVgrow(midCard, Priority.ALWAYS);
        GridPane.setVgrow(rightCard, Priority.ALWAYS);

        reloadList(true);
    }

    private void reloadList(boolean selectFirst) {
        List<String> names = runner.listScripts();
        String prev = scriptList.getSelectionModel().getSelectedItem();
        scriptList.getItems().setAll(names);
        if (prev != null && names.contains(prev)) {
            scriptList.getSelectionModel().select(prev);
        } else if (selectFirst && !names.isEmpty()) {
            scriptList.getSelectionModel().select(0);
        }
    }

    private void createNewScript() {
        TextInputDialog dlg = new TextInputDialog("新脚本.txt");
        dlg.setTitle("新建自动化脚本");
        dlg.setHeaderText("请输入脚本文件名");
        dlg.setContentText("文件名:");
        dlg.showAndWait().ifPresent(name -> {
            if (name.isBlank()) return;
            String finalName = name.contains(".") ? name.trim() : name.trim() + ".txt";
            runner.saveScript(finalName, "# " + finalName + "\necho 开始执行\n");
            reloadList(false);
            scriptList.getSelectionModel().select(finalName);
            statusSink.accept("✅ 已新建脚本 " + finalName);
        });
    }

    private void saveCurrent() {
        String name = scriptList.getSelectionModel().getSelectedItem();
        if (name == null || name.isBlank()) {
            name = "未命名脚本.txt";
        }
        if (runner.saveScript(name, editor.getText())) {
            reloadList(false);
            scriptList.getSelectionModel().select(name);
            statusSink.accept("✅ 已保存脚本 " + name);
        }
    }

    private void deleteSelected() {
        String name = scriptList.getSelectionModel().getSelectedItem();
        if (name == null) return;
        runner.deleteScript(name);
        editor.clear();
        editingTitle.setText("未命名脚本");
        reloadList(true);
        statusSink.accept("已删除脚本 " + name);
    }

    private void importScript() {
        FileChooser fc = new FileChooser();
        fc.setTitle("导入 .bat / .txt 控机脚本");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("脚本文件", "*.bat", "*.txt", "*.sh"));
        File f = fc.showOpenDialog(getScene() != null ? getScene().getWindow() : null);
        if (f == null) return;
        try {
            String text = Files.readString(f.toPath(), StandardCharsets.UTF_8);
            runner.saveScript(f.getName(), text);
            reloadList(false);
            scriptList.getSelectionModel().select(f.getName());
            statusSink.accept("✅ 已导入脚本 " + f.getName());
        } catch (Exception ex) {
            statusSink.accept("导入失败: " + ex.getMessage());
        }
    }

    private void exportScript() {
        String name = scriptList.getSelectionModel().getSelectedItem();
        FileChooser fc = new FileChooser();
        fc.setTitle("导出脚本");
        fc.setInitialFileName(name != null ? name : "unilink-script.txt");
        File f = fc.showSaveDialog(getScene() != null ? getScene().getWindow() : null);
        if (f == null) return;
        try {
            Files.writeString(f.toPath(), editor.getText(), StandardCharsets.UTF_8);
            statusSink.accept("✅ 已导出至 " + f.getAbsolutePath());
        } catch (Exception ex) {
            statusSink.accept("导出失败: " + ex.getMessage());
        }
    }

    private void runCurrentScript() {
        if (running) return;
        DeviceInfo d = deviceSupplier.get();
        if (d == null) {
            statusSink.accept("请先在上方选择一台在线设备");
            return;
        }
        saveCurrent();
        String code = editor.getText();
        running = true;
        cancelled.set(false);
        runBtn.setDisable(true);
        stopBtn.setDisable(false);
        statePill.setText("运行中");
        statePill.getStyleClass().setAll("wb-pill-live");
        outputArea.clear();

        Thread t = new Thread(() -> {
            try {
                runner.execute(code, d, adb, hdc, cancelled, line -> Platform.runLater(() -> {
                    outputArea.appendText(line + "\n");
                    outputArea.setScrollTop(Double.MAX_VALUE);
                }));
            } finally {
                running = false;
                Platform.runLater(() -> {
                    runBtn.setDisable(false);
                    stopBtn.setDisable(true);
                    statePill.setText(cancelled.get() ? "已中止" : "已完成");
                    statePill.getStyleClass().setAll("wb-pill-neutral");
                });
            }
        }, "lab-script-exec");
        t.setDaemon(true);
        t.start();
    }

    public void stopScript() {
        cancelled.set(true);
    }

    private Button snippetBtn(String title, String snippet) {
        Button b = new Button(title);
        b.getStyleClass().add("wb-hw-btn");
        b.setMaxWidth(Double.MAX_VALUE);
        b.setStyle("-fx-alignment: CENTER_LEFT; -fx-padding: 6 10 6 10; -fx-font-size: 11.5px;");
        b.setOnAction(e -> {
            String cur = editor.getText();
            String prefix = (cur.isEmpty() || cur.endsWith("\n")) ? "" : "\n";
            editor.appendText(prefix + snippet + "\n");
            editor.requestFocus();
        });
        return b;
    }

    private static Button smallBtn(String text, String svg, String color, String styleClass, Runnable action) {
        Button b = new Button(text);
        b.getStyleClass().add(styleClass);
        b.setGraphic(UiIcons.stroke(svg, 11.5, color));
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setOnAction(e -> action.run());
        return b;
    }
}
