package com.hnscrcpy.ui;

import com.hnscrcpy.agent.AgentConfigStore;
import com.hnscrcpy.agent.LocalMcpServer;
import com.hnscrcpy.agent.MiniJson;
import com.hnscrcpy.agent.OpenAiCompatClient;
import com.hnscrcpy.agent.PhoneAgentEngine;
import com.hnscrcpy.agent.PhoneAgentToolkit;
import com.hnscrcpy.agent.TokenUsageTracker;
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
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.StringConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * UniLink AI 独立悬浮联控窗（按视觉设计稿实现）：
 * - 左侧精简对话舱（顶栏：模型胶囊 + 实时 Token 药丸与折叠明细卡 + 齿轮设置/置顶/新对话；纯净对话与可折叠思考抽屉；一体化发送/急停底栏）
 * - 右侧 60 FPS 实时可控手机画面 + Apple Intelligence 风格扫描/点击涟漪/滑动光轨叠层 + 最右侧极细竖排图标条 + 底部单行状态条
 * - 自动响应全局亮色 / 暗黑双主题热切换
 */
public final class AiCopilotWindow {

    private static final Logger log = LoggerFactory.getLogger(AiCopilotWindow.class);

    private final AgentConfigStore config;
    private final PhoneAgentToolkit toolkit;
    private final PhoneAgentEngine engine;
    private final TokenUsageTracker tokenTracker;
    private final LocalMcpServer mcpServer;
    private final AdbClient adb;
    private final HdcClient hdc;
    private final DeviceTweaksService tweaks;

    private final List<DeviceInfo> onlineDevices = new ArrayList<>();
    private volatile DeviceInfo activeDevice;

    private final Stage stage = new Stage();
    private final BorderPane windowRoot = new BorderPane();

    // ---- 左侧对话舱 ----
    private final ComboBox<AgentConfigStore.LlmProfile> modelPicker = new ComboBox<>();
    private final Button tokenPillBtn = new Button("⚡ 0 tok");
    private final VBox tokenPopoverCard = new VBox(8);
    private final Label tokenSummaryLbl = new Label("本轮 0  |  会话 0  |  今日 0");
    private final Region promptBarFill = new Region();
    private final Region compBarFill = new Region();
    private final ListView<TokenUsageTracker.StepRecord> tokenStepList = new ListView<>();
    private boolean tokenPopoverOpen = false;

    private final Button pinBtn = new Button();
    private boolean pinned = false;

    private final VBox chatFeed = new VBox(10);
    private final ScrollPane chatScroll = new ScrollPane(chatFeed);
    private final TextField promptInput = new TextField();
    private final Button sendBtn = new Button();
    private final Button stopBtn = new Button();
    private final List<ThoughtDrawer> thoughtDrawers = new ArrayList<>();
    private ThoughtDrawer activeThoughtDrawer;

    // ---- 右侧实时画面 + 光效 + 极细竖排条 ----
    private final StackPane screenWell = new StackPane();
    private final VBox placeholderBox = new VBox(10);
    private final AiScreenFxOverlay fxOverlay = new AiScreenFxOverlay();
    private final Label bottomStatusLbl = new Label("等待连接实时画面  |  鼠标点击右侧画面可直接接管");
    private final Button castToggleBtn = new Button();
    private final ComboBox<DeviceInfo> deviceMiniPicker = new ComboBox<>();

    private volatile RemoteMirrorSession mirrorSession;
    private volatile FrameRenderer activeRenderer;
    private volatile String connectedSerial;
    private volatile int devicePhysW = 1080;
    private volatile int devicePhysH = 2400;
    private final AtomicBoolean mirrorConnecting = new AtomicBoolean(false);
    private final AtomicBoolean disposed = new AtomicBoolean(false);

    public AiCopilotWindow(AgentConfigStore config, PhoneAgentToolkit toolkit,
                           PhoneAgentEngine engine, LocalMcpServer mcpServer,
                           AdbClient adb, HdcClient hdc, DeviceTweaksService tweaks) {
        this.config = config;
        this.toolkit = toolkit;
        this.engine = engine;
        this.tokenTracker = engine.tokenTracker();
        this.mcpServer = mcpServer;
        this.adb = adb;
        this.hdc = hdc;
        this.tweaks = tweaks;

        buildWindow();

        engine.setUiListener(ev -> Platform.runLater(() -> handleAgentEvent(ev)));
        engine.setSensitiveConfirmer(this::askSensitiveConfirmation);
        tokenTracker.addListener(() -> Platform.runLater(this::refreshTokenUi));
        WorkbenchStyles.addThemeListener(dark -> Platform.runLater(this::applyCurrentTheme));
        refreshModelPicker();
        refreshTokenUi();
    }

    private void buildWindow() {
        windowRoot.getStyleClass().add("wb-root");

        // ==================== 左侧：精简对话舱 ====================
        modelPicker.setPrefWidth(134);
        modelPicker.setMaxWidth(155);
        modelPicker.setConverter(new StringConverter<>() {
            @Override public String toString(AgentConfigStore.LlmProfile p) { return p == null ? "配置模型" : p.name(); }
            @Override public AgentConfigStore.LlmProfile fromString(String s) { return null; }
        });
        modelPicker.setOnAction(e -> {
            AgentConfigStore.LlmProfile p = modelPicker.getValue();
            if (p != null) config.setActiveProfileName(p.name());
        });

        tokenPillBtn.getStyleClass().add("wb-pill-live");
        tokenPillBtn.setStyle("-fx-cursor: hand; -fx-padding: 4 10 4 10; -fx-font-size: 11px;");
        tokenPillBtn.setTooltip(new Tooltip("点击展开/收起 Token 消耗详情与单步明细"));
        tokenPillBtn.setMinWidth(Region.USE_PREF_SIZE);
        tokenPillBtn.setOnAction(e -> toggleTokenPopover());

        Button settingsBtn = iconToolBtn(UiIcons.SETTINGS, "#64748b", "模型模板、步数、记忆、定时与 MCP 设置", this::openSettingsModal);
        pinBtn.getStyleClass().add("wb-btn-secondary");
        pinBtn.setGraphic(UiIcons.stroke(UiIcons.PIN, 13.5, "#64748b"));
        pinBtn.setStyle("-fx-padding: 5 7 5 7;");
        pinBtn.setTooltip(new Tooltip("窗口置顶 / 取消置顶"));
        pinBtn.setOnAction(e -> togglePin());

        Button newChatBtn = iconToolBtn(UiIcons.MESSAGE_PLUS, "#64748b", "开启新对话", () -> {
            engine.clearConversation();
            chatFeed.getChildren().clear();
            thoughtDrawers.clear();
            activeThoughtDrawer = null;
            addMinimalWelcome();
        });

        Region topSp = new Region();
        HBox.setHgrow(topSp, Priority.ALWAYS);
        HBox leftTopBar = new HBox(7,
                UiIcons.badge(UiIcons.SPARKLES, 26, 13.5, "#6366f1", "rgba(99,102,241,0.16)", 8),
                modelPicker, tokenPillBtn, topSp, settingsBtn, pinBtn, newChatBtn);
        leftTopBar.setAlignment(Pos.CENTER_LEFT);
        leftTopBar.setPadding(new Insets(10, 12, 8, 12));

        buildTokenPopoverCard();

        chatFeed.setPadding(new Insets(10, 12, 10, 12));
        chatScroll.setFitToWidth(true);
        chatScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        chatScroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(chatScroll, Priority.ALWAYS);
        addMinimalWelcome();

        // 一体化底部输入栏
        promptInput.setPromptText("给手机下达任务，回车发送…");
        promptInput.getStyleClass().add("wb-input");
        HBox.setHgrow(promptInput, Priority.ALWAYS);
        promptInput.setOnAction(e -> triggerSend());

        sendBtn.getStyleClass().add("wb-btn-primary");
        sendBtn.setGraphic(UiIcons.stroke(UiIcons.SEND, 13, "#ffffff"));
        sendBtn.setStyle("-fx-padding: 7 10 7 10; -fx-background-radius: 9;");
        sendBtn.setTooltip(new Tooltip("发送指令"));
        sendBtn.setOnAction(e -> triggerSend());

        stopBtn.getStyleClass().add("wb-btn-danger");
        stopBtn.setGraphic(UiIcons.stroke(UiIcons.STOP_CIRCLE, 13, "#ef4444"));
        stopBtn.setStyle("-fx-padding: 7 9 7 9; -fx-background-radius: 9;");
        stopBtn.setTooltip(new Tooltip("一键急停当前 AI 操作"));
        stopBtn.setOnAction(e -> {
            engine.cancelCurrentRun();
            mcpServer.setEmergencyStopped(true);
            fxOverlay.stopAll();
            sendBtn.setDisable(false);
            setBottomStatus("⛔ 已急停并清理当前任务，可直接输入新指令");
        });

        HBox composerRow = new HBox(6, promptInput, sendBtn, stopBtn);
        composerRow.setAlignment(Pos.CENTER_LEFT);
        composerRow.setPadding(new Insets(8, 12, 12, 12));

        VBox leftPane = new VBox(0, leftTopBar, tokenPopoverCard, chatScroll, composerRow);
        leftPane.setMinWidth(320);
        leftPane.setPrefWidth(395);

        // ==================== 右侧：实时可控手机画面 + 极细竖排条 ====================
        deviceMiniPicker.setPromptText("选择手机");
        deviceMiniPicker.setPrefWidth(190);
        deviceMiniPicker.setConverter(new StringConverter<>() {
            @Override public String toString(DeviceInfo d) { return d == null ? "未连接设备" : "[" + d.platform().label() + "] " + d.displayName(); }
            @Override public DeviceInfo fromString(String s) { return null; }
        });
        deviceMiniPicker.setOnAction(e -> {
            DeviceInfo sel = deviceMiniPicker.getValue();
            if (sel != null && (activeDevice == null || !sel.serial().equals(activeDevice.serial()))) {
                activeDevice = sel;
                updateWindowTitle();
                if (mirrorSession != null) {
                    disconnectMirror();
                    connectMirrorNow();
                }
            }
        });

        Label phTitle = new Label("实时手机画面");
        phTitle.getStyleClass().add("wb-row-title");
        Label phSub = new Label("点击连接即可同步 60 FPS 画面，AI 截屏与点击时呈现实时扫光，鼠标随时可直接点击接管");
        phSub.getStyleClass().add("wb-hint");
        phSub.setWrapText(true);
        phSub.setMaxWidth(240);
        phSub.setStyle("-fx-text-alignment: center;");
        Button startCastBtn = new Button("连接实时画面");
        startCastBtn.getStyleClass().add("wb-btn-primary");
        startCastBtn.setGraphic(UiIcons.stroke(UiIcons.CAST, 12.5, "#ffffff"));
        startCastBtn.setOnAction(e -> connectMirrorNow());

        placeholderBox.getChildren().setAll(
                UiIcons.badge(UiIcons.SMARTPHONE, 46, 22, "#6366f1", "rgba(99,102,241,0.14)", 13),
                phTitle, phSub, deviceMiniPicker, startCastBtn);
        placeholderBox.setAlignment(Pos.CENTER);

        screenWell.getChildren().setAll(placeholderBox);
        screenWell.setMinSize(0, 0);
        screenWell.setPadding(new Insets(12, 8, 10, 12));
        HBox.setHgrow(screenWell, Priority.ALWAYS);

        // 最右侧极细竖排图标条（精简干练，对标设计稿）
        castToggleBtn.getStyleClass().add("wb-hw-btn");
        castToggleBtn.setGraphic(UiIcons.stroke(UiIcons.CAST, 14, "#6366f1"));
        castToggleBtn.setTooltip(new Tooltip("连接 / 断开实时画面"));
        castToggleBtn.setStyle("-fx-padding: 8;");
        castToggleBtn.setOnAction(e -> {
            if (mirrorSession != null || mirrorConnecting.get()) disconnectMirror();
            else connectMirrorNow();
        });

        VBox slimRail = new VBox(8,
                castToggleBtn,
                railActionBtn(UiIcons.CAMERA, "#10b981", "截屏保存到 Mac", this::captureScreenshot),
                railKeyBtn(UiIcons.VOLUME_UP, "#64748b", "音量 +", 24, 16),
                railKeyBtn(UiIcons.VOLUME_DOWN, "#64748b", "音量 −", 25, 17),
                railKeyBtn(UiIcons.LOCK, "#f59e0b", "锁屏 / 唤醒", 26, 18),
                spacerV(),
                railKeyBtn(UiIcons.BACK_ARROW, "#64748b", "返回", 4, 2),
                railKeyBtn(UiIcons.CIRCLE, "#6366f1", "主页", 3, 1),
                railKeyBtn(UiIcons.SQUARE, "#8b5cf6", "多任务", 187, 2078));
        slimRail.setAlignment(Pos.TOP_CENTER);
        slimRail.setPadding(new Insets(12, 10, 12, 4));
        slimRail.setMinWidth(48);
        slimRail.setMaxWidth(48);

        HBox rightBody = new HBox(4, screenWell, slimRail);
        VBox.setVgrow(rightBody, Priority.ALWAYS);

        bottomStatusLbl.getStyleClass().add("wb-mono-sub");
        bottomStatusLbl.setPadding(new Insets(5, 12, 7, 12));
        bottomStatusLbl.setMaxWidth(Double.MAX_VALUE);

        VBox rightPane = new VBox(0, rightBody, bottomStatusLbl);
        rightPane.setMinWidth(340);

        SplitPane split = new SplitPane(leftPane, rightPane);
        split.setDividerPositions(0.45);
        windowRoot.setCenter(split);

        Scene scene = new Scene(windowRoot, 920, 680);
        scene.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl());
        stage.setScene(scene);
        stage.setMinWidth(740);
        stage.setMinHeight(540);
        stage.setTitle("UniLink AI 悬浮联控");
        stage.setOnCloseRequest(e -> {
            e.consume();
            hideWindow();
        });
    }

    private void buildTokenPopoverCard() {
        tokenSummaryLbl.getStyleClass().add("wb-row-title");
        tokenSummaryLbl.setStyle("-fx-font-size: 11.5px;");

        promptBarFill.setStyle("-fx-background-color: #6366f1; -fx-background-radius: 3;");
        promptBarFill.setPrefHeight(5);
        compBarFill.setStyle("-fx-background-color: #10b981; -fx-background-radius: 3;");
        compBarFill.setPrefHeight(5);
        HBox barRow = new HBox(2, promptBarFill, compBarFill);
        barRow.setMaxWidth(Double.MAX_VALUE);
        barRow.setStyle("-fx-background-color: rgba(148,163,184,0.18); -fx-background-radius: 3; -fx-padding: 1;");

        tokenStepList.setPrefHeight(110);
        tokenStepList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(TokenUsageTracker.StepRecord r, boolean empty) {
                super.updateItem(r, empty);
                if (empty || r == null) { setText(null); return; }
                String tag = r.estimated() ? "≈" : "";
                String reason = r.reasoningTokens() > 0 ? (" · 思 " + r.reasoningTokens()) : "";
                setText(r.time() + "  " + tag + r.totalTokens() + " tok  (入 " + r.promptTokens()
                        + " / 出 " + r.completionTokens() + reason + ") · " + r.latencyMs() + "ms");
                setStyle("-fx-font-family: 'SF Mono','Menlo',monospace; -fx-font-size: 10.5px; -fx-padding: 2 4 2 4;");
            }
        });

        Button resetSess = new Button("清零会话");
        resetSess.getStyleClass().add("wb-btn-secondary");
        resetSess.setStyle("-fx-padding: 2 8 2 8; -fx-font-size: 10.5px;");
        resetSess.setOnAction(e -> tokenTracker.resetSession());

        Button resetToday = new Button("重置今日");
        resetToday.getStyleClass().add("wb-btn-secondary");
        resetToday.setStyle("-fx-padding: 2 8 2 8; -fx-font-size: 10.5px;");
        resetToday.setOnAction(e -> tokenTracker.resetToday());

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox actions = new HBox(6, new Label("单步消耗明细（紫=输入 / 绿=输出）"), sp, resetSess, resetToday);
        actions.setAlignment(Pos.CENTER_LEFT);
        ((Label) actions.getChildren().get(0)).getStyleClass().add("wb-hint");

        tokenPopoverCard.getChildren().setAll(tokenSummaryLbl, barRow, actions, tokenStepList);
        tokenPopoverCard.getStyleClass().add("wb-card");
        tokenPopoverCard.setPadding(new Insets(10, 12, 10, 12));
        VBox.setMargin(tokenPopoverCard, new Insets(0, 12, 6, 12));
        tokenPopoverCard.setVisible(false);
        tokenPopoverCard.setManaged(false);
    }

    private void toggleTokenPopover() {
        tokenPopoverOpen = !tokenPopoverOpen;
        tokenPopoverCard.setVisible(tokenPopoverOpen);
        tokenPopoverCard.setManaged(tokenPopoverOpen);
    }

    private void refreshTokenUi() {
        TokenUsageTracker.Snapshot s = tokenTracker.snapshot();
        String approx = s.anyEstimated() ? "≈ " : "";
        tokenPillBtn.setText("⚡ " + approx + TokenUsageTracker.formatCompact(s.sessionTotal()) + " tok");
        tokenSummaryLbl.setText(String.format("本轮 %s  |  会话 %s（%d次）  |  今日 %s",
                TokenUsageTracker.formatCompact(s.turnTotal()),
                TokenUsageTracker.formatCompact(s.sessionTotal()),
                s.sessionCalls(),
                TokenUsageTracker.formatCompact(s.todayTotal())));
        long total = Math.max(1, s.sessionTotal());
        double pRatio = s.sessionPrompt() / (double) total;
        double cRatio = s.sessionCompletion() / (double) total;
        promptBarFill.setPrefWidth(Math.max(4, 280 * pRatio));
        compBarFill.setPrefWidth(Math.max(4, 280 * cRatio));
        tokenStepList.getItems().setAll(s.recentSteps());
        updateBottomStatusWithTokens(null);
    }

    public void showForDevice(DeviceInfo preferred) {
        if (preferred != null) {
            activeDevice = preferred;
            deviceMiniPicker.setValue(preferred);
        } else if (activeDevice == null && !onlineDevices.isEmpty()) {
            activeDevice = onlineDevices.stream().filter(DeviceInfo::isAndroid).findFirst().orElse(onlineDevices.get(0));
            deviceMiniPicker.setValue(activeDevice);
        }
        updateWindowTitle();
        applyCurrentTheme();
        if (!stage.isShowing()) {
            stage.show();
        }
        stage.toFront();
        stage.requestFocus();
        if (activeDevice != null && mirrorSession == null && !mirrorConnecting.get()) {
            connectMirrorNow();
        }
    }

    public void hideWindow() {
        disconnectMirror();
        stage.hide();
    }

    public boolean isShowing() {
        return stage.isShowing();
    }

    public void setDevices(List<DeviceInfo> list) {
        onlineDevices.clear();
        if (list != null) onlineDevices.addAll(list);
        deviceMiniPicker.getItems().setAll(onlineDevices);
        if (activeDevice != null && onlineDevices.stream().anyMatch(d -> d.serial().equals(activeDevice.serial()))) {
            activeDevice = onlineDevices.stream().filter(d -> d.serial().equals(activeDevice.serial())).findFirst().orElse(null);
            deviceMiniPicker.setValue(activeDevice);
        } else if (!onlineDevices.isEmpty()) {
            activeDevice = onlineDevices.stream().filter(DeviceInfo::isAndroid).findFirst().orElse(onlineDevices.get(0));
            deviceMiniPicker.setValue(activeDevice);
        } else {
            activeDevice = null;
            deviceMiniPicker.setValue(null);
        }
        updateWindowTitle();
    }

    public DeviceInfo activeDevice() {
        return activeDevice;
    }

    /** 零延迟抓取悬浮联控窗右侧 60 FPS 实时画面最新帧（未连接或设备不匹配时返回 null）。 */
    public java.awt.image.BufferedImage captureLiveFrame(DeviceInfo target) {
        FrameRenderer r = activeRenderer;
        if (target == null || r == null || mirrorSession == null || !target.serial().equals(connectedSerial)) {
            return null;
        }
        return r.snapshotCurrentFrame();
    }

    public void dispose() {
        disposed.set(true);
        disconnectMirror();
        stage.close();
    }

    private void updateWindowTitle() {
        DeviceInfo d = activeDevice;
        stage.setTitle(d == null ? "UniLink AI 悬浮联控" : "UniLink AI — " + d.displayName());
    }

    private void applyCurrentTheme() {
        if (stage.getScene() != null) {
            stage.getScene().getStylesheets().setAll(WorkbenchStyles.stylesheetUrl());
        }
    }

    private void togglePin() {
        pinned = !pinned;
        stage.setAlwaysOnTop(pinned);
        pinBtn.setGraphic(UiIcons.stroke(UiIcons.PIN, 13.5, pinned ? "#6366f1" : "#64748b"));
        setBottomStatus(pinned ? "📌 窗口已置顶" : "已取消窗口置顶");
    }

    // ==================== 聊天与实时光效联动 ====================

    private void addMinimalWelcome() {
        Label h = new Label("直接说你想让手机做什么");
        h.getStyleClass().add("wb-card-title");
        Label sub = new Label("零安装无线 ADB 控制 · 支持中文剪贴板粘贴 · 右侧画面实时扫光与鼠标随时接管");
        sub.getStyleClass().add("wb-hint");
        sub.setWrapText(true);
        VBox box = new VBox(4, h, sub);
        box.getStyleClass().add("wb-chat-ai");
        chatFeed.getChildren().add(box);
    }

    private void triggerSend() {
        String text = promptInput.getText() == null ? "" : promptInput.getText().trim();
        if (text.isEmpty()) return;
        promptInput.clear();
        mcpServer.setEmergencyStopped(false);

        Label msgLbl = new Label(text);
        msgLbl.setWrapText(true);
        msgLbl.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 12.5px;");
        VBox bubble = new VBox(msgLbl);
        bubble.getStyleClass().add("wb-chat-user");
        bubble.setMaxWidth(310);
        HBox row = new HBox(bubble);
        row.setAlignment(Pos.CENTER_RIGHT);
        chatFeed.getChildren().add(row);
        activeThoughtDrawer = null;
        scrollToBottom();

        sendBtn.setDisable(true);
        engine.sendUserMessage(text);
    }

    private ThoughtDrawer ensureThoughtDrawer() {
        if (activeThoughtDrawer == null) {
            activeThoughtDrawer = new ThoughtDrawer();
            thoughtDrawers.add(activeThoughtDrawer);
            chatFeed.getChildren().add(activeThoughtDrawer);
        }
        return activeThoughtDrawer;
    }

    private void handleAgentEvent(PhoneAgentEngine.AgentEvent ev) {
        switch (ev.type()) {
            case INFO -> {
                updateBottomStatusWithTokens(ev.title());
                if (ev.title().startsWith("⏰") || ev.title().startsWith("已急停") || ev.title().startsWith("外部")) {
                    ensureThoughtDrawer().appendEntry(ev.title(), ev.body(), null, "#6366f1");
                }
            }
            case THINKING -> {
                ensureThoughtDrawer().appendEntry("💭 " + ev.title(), ev.body(), null, "#8b5cf6");
                scrollToBottom();
            }
            case TOOL_CALL -> {
                triggerScreenFxForTool(ev.toolName(), ev.toolArgs());
                ensureThoughtDrawer().appendEntry("▸ " + ev.title(), ev.body(), null, "#0284c7");
                updateBottomStatusWithTokens("AI 执行：" + ev.title());
                scrollToBottom();
            }
            case TOOL_RESULT -> {
                triggerResolvedTapFx(ev.toolName(), ev.toolArgs());
                ensureThoughtDrawer().appendEntry("✓ " + ev.title(), ev.body(), ev.imageBase64Jpeg(), "#059669");
                scrollToBottom();
            }
            case ASSISTANT -> {
                if (activeThoughtDrawer != null) activeThoughtDrawer.markFinished();
                Label body = new Label(ev.body());
                body.setWrapText(true);
                body.getStyleClass().add("wb-body-text");
                body.setStyle("-fx-font-size: 12.5px;");
                Button copy = new Button("复制");
                copy.getStyleClass().add("wb-btn-secondary");
                copy.setStyle("-fx-padding: 1 7 1 7; -fx-font-size: 10px;");
                copy.setOnAction(e -> copyToClipboard(ev.body()));
                Region sp = new Region();
                HBox.setHgrow(sp, Priority.ALWAYS);
                Label tag = new Label(ev.title());
                tag.getStyleClass().add("wb-kv-label");
                VBox bubble = new VBox(5, new HBox(6, tag, sp, copy), body);
                bubble.getStyleClass().add("wb-chat-ai");
                bubble.setMaxWidth(340);
                chatFeed.getChildren().add(bubble);
                activeThoughtDrawer = null;
                updateBottomStatusWithTokens("✅ 完成");
                scrollToBottom();
            }
            case ERROR -> {
                ensureThoughtDrawer().appendEntry("⚠ " + ev.title(), ev.body(), null, "#dc2626");
                ensureThoughtDrawer().setExpanded(true, false);
                updateBottomStatusWithTokens("⚠ " + ev.title());
                scrollToBottom();
            }
            case DONE -> {
                if (activeThoughtDrawer != null) {
                    activeThoughtDrawer.markFinished();
                    activeThoughtDrawer = null;
                }
                sendBtn.setDisable(false);
            }
        }
    }

    /** 根据 AI 调用的手机工具类型，在右侧实时画面精准触发扫光 / 图片像素点击涟漪 / 滑动光轨 / 输入浮标。 */
    private void triggerScreenFxForTool(String toolName, Map<String, Object> args) {
        if (toolName == null || mirrorSession == null) return;
        Map<String, Object> a = args != null ? args : Map.of();
        int[] sent = toolkit.lastSentSize(activeDevice);
        int sw = sent[0], sh = sent[1];
        switch (toolName) {
            case "phone_observe" -> fxOverlay.triggerScan("✦ 视觉扫描 & SoM 控件标注…");
            case "phone_screenshot" -> fxOverlay.triggerScan("✦ 视觉扫描截屏中…");
            case "phone_ui_tree" -> fxOverlay.triggerScan("✦ 解析界面控件树…");
            case "phone_tap" -> {
                int x = MiniJson.intVal(a, "x", sw / 2);
                int y = MiniJson.intVal(a, "y", sh / 2);
                fxOverlay.triggerTap(x, y, sw, sh, "✦ 点击 (" + x + "," + y + ")");
            }
            case "phone_long_press" -> {
                int x = MiniJson.intVal(a, "x", sw / 2);
                int y = MiniJson.intVal(a, "y", sh / 2);
                fxOverlay.triggerTap(x, y, sw, sh, "✦ 长按");
            }
            case "phone_swipe" -> fxOverlay.triggerSwipe(
                    MiniJson.intVal(a, "x1", sw / 2), MiniJson.intVal(a, "y1", (int) (sh * 0.75)),
                    MiniJson.intVal(a, "x2", sw / 2), MiniJson.intVal(a, "y2", (int) (sh * 0.25)),
                    sw, sh);
            case "phone_input_text" -> fxOverlay.triggerInputToast(MiniJson.str(a, "text", ""));
            default -> { }
        }
    }

    private void triggerResolvedTapFx(String toolName, Map<String, Object> args) {
        if (mirrorSession == null || args == null) return;
        if (!"phone_tap_element".equals(toolName) && !"phone_tap_text".equals(toolName)) return;
        int nx = MiniJson.intVal(args, "_fx_nx", -1);
        int ny = MiniJson.intVal(args, "_fx_ny", -1);
        if (nx >= 0 && ny >= 0) {
            String lbl = "phone_tap_element".equals(toolName)
                    ? "✦ 精准点击 [" + MiniJson.intVal(args, "id", 0) + "]"
                    : "✦ 点击「" + MiniJson.str(args, "text", "") + "」";
            fxOverlay.triggerTap(nx, ny, 1000, 1000, lbl);
        }
    }

    public CompletableFuture<Boolean> askSensitiveConfirmationPublic(String toolName, Map<String, Object> args) {
        return askSensitiveConfirmation(toolName, args);
    }

    private CompletableFuture<Boolean> askSensitiveConfirmation(String toolName, Map<String, Object> args) {
        CompletableFuture<Boolean> fut = new CompletableFuture<>();
        Platform.runLater(() -> {
            Label t = new Label("⚠ 敏感操作待批准：" + toolName);
            t.setStyle("-fx-font-weight: bold; -fx-font-size: 12px;");
            Label d = new Label(MiniJson.stringify(args));
            d.setWrapText(true);
            d.getStyleClass().add("wb-mono-sub");
            Button ok = new Button("批准");
            ok.getStyleClass().add("wb-btn-emerald");
            Button deny = new Button("拒绝");
            deny.getStyleClass().add("wb-btn-danger");
            VBox card = new VBox(6, t, d, new HBox(8, ok, deny));
            card.getStyleClass().add("wb-danger-banner");
            ok.setOnAction(e -> { ok.setDisable(true); deny.setDisable(true); fut.complete(true); });
            deny.setOnAction(e -> { ok.setDisable(true); deny.setDisable(true); fut.complete(false); });
            chatFeed.getChildren().add(card);
            scrollToBottom();
        });
        return fut;
    }

    // ==================== 右侧实时投屏 + 光效叠层 ====================

    private void connectMirrorNow() {
        DeviceInfo d = activeDevice;
        if (d == null) {
            setBottomStatus("当前无在线手机，请先在 UniLink 设备中心连接");
            return;
        }
        if (!mirrorConnecting.compareAndSet(false, true)) return;
        disconnectMirrorInternal();

        FrameRenderer renderer = new FrameRenderer();
        ImageView view = renderer.getView();
        view.setPreserveRatio(true);
        view.setSmooth(true);
        Rectangle clip = new Rectangle();
        clip.setArcWidth(24);
        clip.setArcHeight(24);
        clip.widthProperty().bind(view.layoutBoundsProperty().map(b -> b.getWidth()));
        clip.heightProperty().bind(view.layoutBoundsProperty().map(b -> b.getHeight()));
        view.setClip(clip);
        DropShadow shadow = new DropShadow();
        shadow.setRadius(18);
        shadow.setOffsetY(6);
        shadow.setColor(Color.rgb(15, 23, 42, 0.28));
        view.setEffect(shadow);

        view.fitWidthProperty().bind(screenWell.widthProperty().subtract(20));
        view.fitHeightProperty().bind(screenWell.heightProperty().subtract(20));

        fxOverlay.widthProperty().bind(view.layoutBoundsProperty().map(b -> Math.max(1.0, b.getWidth())));
        fxOverlay.heightProperty().bind(view.layoutBoundsProperty().map(b -> Math.max(1.0, b.getHeight())));
        StackPane stack = new StackPane(view, fxOverlay);
        stack.setAlignment(Pos.CENTER);

        Platform.runLater(() -> {
            screenWell.getChildren().setAll(stack);
            castToggleBtn.setGraphic(UiIcons.stroke(UiIcons.STOP_CIRCLE, 14, "#ef4444"));
            updateBottomStatusWithTokens("正在连接 " + d.displayName() + " 实时画面…");
        });

        Thread t = new Thread(() -> {
            RemoteMirrorSession s = null;
            try {
                VideoConfig cfg = VideoConfig.defaults().withBitRate(12).withFps(60);
                if (d.isAndroid()) {
                    if (adb == null) throw new IllegalStateException("ADB 不可用");
                    s = new AndroidMirrorSession(d.serial(), adb, cfg, false, 1.0f,
                            msg -> updateBottomStatusWithTokens(msg), renderer, null, null);
                } else {
                    s = new MirrorSession(d.serial(), cfg, msg -> updateBottomStatusWithTokens(msg), renderer);
                }
                s.setAutoReconnectPolicy(() -> false);
                s.start();
                if (!mirrorConnecting.get() || disposed.get()) {
                    s.close();
                    return;
                }
                mirrorSession = s;
                activeRenderer = renderer;
                connectedSerial = d.serial();
                RemoteMirrorSession finalS = s;
                Platform.runLater(() -> {
                    InputForwarder forwarder = new InputForwarder(
                            finalS.controller(), finalS.mapper(),
                            () -> view.getLayoutBounds().getWidth(),
                            () -> view.getLayoutBounds().getHeight(),
                            finalS.controlExecutor());
                    forwarder.attach(view);
                    forwarder.setActivityHook(finalS::noteInputActivity);
                    view.imageProperty().addListener((o, ov, img) -> {
                        if (img != null && img.getWidth() > 0 && img.getHeight() > 0) {
                            devicePhysW = (int) img.getWidth();
                            devicePhysH = (int) img.getHeight();
                        }
                    });
                    updateBottomStatusWithTokens("60 FPS · " + d.platform().label() + " · 鼠标可直接接管");
                });
            } catch (Exception ex) {
                log.warn("Copilot mirror start failed: {}", ex.toString());
                if (s != null) { try { s.close(); } catch (Exception ignored) {} }
                Platform.runLater(() -> disconnectMirrorUi("连接画面失败（若已开独立投屏窗请先关闭）"));
            } finally {
                mirrorConnecting.set(false);
            }
        }, "copilot-mirror-" + d.serial());
        t.setDaemon(true);
        t.start();
    }

    private void disconnectMirror() {
        mirrorConnecting.set(false);
        disconnectMirrorInternal();
        Platform.runLater(() -> disconnectMirrorUi("实时画面已断开"));
    }

    private void disconnectMirrorInternal() {
        RemoteMirrorSession s = mirrorSession;
        mirrorSession = null;
        activeRenderer = null;
        connectedSerial = null;
        if (s != null) {
            Thread c = new Thread(() -> { try { s.close(); } catch (Exception ignored) {} }, "copilot-mirror-close");
            c.setDaemon(true);
            c.start();
        }
    }

    private void disconnectMirrorUi(String msg) {
        fxOverlay.stopAll();
        screenWell.getChildren().setAll(placeholderBox);
        castToggleBtn.setGraphic(UiIcons.stroke(UiIcons.CAST, 14, "#6366f1"));
        updateBottomStatusWithTokens(msg);
    }

    private String lastMirrorMsg = "等待连接实时画面";

    private void updateBottomStatusWithTokens(String newMsg) {
        if (newMsg != null && !newMsg.isBlank()) lastMirrorMsg = newMsg;
        TokenUsageTracker.Snapshot snap = tokenTracker.snapshot();
        String merged = lastMirrorMsg + "   |   ⚡ 本轮 "
                + TokenUsageTracker.formatCompact(snap.turnTotal()) + " tok · 会话 "
                + TokenUsageTracker.formatCompact(snap.sessionTotal()) + " tok";
        if (Platform.isFxApplicationThread()) bottomStatusLbl.setText(merged);
        else Platform.runLater(() -> bottomStatusLbl.setText(merged));
    }

    private void setBottomStatus(String msg) {
        updateBottomStatusWithTokens(msg);
    }

    // ==================== 齿轮设置弹窗（模型模板 / 步数 / 记忆定时 / MCP） ====================

    public void openSettingsModal() {
        Stage dlg = new Stage();
        dlg.initModality(Modality.APPLICATION_MODAL);
        if (stage.isShowing()) dlg.initOwner(stage);
        dlg.setTitle("UniLink AI 设置 — 模型模板 · 步数 · 记忆 · 定时 · MCP");

        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(
                new Tab("模型与订阅模板", buildModelSettingsTab()),
                new Tab("记忆与定时任务", buildMemoryCronTab()),
                new Tab("本地 MCP 网关", buildMcpSettingsTab()));

        VBox root = new VBox(tabs);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        root.getStyleClass().add("wb-root");

        Scene scene = new Scene(root, 760, 560);
        scene.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl());
        dlg.setScene(scene);
        dlg.showAndWait();
        refreshModelPicker();
    }

    private Node buildModelSettingsTab() {
        OpenAiCompatClient probe = new OpenAiCompatClient();
        ListView<AgentConfigStore.LlmProfile> list = new ListView<>();
        ComboBox<AgentConfigStore.ProviderPreset> presetCombo = new ComboBox<>();
        Label presetHint = new Label("选择国产官方 API / Coding Plan / OpenCode / 本地模板快速填充");
        presetHint.getStyleClass().add("wb-hint");
        presetHint.setWrapText(true);
        TextField nameF = new TextField();
        TextField urlF = new TextField();
        PasswordField keyF = new PasswordField();
        ComboBox<String> modelC = new ComboBox<>();
        modelC.setEditable(true);
        modelC.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(modelC, Priority.ALWAYS);
        CheckBox visionCk = new CheckBox("启用视觉看屏（关闭时纯走精简 UI 控件树，适配纯代码 Coding Plan）");
        TextField maxStepsF = new TextField(String.valueOf(config.maxSteps()));
        maxStepsF.setPrefWidth(80);
        CheckBox unlCk = new CheckBox("无上限执行");
        unlCk.setSelected(config.isUnlimitedSteps());
        maxStepsF.setDisable(config.isUnlimitedSteps());
        unlCk.setOnAction(e -> { config.setUnlimitedSteps(unlCk.isSelected()); maxStepsF.setDisable(unlCk.isSelected()); });
        Label statusLbl = new Label();
        statusLbl.getStyleClass().add("wb-body-text");
        statusLbl.setWrapText(true);

        Runnable reload = () -> {
            list.getItems().setAll(config.profiles());
            list.getSelectionModel().select(config.activeProfile());
        };
        list.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(AgentConfigStore.LlmProfile p, boolean empty) {
                super.updateItem(p, empty);
                if (empty || p == null) { setText(null); return; }
                setText(p.name() + "  (" + p.model() + ")");
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((o, ov, p) -> {
            if (p != null) {
                nameF.setText(p.name());
                urlF.setText(p.baseUrl());
                keyF.setText(p.apiKey());
                modelC.setValue(p.model());
                visionCk.setSelected(p.visionEnabled());
            }
        });
        reload.run();

        presetCombo.getItems().setAll(AgentConfigStore.PRESETS);
        presetCombo.setMaxWidth(Double.MAX_VALUE);
        presetCombo.setPromptText("一键套用国产官方 API / Coding Plan / OpenCode 模板…");
        presetCombo.setConverter(new StringConverter<>() {
            @Override public String toString(AgentConfigStore.ProviderPreset p) { return p == null ? "" : p.displayName(); }
            @Override public AgentConfigStore.ProviderPreset fromString(String s) { return null; }
        });
        presetCombo.setOnAction(e -> {
            AgentConfigStore.ProviderPreset p = presetCombo.getValue();
            if (p != null) {
                nameF.setText(p.name());
                urlF.setText(p.baseUrl());
                modelC.setValue(p.defaultModel());
                visionCk.setSelected(p.visionDefault());
                presetHint.setText(p.hint());
            }
        });

        Button importOc = new Button("导入 OpenCode 配置");
        importOc.getStyleClass().add("wb-btn-soft");
        importOc.setMaxWidth(Double.MAX_VALUE);
        importOc.setOnAction(e -> {
            List<AgentConfigStore.LlmProfile> imp = AgentConfigStore.importFromOpenCodeFile(AgentConfigStore.defaultOpenCodeConfigPath());
            if (imp.isEmpty()) {
                FileChooser fc = new FileChooser();
                fc.setTitle("选择 opencode.json");
                File f = fc.showOpenDialog(stage);
                if (f != null) imp = AgentConfigStore.importFromOpenCodeFile(f.toPath());
            }
            if (imp.isEmpty()) statusLbl.setText("未找到有效的 OpenCode provider 配置");
            else { imp.forEach(config::upsertProfile); reload.run(); statusLbl.setText("✅ 已导入 " + imp.size() + " 个 OpenCode 渠道"); }
        });

        Button delBtn = new Button("删除选中档案");
        delBtn.getStyleClass().add("wb-btn-danger");
        delBtn.setMaxWidth(Double.MAX_VALUE);
        delBtn.setOnAction(e -> {
            var s = list.getSelectionModel().getSelectedItem();
            if (s != null) { config.removeProfile(s.name()); reload.run(); }
        });

        java.util.function.Supplier<AgentConfigStore.LlmProfile> readForm = () -> {
            String m = modelC.getEditor().getText() != null && !modelC.getEditor().getText().isBlank()
                    ? modelC.getEditor().getText().trim() : (modelC.getValue() == null ? "" : modelC.getValue().trim());
            return new AgentConfigStore.LlmProfile(
                    nameF.getText().isBlank() ? "自定义配置" : nameF.getText().trim(),
                    urlF.getText().trim(), keyF.getText().trim(), m, visionCk.isSelected());
        };

        Button fetchBtn = new Button("拉取模型");
        fetchBtn.getStyleClass().add("wb-btn-secondary");
        fetchBtn.setOnAction(e -> {
            var p = readForm.get();
            statusLbl.setText("正在拉取 /models…");
            new Thread(() -> {
                var ids = probe.fetchModels(p);
                Platform.runLater(() -> {
                    if (ids.isEmpty()) statusLbl.setText("未拉取到模型列表，请直接手填模型名");
                    else { modelC.getItems().setAll(ids); statusLbl.setText("✅ 已拉取 " + ids.size() + " 个模型"); }
                });
            }, "ai-dlg-models").start();
        });

        Button saveBtn = new Button("保存并启用");
        saveBtn.getStyleClass().add("wb-btn-primary");
        saveBtn.setOnAction(e -> {
            try { int ms = Integer.parseInt(maxStepsF.getText().trim()); if (ms >= 1 && ms <= 500) config.setMaxSteps(ms); } catch (Exception ignored) {}
            var p = readForm.get();
            config.upsertProfile(p);
            reload.run();
            refreshModelPicker();
            statusLbl.setText("✅ 已保存并启用「" + p.name() + "」");
        });

        Button pingBtn = new Button("测试连通性");
        pingBtn.getStyleClass().add("wb-btn-emerald");
        pingBtn.setOnAction(e -> {
            var p = readForm.get();
            statusLbl.setText("正在测速…");
            new Thread(() -> {
                var r = probe.testConnection(p);
                Platform.runLater(() -> statusLbl.setText(r.message()));
            }, "ai-dlg-ping").start();
        });

        VBox.setVgrow(list, Priority.ALWAYS);
        VBox left = new VBox(8, new Label("已保存档案"), list, importOc, delBtn);
        VBox right = new VBox(8, presetCombo, presetHint,
                new HBox(8, lbl("档案名"), nameF),
                new HBox(8, lbl("Base URL"), urlF),
                new HBox(8, lbl("API Key"), keyF),
                new HBox(8, lbl("Model"), modelC, fetchBtn),
                visionCk,
                new HBox(8, lbl("最大步数"), maxStepsF, unlCk),
                new HBox(8, saveBtn, pingBtn),
                statusLbl);
        HBox.setHgrow(nameF, Priority.ALWAYS);
        HBox.setHgrow(urlF, Priority.ALWAYS);
        HBox.setHgrow(keyF, Priority.ALWAYS);

        GridPane g = twoCol(33, 67);
        g.setPadding(new Insets(10));
        g.add(left, 0, 0);
        g.add(right, 1, 0);
        return g;
    }

    private Node buildMemoryCronTab() {
        ListView<String> memList = new ListView<>();
        memList.getItems().setAll(config.memories());
        TextField memIn = new TextField();
        memIn.setPromptText("添加偏好记忆…");
        HBox.setHgrow(memIn, Priority.ALWAYS);
        Button addMem = new Button("记住");
        addMem.getStyleClass().add("wb-btn-primary");
        addMem.setOnAction(e -> { config.addMemory(memIn.getText()); memIn.clear(); memList.getItems().setAll(config.memories()); });
        Button delMem = new Button("删除选中记忆");
        delMem.getStyleClass().add("wb-btn-danger");
        delMem.setOnAction(e -> { String s = memList.getSelectionModel().getSelectedItem(); if (s != null) { config.removeMemory(s); memList.getItems().setAll(config.memories()); } });
        VBox.setVgrow(memList, Priority.ALWAYS);

        ListView<AgentConfigStore.ScheduledTask> taskList = new ListView<>();
        taskList.getItems().setAll(config.tasks());
        taskList.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(AgentConfigStore.ScheduledTask t, boolean empty) {
                super.updateItem(t, empty);
                if (empty || t == null) { setText(null); return; }
                setText(t.title() + " · " + ("daily".equals(t.scheduleType()) ? "每天 " + t.scheduleValue() : "每 " + t.scheduleValue() + " 分钟") + " → " + t.prompt());
            }
        });
        TextField tTitle = new TextField(); tTitle.setPromptText("任务名");
        TextField tTime = new TextField("08:30"); tTime.setPrefWidth(72);
        TextField tPrompt = new TextField(); tPrompt.setPromptText("定时执行的自然语言指令");
        HBox.setHgrow(tTitle, Priority.ALWAYS); HBox.setHgrow(tPrompt, Priority.ALWAYS);
        Button addTask = new Button("添加定时");
        addTask.getStyleClass().add("wb-btn-emerald");
        addTask.setOnAction(e -> {
            if (tPrompt.getText().isBlank()) return;
            config.upsertTask(new AgentConfigStore.ScheduledTask(
                    String.valueOf(System.currentTimeMillis()),
                    tTitle.getText().isBlank() ? "定时任务" : tTitle.getText().trim(),
                    tPrompt.getText().trim(), "daily", tTime.getText().trim(), true));
            tTitle.clear(); tPrompt.clear(); taskList.getItems().setAll(config.tasks());
        });
        Button delTask = new Button("删除选中任务");
        delTask.getStyleClass().add("wb-btn-danger");
        delTask.setOnAction(e -> { var s = taskList.getSelectionModel().getSelectedItem(); if (s != null) { config.removeTask(s.id()); taskList.getItems().setAll(config.tasks()); } });
        VBox.setVgrow(taskList, Priority.ALWAYS);

        GridPane g = twoCol(46, 54);
        g.setPadding(new Insets(10));
        g.add(new VBox(8, new Label("长期记忆"), new HBox(6, memIn, addMem), memList, delMem), 0, 0);
        g.add(new VBox(8, new Label("每天定时任务"), new HBox(6, tTitle, tTime), new HBox(6, tPrompt, addTask), taskList, delTask), 1, 0);
        return g;
    }

    private Node buildMcpSettingsTab() {
        Button toggleBtn = new Button(mcpServer.isRunning() ? "停止本地 MCP" : "启动本地 MCP");
        toggleBtn.getStyleClass().add(mcpServer.isRunning() ? "wb-btn-danger" : "wb-btn-primary");
        TextArea snippet = new TextArea(mcpServer.hermesYamlSnippet());
        snippet.setEditable(false);
        snippet.getStyleClass().add("wb-terminal");
        VBox.setVgrow(snippet, Priority.ALWAYS);

        toggleBtn.setOnAction(e -> {
            try {
                if (mcpServer.isRunning()) {
                    mcpServer.stop();
                    toggleBtn.setText("启动本地 MCP");
                    toggleBtn.getStyleClass().setAll("wb-btn-primary");
                } else {
                    mcpServer.start();
                    toggleBtn.setText("停止本地 MCP");
                    toggleBtn.getStyleClass().setAll("wb-btn-danger");
                }
            } catch (Exception ignored) { }
        });

        CheckBox confirmCk = new CheckBox("敏感操作前弹窗人工批准");
        confirmCk.setSelected(config.isConfirmSensitive());
        confirmCk.setOnAction(e -> config.setConfirmSensitive(confirmCk.isSelected()));

        CheckBox shellCk = new CheckBox("允许 AI 调用 phone_shell 命令");
        shellCk.setSelected(config.isAllowShell());
        shellCk.setOnAction(e -> { config.setAllowShell(shellCk.isSelected()); toolkit.setAllowShellTool(shellCk.isSelected()); });

        Button copyHermes = new Button("复制 Hermes YAML");
        copyHermes.getStyleClass().add("wb-btn-soft");
        copyHermes.setOnAction(e -> { snippet.setText(mcpServer.hermesYamlSnippet()); copyToClipboard(mcpServer.hermesYamlSnippet()); });

        Button copyJson = new Button("复制通用 MCP JSON");
        copyJson.getStyleClass().add("wb-btn-secondary");
        copyJson.setOnAction(e -> { snippet.setText(mcpServer.standardMcpJsonSnippet()); copyToClipboard(mcpServer.standardMcpJsonSnippet()); });

        VBox box = new VBox(10,
                new HBox(8, toggleBtn, copyHermes, copyJson),
                confirmCk, shellCk, snippet);
        box.setPadding(new Insets(10));
        return box;
    }

    private void refreshModelPicker() {
        modelPicker.getItems().setAll(config.profiles());
        modelPicker.setValue(config.activeProfile());
    }

    // ==================== 辅助组件 ====================

    private final class ThoughtDrawer extends VBox {
        private final Label chevron = new Label("▸");
        private final Label summary = new Label("思考与执行过程…");
        private final VBox body = new VBox(5);
        private boolean expanded = false;
        private boolean userToggled = false;
        private int steps = 0;
        private boolean finished = false;

        ThoughtDrawer() {
            setSpacing(5);
            setMaxWidth(340);
            getStyleClass().add("wb-chat-step");
            chevron.setStyle("-fx-text-fill: #6366f1; -fx-font-weight: bold; -fx-font-size: 11.5px;");
            summary.setStyle("-fx-font-weight: bold; -fx-font-size: 11px;");
            summary.getStyleClass().add("wb-body-text");
            HBox head = new HBox(6, chevron, summary);
            head.setAlignment(Pos.CENTER_LEFT);
            head.setStyle("-fx-cursor: hand;");
            head.setOnMouseClicked(e -> setExpanded(!expanded, true));
            body.setPadding(new Insets(4, 0, 2, 9));
            body.setStyle("-fx-border-color: transparent transparent transparent rgba(99,102,241,0.32); -fx-border-width: 0 0 0 2;");
            getChildren().addAll(head, body);
            applyState();
        }

        void appendEntry(String title, String text, String imgB64, String color) {
            steps++;
            Label t = new Label(title);
            t.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: " + color + ";");
            VBox item = new VBox(2, t);
            if (text != null && !text.isBlank()) {
                Label b = new Label(text.length() > 600 ? text.substring(0, 600) + "…" : text);
                b.setWrapText(true);
                b.getStyleClass().add("wb-mono-sub");
                item.getChildren().add(b);
            }
            if (imgB64 != null && !imgB64.isBlank()) {
                try {
                    Image img = new Image(new ByteArrayInputStream(Base64.getDecoder().decode(imgB64)));
                    ImageView iv = new ImageView(img);
                    iv.setFitHeight(110);
                    iv.setPreserveRatio(true);
                    item.getChildren().add(iv);
                } catch (Exception ignored) { }
            }
            body.getChildren().add(item);
            refreshTitle();
        }

        void markFinished() {
            finished = true;
            if (!userToggled) expanded = false;
            applyState();
            refreshTitle();
        }

        void setExpanded(boolean exp, boolean byUser) {
            this.expanded = exp;
            if (byUser) this.userToggled = true;
            applyState();
            refreshTitle();
        }

        private void applyState() {
            body.setVisible(expanded);
            body.setManaged(expanded);
            chevron.setText(expanded ? "▾" : "▸");
        }

        private void refreshTitle() {
            summary.setText(finished
                    ? "思考与执行过程（共 " + steps + " 步 · " + (expanded ? "收起" : "展开") + "）"
                    : "正在思考与执行（第 " + steps + " 步）…");
        }
    }

    private Button railKeyBtn(String svg, String color, String tip, int ak, int hk) {
        return railActionBtn(svg, color, tip, () -> {
            DeviceInfo d = activeDevice;
            if (d == null) return;
            new Thread(() -> tweaks.sendKeyEvent(d, adb, hdc, ak, hk, false), "copilot-key").start();
        });
    }

    private Button railActionBtn(String svg, String color, String tip, Runnable action) {
        Button b = new Button();
        b.getStyleClass().add("wb-hw-btn");
        b.setGraphic(UiIcons.stroke(svg, 14, color));
        b.setTooltip(new Tooltip(tip));
        b.setStyle("-fx-padding: 8;");
        b.setOnAction(e -> action.run());
        return b;
    }

    private void captureScreenshot() {
        DeviceInfo d = activeDevice;
        if (d == null) return;
        fxOverlay.triggerScan("✦ 截屏保存到 Mac…");
        new Thread(() -> {
            var r = tweaks.captureScreenshotToMac(d, adb, hdc);
            Platform.runLater(() -> setBottomStatus(r.message()));
        }, "copilot-cap").start();
    }

    private void scrollToBottom() {
        Platform.runLater(() -> chatScroll.setVvalue(1.0));
    }

    private static Button iconToolBtn(String svg, String color, String tip, Runnable action) {
        Button b = new Button();
        b.getStyleClass().add("wb-btn-secondary");
        b.setGraphic(UiIcons.stroke(svg, 13.5, color));
        b.setStyle("-fx-padding: 5 7 5 7;");
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> action.run());
        return b;
    }

    private static Label lbl(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("wb-kv-label");
        l.setMinWidth(62);
        return l;
    }

    private static Region spacerV() {
        Region r = new Region();
        VBox.setVgrow(r, Priority.ALWAYS);
        return r;
    }

    private static GridPane twoCol(double p1, double p2) {
        GridPane g = new GridPane();
        g.setHgap(12);
        ColumnConstraints c1 = new ColumnConstraints(); c1.setPercentWidth(p1); c1.setHgrow(Priority.ALWAYS);
        ColumnConstraints c2 = new ColumnConstraints(); c2.setPercentWidth(p2); c2.setHgrow(Priority.ALWAYS);
        g.getColumnConstraints().addAll(c1, c2);
        return g;
    }

    private static void copyToClipboard(String text) {
        ClipboardContent cc = new ClipboardContent();
        cc.putString(text == null ? "" : text);
        Clipboard.getSystemClipboard().setContent(cc);
    }
}
