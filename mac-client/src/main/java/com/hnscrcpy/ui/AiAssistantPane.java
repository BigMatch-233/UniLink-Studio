package com.hnscrcpy.ui;

import com.hnscrcpy.agent.AgentConfigStore;
import com.hnscrcpy.agent.LocalMcpServer;
import com.hnscrcpy.agent.MiniJson;
import com.hnscrcpy.agent.OpenAiCompatClient;
import com.hnscrcpy.agent.PhoneAgentEngine;
import com.hnscrcpy.agent.PhoneAgentToolkit;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.lab.DeviceTweaksService;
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
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * UniLink 内置「AI 助手」（Hermes 风格原生对话工作台 + 21 套国产/订阅 API 模板 + 记忆定时 + 本地 MCP 网关）。
 */
public final class AiAssistantPane extends VBox {

    private enum SubTab { CHAT, MODELS, MEMORY_CRON, MCP }

    private final AgentConfigStore config = new AgentConfigStore();
    private final List<DeviceInfo> allDevices = new ArrayList<>();
    private final ComboBox<DeviceInfo> deviceCombo = new ComboBox<>();
    private final ComboBox<AgentConfigStore.LlmProfile> quickProfileCombo = new ComboBox<>();

    private final PhoneAgentToolkit toolkit;
    private final PhoneAgentEngine engine;
    private final LocalMcpServer mcpServer;
    private final AiCopilotWindow floatingWindow;
    private final OpenAiCompatClient apiProbe = new OpenAiCompatClient();

    private final Map<SubTab, Button> tabButtons = new LinkedHashMap<>();
    private final Map<SubTab, Node> tabViews = new LinkedHashMap<>();
    private final StackPane bodyStack = new StackPane();
    private final Label statusBanner = new Label("已就绪 · 在「模型与订阅」填入 API Key 后即可直接对话操控无线手机");

    // ---- Tab 1: 对话 + 右侧实时手机画面 ----
    private final VBox chatFeed = new VBox(10);
    private final ScrollPane chatScroll = new ScrollPane(chatFeed);
    private final TextField promptInput = new TextField();
    private final Button sendBtn = new Button("发送");
    private final Button stopBtn = new Button("急停");
    private final EmbeddedPhoneScreenPane liveScreenPane;
    private final SplitPane chatSplitPane = new SplitPane();
    private final Button screenToggleBtn = new Button("隐藏画面");
    private final Button thoughtToggleBtn = new Button("全部展开思考");
    private boolean liveScreenVisible = true;
    private boolean autoExpandThoughts = false;
    private final List<ThoughtTraceCard> allThoughtCards = new ArrayList<>();
    private ThoughtTraceCard activeThoughtCard;

    // ---- Tab 2: 模型与订阅 ----
    private final ListView<AgentConfigStore.LlmProfile> savedProfileList = new ListView<>();
    private final ComboBox<AgentConfigStore.ProviderPreset> presetCombo = new ComboBox<>();
    private final Label presetHintLbl = new Label("选择一个官方 API 或 Coding Plan 订阅模板快速填充地址");
    private final TextField profNameField = new TextField();
    private final TextField baseUrlField = new TextField();
    private final PasswordField apiKeyField = new PasswordField();
    private final ComboBox<String> modelCombo = new ComboBox<>();
    private final CheckBox visionCheck = new CheckBox("启用视觉看屏（关闭时纯走精简 UI 控件树，兼容纯代码 Coding Plan）");
    private final TextField maxStepsField = new TextField();
    private final CheckBox unlimitedStepsCheck = new CheckBox("无上限执行（随时可点「急停」中止）");
    private final Label pingResultLbl = new Label();

    // ---- Tab 3: 记忆与定时 ----
    private final ListView<String> memoryList = new ListView<>();
    private final TextField memoryInput = new TextField();
    private final ListView<AgentConfigStore.ScheduledTask> taskList = new ListView<>();
    private final TextField taskTitleField = new TextField();
    private final ComboBox<String> taskTypeCombo = new ComboBox<>();
    private final TextField taskTimeField = new TextField();
    private final TextField taskPromptField = new TextField();

    // ---- Tab 4: 本地 MCP 网关 ----
    private final Button mcpToggleBtn = new Button("启动本地 MCP 服务");
    private final Label mcpStatePill = new Label("已停止");
    private final TextArea mcpAuditArea = new TextArea();
    private final TextArea mcpSnippetArea = new TextArea();

    public AiAssistantPane(DeviceTweaksService tweaks, AdbClient adb, HdcClient hdc) {
        this.toolkit = new PhoneAgentToolkit(() -> new ArrayList<>(allDevices), this::resolveTargetDevice, adb, hdc, tweaks);
        this.engine = new PhoneAgentEngine(config, toolkit);
        this.mcpServer = new LocalMcpServer(toolkit, config.mcpPort(), config.mcpToken());
        this.floatingWindow = new AiCopilotWindow(config, toolkit, engine, mcpServer, adb, hdc, tweaks);
        this.liveScreenPane = new EmbeddedPhoneScreenPane(deviceCombo::getValue, adb, hdc, tweaks, this::setStatus);
        this.toolkit.setLiveFrameProvider(device -> {
            java.awt.image.BufferedImage live = floatingWindow.captureLiveFrame(device);
            return live != null ? live : liveScreenPane.captureLiveFrame(device);
        });

        engine.setUiListener(ev -> Platform.runLater(() -> handleAgentEvent(ev)));
        engine.setSensitiveConfirmer((toolName, args) -> floatingWindow.isShowing()
                ? floatingWindow.askSensitiveConfirmationPublic(toolName, args)
                : askSensitiveConfirmation(toolName, args));
        mcpServer.setAuditListener(line -> Platform.runLater(() -> {
            mcpAuditArea.appendText(line + "\n");
            mcpAuditArea.setScrollTop(Double.MAX_VALUE);
        }));

        setSpacing(10);
        setPadding(new Insets(18, 24, 16, 24));

        // ---- 顶栏（响应式防遮挡） ----
        Label title = new Label("AI 助手");
        title.getStyleClass().add("wb-page-title");
        Label sub = new Label("无线 ADB 智能体 · 国产/订阅模板 · 本地 MCP 网关");
        sub.getStyleClass().add("wb-page-sub");
        sub.setMinWidth(0);
        VBox titleBox = new VBox(2, title, sub);
        titleBox.setMinWidth(0);
        HBox.setHgrow(titleBox, Priority.ALWAYS);

        deviceCombo.setPromptText("目标手机");
        deviceCombo.setMinWidth(130);
        deviceCombo.setPrefWidth(168);
        deviceCombo.setConverter(new StringConverter<>() {
            @Override public String toString(DeviceInfo d) { return d == null ? "" : "[" + d.platform().label() + "] " + d.displayName(); }
            @Override public DeviceInfo fromString(String s) { return null; }
        });
        deviceCombo.setOnAction(e -> liveScreenPane.onDeviceChanged(deviceCombo.getValue()));

        quickProfileCombo.setMinWidth(125);
        quickProfileCombo.setPrefWidth(164);
        quickProfileCombo.setConverter(new StringConverter<>() {
            @Override public String toString(AgentConfigStore.LlmProfile p) { return p == null ? "未配置模型" : p.name(); }
            @Override public AgentConfigStore.LlmProfile fromString(String s) { return null; }
        });
        quickProfileCombo.setOnAction(e -> {
            AgentConfigStore.LlmProfile p = quickProfileCombo.getValue();
            if (p != null) config.setActiveProfileName(p.name());
        });

        Button openFloatBtn = new Button("悬浮联控窗");
        openFloatBtn.getStyleClass().add("wb-btn-primary");
        openFloatBtn.setGraphic(UiIcons.stroke(UiIcons.EXTERNAL, 12, "#ffffff"));
        openFloatBtn.setMinWidth(Region.USE_PREF_SIZE);
        openFloatBtn.setOnAction(e -> openFloatingCopilot(deviceCombo.getValue()));

        HBox topRow = new HBox(8, titleBox, openFloatBtn, deviceCombo, quickProfileCombo);
        topRow.setAlignment(Pos.CENTER_LEFT);
        topRow.setMinWidth(0);

        // ---- 4 枚二级胶囊栏 ----
        HBox navBar = new HBox(4,
                makeTabBtn(SubTab.CHAT, "对话控机", UiIcons.BOT, "#818cf8"),
                makeTabBtn(SubTab.MODELS, "模型与订阅模板", UiIcons.SPARKLES, "#fbbf24"),
                makeTabBtn(SubTab.MEMORY_CRON, "记忆与定时任务", UiIcons.CLOCK, "#34d399"),
                makeTabBtn(SubTab.MCP, "本地 MCP 网关", UiIcons.PLUG, "#38bdf8"));
        navBar.getStyleClass().add("wb-lab-nav");

        statusBanner.getStyleClass().add("wb-status-banner");
        statusBanner.setMaxWidth(Double.MAX_VALUE);

        tabViews.put(SubTab.CHAT, buildChatTab());
        tabViews.put(SubTab.MODELS, buildModelsTab());
        tabViews.put(SubTab.MEMORY_CRON, buildMemoryCronTab());
        tabViews.put(SubTab.MCP, buildMcpTab());
        VBox.setVgrow(bodyStack, Priority.ALWAYS);

        getChildren().addAll(topRow, navBar, statusBanner, bodyStack);

        refreshProfilesUi();
        refreshMemoryCronUi();
        refreshMcpSnippet();
        switchTab(SubTab.CHAT);

        if (config.isMcpAutoStart()) {
            startMcpServer();
        }
    }

    public void setDevices(List<DeviceInfo> list) {
        allDevices.clear();
        if (list != null) allDevices.addAll(list);
        DeviceInfo prev = deviceCombo.getValue();
        deviceCombo.getItems().setAll(allDevices);
        if (prev != null && allDevices.stream().anyMatch(d -> d.serial().equals(prev.serial()))) {
            deviceCombo.setValue(allDevices.stream().filter(d -> d.serial().equals(prev.serial())).findFirst().orElse(null));
        } else if (!allDevices.isEmpty()) {
            DeviceInfo pref = allDevices.stream().filter(DeviceInfo::isAndroid).findFirst().orElse(allDevices.get(0));
            deviceCombo.setValue(pref);
        } else {
            deviceCombo.setValue(null);
        }
        floatingWindow.setDevices(allDevices);
    }

    private DeviceInfo resolveTargetDevice() {
        if (floatingWindow != null && floatingWindow.isShowing() && floatingWindow.activeDevice() != null) {
            return floatingWindow.activeDevice();
        }
        return deviceCombo.getValue();
    }

    /** 弹出或前置独立的「左对话 + 右实时光效画面」悬浮 AI 联控窗。 */
    public void openFloatingCopilot(DeviceInfo preferred) {
        liveScreenPane.disconnect();
        floatingWindow.showForDevice(preferred != null ? preferred : deviceCombo.getValue());
    }

    public void onPageHidden() {
        liveScreenPane.disconnect();
    }

    public void dispose() {
        liveScreenPane.disconnect();
        floatingWindow.dispose();
        engine.shutdown();
        mcpServer.stop();
    }

    private Button makeTabBtn(SubTab tab, String text, String svg, String color) {
        Button b = new Button(text);
        b.getStyleClass().add("wb-lab-tab");
        b.setGraphic(UiIcons.stroke(svg, 12.5, color));
        b.setMinWidth(Region.USE_PREF_SIZE);
        HBox.setHgrow(b, Priority.ALWAYS);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> switchTab(tab));
        tabButtons.put(tab, b);
        return b;
    }

    private void switchTab(SubTab tab) {
        for (var e : tabButtons.entrySet()) {
            e.getValue().getStyleClass().remove("wb-lab-tab-active");
            if (e.getKey() == tab) e.getValue().getStyleClass().add("wb-lab-tab-active");
        }
        bodyStack.getChildren().setAll(tabViews.get(tab));
    }

    // ==================== Tab 1: 原生对话控机工作台 ====================

    private Node buildChatTab() {
        chatFeed.setPadding(new Insets(12));
        chatScroll.setFitToWidth(true);
        chatScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        chatScroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(chatScroll, Priority.ALWAYS);

        addWelcomeCard();

        // 快捷示范胶囊
        FlowPane starters = new FlowPane(6, 6,
                starterChip("汇总手机未读通知"),
                starterChip("查当前电量、温度和存储空间"),
                starterChip("看看现在打开了什么 App 并读一下界面"),
                starterChip("开启黑白护眼模式并将动画设为极速"),
                starterChip("测试输入中文：你好 UniLink"));

        promptInput.setPromptText("直接向智能体下达手机任务，回车发送（例如：帮我汇总通知 / 打开微信 / 查外卖进度）…");
        promptInput.getStyleClass().add("wb-input");
        HBox.setHgrow(promptInput, Priority.ALWAYS);
        promptInput.setOnAction(e -> triggerSend());

        sendBtn.getStyleClass().add("wb-btn-primary");
        sendBtn.setGraphic(UiIcons.stroke(UiIcons.SEND, 12, "#ffffff"));
        sendBtn.setMinWidth(Region.USE_PREF_SIZE);
        sendBtn.setOnAction(e -> triggerSend());

        stopBtn.getStyleClass().add("wb-btn-danger");
        stopBtn.setGraphic(UiIcons.stroke(UiIcons.STOP_CIRCLE, 12, "#f87171"));
        stopBtn.setMinWidth(Region.USE_PREF_SIZE);
        stopBtn.setOnAction(e -> {
            engine.cancelCurrentRun();
            mcpServer.setEmergencyStopped(true);
            sendBtn.setDisable(false);
            setStatus("⛔ 已触发全局急停并清理上下文，可直接发送新指令");
        });

        Button clearBtn = new Button("新对话");
        clearBtn.getStyleClass().add("wb-btn-secondary");
        clearBtn.setMinWidth(Region.USE_PREF_SIZE);
        clearBtn.setOnAction(e -> {
            engine.clearConversation();
            chatFeed.getChildren().clear();
            allThoughtCards.clear();
            activeThoughtCard = null;
            addWelcomeCard();
        });

        thoughtToggleBtn.getStyleClass().add("wb-btn-secondary");
        thoughtToggleBtn.setStyle("-fx-padding: 5 9 5 9; -fx-font-size: 11.5px;");
        thoughtToggleBtn.setMinWidth(Region.USE_PREF_SIZE);
        thoughtToggleBtn.setOnAction(e -> toggleAllThoughts());

        screenToggleBtn.getStyleClass().add("wb-btn-secondary");
        screenToggleBtn.setGraphic(UiIcons.stroke(UiIcons.SMARTPHONE, 12, "#38bdf8"));
        screenToggleBtn.setMinWidth(Region.USE_PREF_SIZE);
        screenToggleBtn.setOnAction(e -> toggleLiveScreenPanel());

        HBox inputRow = new HBox(6, promptInput, sendBtn, stopBtn, clearBtn, thoughtToggleBtn, screenToggleBtn);
        inputRow.setAlignment(Pos.CENTER_LEFT);

        VBox chatCard = new VBox(10, chatScroll, starters, inputRow);
        chatCard.getStyleClass().add("wb-card");
        chatCard.setMinWidth(320);
        VBox.setVgrow(chatCard, Priority.ALWAYS);

        liveScreenPane.setMinWidth(260);
        chatSplitPane.getItems().setAll(chatCard, liveScreenPane);
        chatSplitPane.setDividerPositions(0.60);
        VBox.setVgrow(chatSplitPane, Priority.ALWAYS);
        return chatSplitPane;
    }

    private void toggleLiveScreenPanel() {
        liveScreenVisible = !liveScreenVisible;
        if (liveScreenVisible) {
            if (!chatSplitPane.getItems().contains(liveScreenPane)) {
                chatSplitPane.getItems().add(liveScreenPane);
                chatSplitPane.setDividerPositions(0.60);
            }
            screenToggleBtn.setText("隐藏画面");
        } else {
            liveScreenPane.disconnect();
            chatSplitPane.getItems().remove(liveScreenPane);
            screenToggleBtn.setText("显示画面");
        }
    }

    private void addWelcomeCard() {
        Label h = new Label("你好！我是 UniLink 零安装手机智能体");
        h.getStyleClass().add("wb-card-title");
        Label body = new Label("• 手机无需安装任何辅助 APK，直接通过无线 ADB 读取通知、精简控件树、截屏并通过系统剪贴板流畅输入中文。\n"
                + "• 首次使用请点上方「模型与订阅模板」，选一个国产官方 API 或 Coding Plan / OpenCode 套餐填入 Key 即可开聊。");
        body.getStyleClass().add("wb-body-text");
        body.setWrapText(true);
        VBox card = new VBox(6, h, body);
        card.getStyleClass().add("wb-chat-ai");
        chatFeed.getChildren().add(card);
    }

    private Button starterChip(String prompt) {
        Button b = new Button(prompt);
        b.getStyleClass().add("wb-btn-secondary");
        b.setStyle("-fx-padding: 4 10 4 10; -fx-font-size: 11.5px;");
        b.setOnAction(e -> {
            promptInput.setText(prompt);
            triggerSend();
        });
        return b;
    }

    private void triggerSend() {
        String text = promptInput.getText() == null ? "" : promptInput.getText().trim();
        if (text.isEmpty()) return;
        promptInput.clear();
        mcpServer.setEmergencyStopped(false);

        // 用户气泡（右对齐）
        Label msgLbl = new Label(text);
        msgLbl.setWrapText(true);
        msgLbl.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 13px;");
        VBox bubble = new VBox(msgLbl);
        bubble.getStyleClass().add("wb-chat-user");
        bubble.setMaxWidth(560);
        HBox row = new HBox(bubble);
        row.setAlignment(Pos.CENTER_RIGHT);
        chatFeed.getChildren().add(row);
        activeThoughtCard = null;
        scrollChatToBottom();

        sendBtn.setDisable(true);
        engine.sendUserMessage(text);
    }

    private void toggleAllThoughts() {
        autoExpandThoughts = !autoExpandThoughts;
        thoughtToggleBtn.setText(autoExpandThoughts ? "全部隐藏思考" : "全部展开思考");
        for (ThoughtTraceCard card : allThoughtCards) {
            card.setExpanded(autoExpandThoughts, false);
        }
    }

    private ThoughtTraceCard ensureActiveThoughtCard() {
        if (activeThoughtCard == null) {
            activeThoughtCard = new ThoughtTraceCard(autoExpandThoughts);
            allThoughtCards.add(activeThoughtCard);
            chatFeed.getChildren().add(activeThoughtCard);
        }
        return activeThoughtCard;
    }

    private void handleAgentEvent(PhoneAgentEngine.AgentEvent ev) {
        switch (ev.type()) {
            case INFO -> {
                setStatus(ev.title() + (ev.body().isBlank() ? "" : " · " + ev.body()));
                if (ev.title().startsWith("⏰") || ev.title().startsWith("已急停") || ev.title().startsWith("外部")) {
                    ensureActiveThoughtCard().appendEntry(ev.title(), ev.body(), null, "#818cf8");
                }
            }
            case THINKING -> {
                setStatus("思考中 · " + ev.title());
                ensureActiveThoughtCard().appendEntry("💭 " + ev.title(), ev.body(), null, "#a78bfa");
                scrollChatToBottom();
            }
            case TOOL_CALL -> {
                setStatus("正在执行手机动作：" + ev.title());
                if (liveScreenPane.isConnected()) {
                    var fx = liveScreenPane.fxOverlay();
                    int[] sent = toolkit.lastSentSize(deviceCombo.getValue());
                    int sw = sent[0], sh = sent[1];
                    String tn = ev.toolName() == null ? "" : ev.toolName();
                    if ("phone_observe".equals(tn) || "phone_screenshot".equals(tn) || "phone_ui_tree".equals(tn))
                        fx.triggerScan("✦ 视觉扫描中…");
                    else if ("phone_tap".equals(tn) || "phone_long_press".equals(tn))
                        fx.triggerTap(MiniJson.intVal(ev.toolArgs(), "x", sw / 2), MiniJson.intVal(ev.toolArgs(), "y", sh / 2), sw, sh, "✦ 点击");
                    else if ("phone_swipe".equals(tn))
                        fx.triggerSwipe(MiniJson.intVal(ev.toolArgs(), "x1", sw / 2), MiniJson.intVal(ev.toolArgs(), "y1", (int) (sh * 0.75)),
                                MiniJson.intVal(ev.toolArgs(), "x2", sw / 2), MiniJson.intVal(ev.toolArgs(), "y2", (int) (sh * 0.25)), sw, sh);
                    else if ("phone_input_text".equals(tn)) fx.triggerInputToast(MiniJson.str(ev.toolArgs(), "text", ""));
                }
                ensureActiveThoughtCard().appendEntry("▸ 调用工具 · " + ev.title(), ev.body(), null, "#38bdf8");
                scrollChatToBottom();
            }
            case TOOL_RESULT -> {
                if (liveScreenPane.isConnected() && ev.toolArgs() != null) {
                    int nx = MiniJson.intVal(ev.toolArgs(), "_fx_nx", -1);
                    int ny = MiniJson.intVal(ev.toolArgs(), "_fx_ny", -1);
                    if (nx >= 0 && ny >= 0 && ("phone_tap_element".equals(ev.toolName()) || "phone_tap_text".equals(ev.toolName()))) {
                        liveScreenPane.fxOverlay().triggerTap(nx, ny, 1000, 1000, "✦ 精准点击");
                    }
                }
                ensureActiveThoughtCard().appendEntry("✓ " + ev.title(), ev.body(), ev.imageBase64Jpeg(), "#34d399");
                scrollChatToBottom();
            }
            case ASSISTANT -> {
                if (activeThoughtCard != null) {
                    activeThoughtCard.markFinished(autoExpandThoughts);
                }
                Label head = new Label("AI 助手 · " + ev.title());
                head.getStyleClass().add("wb-kv-label");
                Label body = new Label(ev.body());
                body.setWrapText(true);
                body.getStyleClass().add("wb-body-text");
                body.setStyle("-fx-font-size: 13px;");
                Button copy = new Button("复制");
                copy.getStyleClass().add("wb-btn-secondary");
                copy.setStyle("-fx-padding: 2 8 2 8; -fx-font-size: 10.5px;");
                copy.setOnAction(e -> copyToClipboard(ev.body()));
                Region sp = new Region();
                HBox.setHgrow(sp, Priority.ALWAYS);
                VBox bubble = new VBox(6, new HBox(8, head, sp, copy), body);
                bubble.getStyleClass().add("wb-chat-ai");
                bubble.setMaxWidth(680);
                chatFeed.getChildren().add(bubble);
                activeThoughtCard = null;
                setStatus("✅ 本轮任务已完成");
                scrollChatToBottom();
            }
            case ERROR -> {
                ensureActiveThoughtCard().appendEntry("⚠ " + ev.title(), ev.body(), null, "#f87171");
                ensureActiveThoughtCard().setExpanded(true, false);
                setStatus(ev.title() + " · " + ev.body());
                scrollChatToBottom();
            }
            case DONE -> {
                if (activeThoughtCard != null) {
                    activeThoughtCard.markFinished(autoExpandThoughts);
                    activeThoughtCard = null;
                }
                sendBtn.setDisable(false);
            }
        }
    }

    /** 可自由展开/隐藏的每轮思考与工具执行抽屉卡片。 */
    private final class ThoughtTraceCard extends VBox {
        private final Label chevronLbl = new Label("▸");
        private final Label summaryLbl = new Label("思考与执行过程…");
        private final Label hintLbl = new Label("点击展开");
        private final VBox bodyBox = new VBox(6);
        private boolean expanded;
        private boolean userOverridden;
        private int stepCount;
        private boolean finished;

        ThoughtTraceCard(boolean startExpanded) {
            this.expanded = startExpanded;
            setSpacing(6);
            setMaxWidth(660);
            getStyleClass().add("wb-chat-step");

            chevronLbl.setStyle("-fx-text-fill: #818cf8; -fx-font-weight: bold; -fx-font-size: 12px;");
            summaryLbl.setStyle("-fx-text-fill: #94a3b8; -fx-font-weight: bold; -fx-font-size: 11.5px;");
            hintLbl.getStyleClass().add("wb-mono-sub");

            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            HBox header = new HBox(7,
                    UiIcons.stroke(UiIcons.SPARKLES, 12, "#a78bfa"),
                    chevronLbl, summaryLbl, sp, hintLbl);
            header.setAlignment(Pos.CENTER_LEFT);
            header.setStyle("-fx-cursor: hand; -fx-padding: 2 2 2 2;");
            header.setOnMouseClicked(e -> setExpanded(!expanded, true));

            bodyBox.setPadding(new Insets(4, 0, 2, 10));
            bodyBox.setStyle("-fx-border-color: transparent transparent transparent rgba(129,140,248,0.30); -fx-border-width: 0 0 0 2;");

            getChildren().addAll(header, bodyBox);
            applyExpandedState();
        }

        void appendEntry(String title, String body, String imgB64, String accent) {
            stepCount++;
            Label t = new Label(title);
            t.setStyle("-fx-font-size: 11.5px; -fx-font-weight: bold; -fx-text-fill: " + accent + ";");
            VBox item = new VBox(3, t);
            if (body != null && !body.isBlank()) {
                String trimmed = body.length() > 800 ? body.substring(0, 800) + "…" : body;
                Label b = new Label(trimmed);
                b.setWrapText(true);
                b.getStyleClass().add("wb-mono-sub");
                item.getChildren().add(b);
            }
            if (imgB64 != null && !imgB64.isBlank()) {
                try {
                    byte[] bytes = Base64.getDecoder().decode(imgB64);
                    Image img = new Image(new ByteArrayInputStream(bytes));
                    ImageView iv = new ImageView(img);
                    iv.setFitHeight(150);
                    iv.setPreserveRatio(true);
                    iv.setSmooth(true);
                    iv.setStyle("-fx-cursor: hand;");
                    iv.setOnMouseClicked(e -> showFullImage(img));
                    item.getChildren().add(iv);
                } catch (Exception ignored) {
                }
            }
            bodyBox.getChildren().add(item);
            refreshHeaderText(title);
        }

        void markFinished(boolean keepExpandedDefault) {
            this.finished = true;
            if (!userOverridden) {
                this.expanded = keepExpandedDefault;
            }
            applyExpandedState();
            refreshHeaderText(null);
        }

        void setExpanded(boolean exp, boolean byUser) {
            this.expanded = exp;
            if (byUser) this.userOverridden = true;
            applyExpandedState();
            refreshHeaderText(null);
        }

        private void applyExpandedState() {
            bodyBox.setVisible(expanded);
            bodyBox.setManaged(expanded);
            chevronLbl.setText(expanded ? "▾" : "▸");
            hintLbl.setText(expanded ? "点击隐藏" : "点击展开");
        }

        private void refreshHeaderText(String latestTitle) {
            if (finished) {
                summaryLbl.setText("思考与执行过程（共 " + stepCount + " 步）");
            } else if (latestTitle != null) {
                summaryLbl.setText("正在思考与执行（第 " + stepCount + " 步 · " + latestTitle + "）");
            } else {
                summaryLbl.setText("正在思考与执行（" + stepCount + " 步）");
            }
        }
    }

    private CompletableFuture<Boolean> askSensitiveConfirmation(String toolName, Map<String, Object> args) {
        CompletableFuture<Boolean> fut = new CompletableFuture<>();
        Platform.runLater(() -> {
            Label title = new Label("⚠ 敏感操作待你批准：" + toolName);
            title.setStyle("-fx-text-fill: #fca5a5; -fx-font-weight: bold; -fx-font-size: 12.5px;");
            Label detail = new Label(MiniJson.stringify(args));
            detail.setWrapText(true);
            detail.getStyleClass().add("wb-mono-sub");
            Button ok = new Button("批准执行");
            ok.getStyleClass().add("wb-btn-emerald");
            Button deny = new Button("拒绝");
            deny.getStyleClass().add("wb-btn-danger");
            VBox card = new VBox(8, title, detail, new HBox(8, ok, deny));
            card.getStyleClass().add("wb-danger-banner");
            ok.setOnAction(e -> { ok.setDisable(true); deny.setDisable(true); fut.complete(true); });
            deny.setOnAction(e -> { ok.setDisable(true); deny.setDisable(true); fut.complete(false); });
            chatFeed.getChildren().add(card);
            scrollChatToBottom();
        });
        return fut;
    }

    private void showFullImage(Image img) {
        Stage s = new Stage();
        s.setTitle("AI 实时截屏预览");
        ImageView iv = new ImageView(img);
        iv.setPreserveRatio(true);
        iv.setFitHeight(680);
        StackPane p = new StackPane(iv);
        p.setStyle("-fx-background-color: #090c12; -fx-padding: 12;");
        s.setScene(new Scene(p));
        s.show();
    }

    private void scrollChatToBottom() {
        Platform.runLater(() -> chatScroll.setVvalue(1.0));
    }

    // ==================== Tab 2: 模型与订阅模板（21 套预设 + OpenCode 导入） ====================

    private Node buildModelsTab() {
        GridPane grid = twoColGrid(34, 66);

        // 左列：已保存的配置档案 + 一键导入 OpenCode
        savedProfileList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(AgentConfigStore.LlmProfile p, boolean empty) {
                super.updateItem(p, empty);
                if (empty || p == null) { setGraphic(null); return; }
                Label n = new Label(p.name());
                n.getStyleClass().add("wb-row-title");
                n.setStyle("-fx-font-size: 12.5px;");
                Label m = new Label((p.model().isBlank() ? "(未填模型)" : p.model()) + (p.visionEnabled() ? " · 视觉" : " · 控件树"));
                m.getStyleClass().add("wb-mono-sub");
                setGraphic(new VBox(2, n, m));
            }
        });
        savedProfileList.getSelectionModel().selectedItemProperty().addListener((o, ov, nv) -> {
            if (nv != null) loadProfileToForm(nv);
        });
        VBox.setVgrow(savedProfileList, Priority.ALWAYS);

        Button importOcBtn = new Button("导入 OpenCode 配置");
        importOcBtn.getStyleClass().add("wb-btn-soft");
        importOcBtn.setGraphic(UiIcons.stroke(UiIcons.UPLOAD, 12, "#818cf8"));
        importOcBtn.setMaxWidth(Double.MAX_VALUE);
        importOcBtn.setOnAction(e -> importOpenCodeConfig());

        Button delProfBtn = new Button("删除当前档案");
        delProfBtn.getStyleClass().add("wb-btn-danger");
        delProfBtn.setMaxWidth(Double.MAX_VALUE);
        delProfBtn.setOnAction(e -> {
            AgentConfigStore.LlmProfile sel = savedProfileList.getSelectionModel().getSelectedItem();
            if (sel != null) { config.removeProfile(sel.name()); refreshProfilesUi(); }
        });

        VBox leftCard = new VBox(8,
                new HBox(7, UiIcons.badge(UiIcons.LAYERS, 24, 13, "#818cf8", "rgba(99,102,241,0.16)", 7), cardTitle("已保存配置档案")),
                savedProfileList, importOcBtn, delProfBtn);
        leftCard.getStyleClass().add("wb-card");
        leftCard.setMinWidth(0);

        // 右列：21 套官方 API / Coding Plan 模板表单
        presetCombo.getItems().setAll(AgentConfigStore.PRESETS);
        presetCombo.setPromptText("选择国产官方 API / Coding Plan / OpenCode / 本地预设模板…");
        presetCombo.setMaxWidth(Double.MAX_VALUE);
        presetCombo.setConverter(new StringConverter<>() {
            @Override public String toString(AgentConfigStore.ProviderPreset p) { return p == null ? "" : p.displayName(); }
            @Override public AgentConfigStore.ProviderPreset fromString(String s) { return null; }
        });
        presetCombo.setOnAction(e -> {
            AgentConfigStore.ProviderPreset p = presetCombo.getValue();
            if (p != null) {
                profNameField.setText(p.name());
                baseUrlField.setText(p.baseUrl());
                modelCombo.setValue(p.defaultModel());
                visionCheck.setSelected(p.visionDefault());
                presetHintLbl.setText(p.hint());
            }
        });
        presetHintLbl.getStyleClass().add("wb-hint");
        presetHintLbl.setWrapText(true);

        profNameField.setPromptText("配置名称（如：智谱 AutoGLM / 火山 Coding Plan）");
        profNameField.getStyleClass().add("wb-input");
        baseUrlField.setPromptText("OpenAI 兼容 Base URL（如 https://open.bigmodel.cn/api/paas/v4）");
        baseUrlField.getStyleClass().add("wb-input");
        apiKeyField.setPromptText("填入 API Key（本地 Ollama/LM Studio 可留空）");
        apiKeyField.getStyleClass().add("wb-input");

        modelCombo.setEditable(true);
        modelCombo.setMaxWidth(Double.MAX_VALUE);
        modelCombo.setPromptText("输入模型名或点右侧拉取列表");
        HBox.setHgrow(modelCombo, Priority.ALWAYS);

        Button fetchModelsBtn = new Button("拉取模型");
        fetchModelsBtn.getStyleClass().add("wb-btn-secondary");
        fetchModelsBtn.setMinWidth(Region.USE_PREF_SIZE);
        fetchModelsBtn.setOnAction(e -> fetchRemoteModels());

        Button saveProfBtn = new Button("保存并启用");
        saveProfBtn.getStyleClass().add("wb-btn-primary");
        saveProfBtn.setGraphic(UiIcons.stroke(UiIcons.SAVE, 12, "#ffffff"));
        saveProfBtn.setOnAction(e -> saveCurrentFormProfile());

        Button testConnBtn = new Button("测试连通性");
        testConnBtn.getStyleClass().add("wb-btn-emerald");
        testConnBtn.setOnAction(e -> testCurrentFormConnection());

        pingResultLbl.getStyleClass().add("wb-body-text");
        pingResultLbl.setWrapText(true);

        // 单次任务最大步数自定义 + 无上限开关
        maxStepsField.setText(String.valueOf(config.maxSteps()));
        maxStepsField.setPrefWidth(84);
        maxStepsField.setPromptText("1~500");
        maxStepsField.getStyleClass().add("wb-input");
        unlimitedStepsCheck.setSelected(config.isUnlimitedSteps());
        maxStepsField.setDisable(config.isUnlimitedSteps());
        unlimitedStepsCheck.setOnAction(e -> {
            boolean unl = unlimitedStepsCheck.isSelected();
            config.setUnlimitedSteps(unl);
            maxStepsField.setDisable(unl);
            setStatus(unl ? "✅ 已开启 AI 步数无上限模式（需要中止时点对话栏红色「急停」）"
                    : "✅ 已恢复最大执行步数限制：" + config.maxSteps() + " 步");
        });
        Button applyStepsBtn = new Button("应用步数");
        applyStepsBtn.getStyleClass().add("wb-btn-secondary");
        applyStepsBtn.setMinWidth(Region.USE_PREF_SIZE);
        applyStepsBtn.setOnAction(e -> applyCustomMaxSteps());
        maxStepsField.setOnAction(e -> applyCustomMaxSteps());

        HBox stepRow = new HBox(8,
                tinyLabel("最大执行步数"), maxStepsField, applyStepsBtn, unlimitedStepsCheck);
        stepRow.setAlignment(Pos.CENTER_LEFT);

        VBox rightCard = new VBox(9,
                new HBox(7, UiIcons.badge(UiIcons.SPARKLES, 24, 13, "#fbbf24", "rgba(245,158,11,0.16)", 7),
                        cardTitle("厂商模板与 OpenAI 兼容配置")),
                new VBox(4, tinyLabel("一键套用模板（含国产官方 API & Coding Plan / OpenCode 订阅）"), presetCombo, presetHintLbl),
                new VBox(4, tinyLabel("配置档案名称"), profNameField),
                new VBox(4, tinyLabel("Base URL"), baseUrlField),
                new VBox(4, tinyLabel("API Key"), apiKeyField),
                new VBox(4, tinyLabel("Model 名称"), new HBox(8, modelCombo, fetchModelsBtn)),
                visionCheck,
                stepRow,
                new HBox(8, saveProfBtn, testConnBtn),
                pingResultLbl);
        rightCard.getStyleClass().add("wb-card");
        rightCard.setMinWidth(0);

        grid.add(leftCard, 0, 0);
        grid.add(rightCard, 1, 0);
        GridPane.setVgrow(leftCard, Priority.ALWAYS);
        GridPane.setVgrow(rightCard, Priority.ALWAYS);
        return grid;
    }

    private void loadProfileToForm(AgentConfigStore.LlmProfile p) {
        profNameField.setText(p.name());
        baseUrlField.setText(p.baseUrl());
        apiKeyField.setText(p.apiKey());
        modelCombo.setValue(p.model());
        visionCheck.setSelected(p.visionEnabled());
    }

    private AgentConfigStore.LlmProfile buildProfileFromForm() {
        String name = profNameField.getText() == null || profNameField.getText().isBlank()
                ? "自定义配置" : profNameField.getText().trim();
        String url = baseUrlField.getText() == null ? "" : baseUrlField.getText().trim();
        String key = apiKeyField.getText() == null ? "" : apiKeyField.getText().trim();
        String model = modelCombo.getEditor().getText() != null && !modelCombo.getEditor().getText().isBlank()
                ? modelCombo.getEditor().getText().trim()
                : (modelCombo.getValue() == null ? "" : modelCombo.getValue().trim());
        return new AgentConfigStore.LlmProfile(name, url, key, model, visionCheck.isSelected());
    }

    private void saveCurrentFormProfile() {
        applyCustomMaxStepsSilent();
        AgentConfigStore.LlmProfile p = buildProfileFromForm();
        config.upsertProfile(p);
        refreshProfilesUi();
        setStatus("✅ 已保存并切换至模型配置「" + p.name() + "」（"
                + (config.isUnlimitedSteps() ? "执行步数：无上限" : "最大步数：" + config.maxSteps() + " 步") + "）");
    }

    private void applyCustomMaxSteps() {
        try {
            int val = Integer.parseInt(maxStepsField.getText().trim());
            if (val < 1 || val > 500) {
                setStatus("请输入 1 ~ 500 之间的步数，或直接勾选「无上限执行」");
                return;
            }
            config.setMaxSteps(val);
            maxStepsField.setText(String.valueOf(config.maxSteps()));
            setStatus("✅ 单次任务最大执行步数已设为 " + config.maxSteps() + " 步");
        } catch (NumberFormatException ex) {
            setStatus("请输入有效的正整数步数（如 15、30、80）");
        }
    }

    private void applyCustomMaxStepsSilent() {
        try {
            int val = Integer.parseInt(maxStepsField.getText().trim());
            if (val >= 1 && val <= 500) {
                config.setMaxSteps(val);
            }
        } catch (NumberFormatException ignored) {
        }
    }

    private void testCurrentFormConnection() {
        AgentConfigStore.LlmProfile p = buildProfileFromForm();
        pingResultLbl.setText("正在向 " + p.baseUrl() + " 发送连通性测试…");
        Thread t = new Thread(() -> {
            OpenAiCompatClient.PingResult r = apiProbe.testConnection(p);
            Platform.runLater(() -> pingResultLbl.setText(r.message()));
        }, "ai-ping");
        t.setDaemon(true);
        t.start();
    }

    private void fetchRemoteModels() {
        AgentConfigStore.LlmProfile p = buildProfileFromForm();
        pingResultLbl.setText("正在拉取 /models 列表…");
        Thread t = new Thread(() -> {
            List<String> ids = apiProbe.fetchModels(p);
            Platform.runLater(() -> {
                if (ids.isEmpty()) {
                    pingResultLbl.setText("该渠道未开放 /models 接口或 Key 无效，可直接手动输入模型名");
                } else {
                    modelCombo.getItems().setAll(ids);
                    if (modelCombo.getEditor().getText().isBlank()) modelCombo.setValue(ids.get(0));
                    pingResultLbl.setText("✅ 已拉取 " + ids.size() + " 个可用模型，请在下拉框选择");
                }
            });
        }, "ai-fetch-models");
        t.setDaemon(true);
        t.start();
    }

    private void importOpenCodeConfig() {
        Path defaultPath = AgentConfigStore.defaultOpenCodeConfigPath();
        List<AgentConfigStore.LlmProfile> imported = AgentConfigStore.importFromOpenCodeFile(defaultPath);
        if (imported.isEmpty()) {
            FileChooser fc = new FileChooser();
            fc.setTitle("选择 opencode.json 配置文件");
            fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON 配置", "*.json"));
            File f = fc.showOpenDialog(getScene() != null ? getScene().getWindow() : null);
            if (f != null) imported = AgentConfigStore.importFromOpenCodeFile(f.toPath());
        }
        if (imported.isEmpty()) {
            setStatus("未在 ~/.config/opencode/opencode.json 中找到有效的 provider 配置");
            return;
        }
        for (var p : imported) config.upsertProfile(p);
        refreshProfilesUi();
        setStatus("✅ 已从 OpenCode 配置导入 " + imported.size() + " 个渠道订阅");
    }

    private void refreshProfilesUi() {
        List<AgentConfigStore.LlmProfile> list = config.profiles();
        AgentConfigStore.LlmProfile active = config.activeProfile();
        quickProfileCombo.getItems().setAll(list);
        quickProfileCombo.setValue(active);
        savedProfileList.getItems().setAll(list);
        savedProfileList.getSelectionModel().select(active);
        loadProfileToForm(active);
    }

    // ==================== Tab 3: 长期记忆 & 定时任务 (Hermes Core) ====================

    private Node buildMemoryCronTab() {
        GridPane grid = twoColGrid(46, 54);

        // 左列：长期记忆
        memoryInput.setPromptText("添加一条偏好记忆（如：汇总通知忽略广告、默认外卖用美团）…");
        memoryInput.getStyleClass().add("wb-input");
        HBox.setHgrow(memoryInput, Priority.ALWAYS);
        Button addMemBtn = new Button("记住");
        addMemBtn.getStyleClass().add("wb-btn-primary");
        addMemBtn.setOnAction(e -> {
            config.addMemory(memoryInput.getText());
            memoryInput.clear();
            refreshMemoryCronUi();
        });
        memoryInput.setOnAction(e -> addMemBtn.fire());

        memoryList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setGraphic(null); return; }
                Label l = new Label(item);
                l.setWrapText(true);
                l.getStyleClass().add("wb-body-text");
                HBox.setHgrow(l, Priority.ALWAYS);
                Button del = new Button("删");
                del.getStyleClass().add("wb-btn-danger");
                del.setStyle("-fx-padding: 2 7 2 7; -fx-font-size: 11px;");
                del.setOnAction(ev -> { config.removeMemory(item); refreshMemoryCronUi(); });
                HBox row = new HBox(8, l, del);
                row.setAlignment(Pos.CENTER_LEFT);
                setGraphic(row);
            }
        });
        VBox.setVgrow(memoryList, Priority.ALWAYS);

        VBox memCard = new VBox(10,
                new HBox(7, UiIcons.badge(UiIcons.CLIPBOARD, 24, 13, "#a78bfa", "rgba(139,92,246,0.16)", 7),
                        cardTitle("长期记忆（自动注入每轮对话）")),
                new HBox(8, memoryInput, addMemBtn),
                memoryList);
        memCard.getStyleClass().add("wb-card");
        memCard.setMinWidth(0);

        // 右列：定时任务
        taskTitleField.setPromptText("任务名（如：早间通知汇总）");
        taskTitleField.getStyleClass().add("wb-input");
        taskTypeCombo.getItems().setAll("每天定点 (HH:mm)", "每隔 N 分钟");
        taskTypeCombo.setValue("每天定点 (HH:mm)");
        taskTimeField.setPromptText("08:30 或 60");
        taskTimeField.setPrefWidth(100);
        taskTimeField.getStyleClass().add("wb-input");
        taskPromptField.setPromptText("到点自动执行的自然语言指令（如：读取手机通知并总结重要消息）");
        taskPromptField.getStyleClass().add("wb-input");

        Button addTaskBtn = new Button("添加定时任务");
        addTaskBtn.getStyleClass().add("wb-btn-emerald");
        addTaskBtn.setOnAction(e -> {
            String title = taskTitleField.getText().isBlank() ? "定时巡检" : taskTitleField.getText().trim();
            String prompt = taskPromptField.getText().trim();
            if (prompt.isEmpty()) { setStatus("请填写定时任务指令"); return; }
            String type = taskTypeCombo.getValue().startsWith("每天") ? "daily" : "interval";
            String val = taskTimeField.getText().isBlank() ? ("daily".equals(type) ? "08:30" : "60") : taskTimeField.getText().trim();
            config.upsertTask(new AgentConfigStore.ScheduledTask(
                    String.valueOf(System.currentTimeMillis()), title, prompt, type, val, true));
            taskTitleField.clear();
            taskPromptField.clear();
            refreshMemoryCronUi();
            setStatus("✅ 已添加定时任务「" + title + "」");
        });

        taskList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(AgentConfigStore.ScheduledTask item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setGraphic(null); return; }
                String sched = "daily".equals(item.scheduleType()) ? "每天 " + item.scheduleValue() : "每 " + item.scheduleValue() + " 分钟";
                Label t = new Label(item.title() + "  ·  " + sched);
                t.getStyleClass().add("wb-row-title");
                t.setStyle("-fx-font-size: 12px;");
                Label p = new Label(item.prompt());
                p.getStyleClass().add("wb-hint");
                VBox meta = new VBox(2, t, p);
                HBox.setHgrow(meta, Priority.ALWAYS);

                Button runNow = new Button("立即跑");
                runNow.getStyleClass().add("wb-btn-soft");
                runNow.setStyle("-fx-padding: 3 8 3 8; -fx-font-size: 11px;");
                runNow.setOnAction(ev -> { switchTab(SubTab.CHAT); promptInput.setText(item.prompt()); triggerSend(); });

                Button del = new Button("删");
                del.getStyleClass().add("wb-btn-danger");
                del.setStyle("-fx-padding: 3 8 3 8; -fx-font-size: 11px;");
                del.setOnAction(ev -> { config.removeTask(item.id()); refreshMemoryCronUi(); });

                HBox row = new HBox(8, meta, runNow, del);
                row.setAlignment(Pos.CENTER_LEFT);
                setGraphic(row);
            }
        });
        VBox.setVgrow(taskList, Priority.ALWAYS);

        VBox cronCard = new VBox(9,
                new HBox(7, UiIcons.badge(UiIcons.CLOCK, 24, 13, "#34d399", "rgba(16,185,129,0.16)", 7),
                        cardTitle("定时自动化任务（软件后台常驻自动执行）")),
                new HBox(8, taskTitleField, taskTypeCombo, taskTimeField),
                new HBox(8, taskPromptField, addTaskBtn),
                taskList);
        HBox.setHgrow(taskTitleField, Priority.ALWAYS);
        HBox.setHgrow(taskPromptField, Priority.ALWAYS);
        cronCard.getStyleClass().add("wb-card");
        cronCard.setMinWidth(0);

        grid.add(memCard, 0, 0);
        grid.add(cronCard, 1, 0);
        GridPane.setVgrow(memCard, Priority.ALWAYS);
        GridPane.setVgrow(cronCard, Priority.ALWAYS);
        return grid;
    }

    private void refreshMemoryCronUi() {
        memoryList.getItems().setAll(config.memories());
        taskList.getItems().setAll(config.tasks());
    }

    // ==================== Tab 4: 本地 MCP 网关（对接官方 Hermes / Claude / Cursor） ====================

    private Node buildMcpTab() {
        GridPane grid = twoColGrid(52, 48);

        mcpStatePill.getStyleClass().add("wb-pill-neutral");
        mcpToggleBtn.getStyleClass().add("wb-btn-primary");
        mcpToggleBtn.setOnAction(e -> {
            if (mcpServer.isRunning()) stopMcpServer(); else startMcpServer();
        });

        CheckBox autoStartCk = new CheckBox("启动 UniLink 时自动开启本地 MCP");
        autoStartCk.setSelected(config.isMcpAutoStart());
        autoStartCk.setOnAction(e -> config.setMcpAutoStart(autoStartCk.isSelected()));

        CheckBox confirmSensCk = new CheckBox("敏感操作前弹窗人工批准");
        confirmSensCk.setSelected(config.isConfirmSensitive());
        confirmSensCk.setOnAction(e -> config.setConfirmSensitive(confirmSensCk.isSelected()));

        CheckBox allowShellCk = new CheckBox("允许 AI 调用通用 phone_shell 命令（高权限）");
        allowShellCk.setSelected(config.isAllowShell());
        allowShellCk.setOnAction(e -> {
            config.setAllowShell(allowShellCk.isSelected());
            toolkit.setAllowShellTool(allowShellCk.isSelected());
        });

        Button copyHermesBtn = new Button("复制 Hermes YAML");
        copyHermesBtn.getStyleClass().add("wb-btn-soft");
        copyHermesBtn.setOnAction(e -> {
            mcpSnippetArea.setText(mcpServer.hermesYamlSnippet());
            copyToClipboard(mcpServer.hermesYamlSnippet());
            setStatus("✅ 已复制官方 Hermes Agent MCP 配置片段");
        });
        Button copyJsonBtn = new Button("复制通用 MCP JSON");
        copyJsonBtn.getStyleClass().add("wb-btn-secondary");
        copyJsonBtn.setOnAction(e -> {
            mcpSnippetArea.setText(mcpServer.standardMcpJsonSnippet());
            copyToClipboard(mcpServer.standardMcpJsonSnippet());
            setStatus("✅ 已复制标准 MCP JSON（适配 Claude / Cursor / Antigravity）");
        });

        mcpSnippetArea.setEditable(false);
        mcpSnippetArea.setPrefRowCount(8);
        mcpSnippetArea.getStyleClass().add("wb-terminal");

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        VBox leftCard = new VBox(10,
                new HBox(8, UiIcons.badge(UiIcons.PLUG, 24, 13, "#38bdf8", "rgba(56,189,248,0.16)", 7),
                        cardTitle("本地 MCP 网关（仅 127.0.0.1）"), sp, mcpStatePill),
                new HBox(8, mcpToggleBtn, copyHermesBtn, copyJsonBtn),
                autoStartCk, confirmSensCk, allowShellCk,
                tinyLabel("接入配置片段（含 Bearer 安全令牌）"),
                mcpSnippetArea);
        leftCard.getStyleClass().add("wb-card");
        leftCard.setMinWidth(0);

        mcpAuditArea.setEditable(false);
        mcpAuditArea.setWrapText(true);
        mcpAuditArea.getStyleClass().add("wb-terminal");
        mcpAuditArea.setText("启动本地 MCP 后，外部 Hermes / AI 客户端每次手机工具调用都会实时记录在这里。\n");
        VBox.setVgrow(mcpAuditArea, Priority.ALWAYS);

        Button clearAudit = new Button("清空审计");
        clearAudit.getStyleClass().add("wb-btn-secondary");
        clearAudit.setOnAction(e -> mcpAuditArea.clear());
        Region sp2 = new Region();
        HBox.setHgrow(sp2, Priority.ALWAYS);

        VBox rightCard = new VBox(10,
                new HBox(8, UiIcons.badge(UiIcons.SHIELD, 24, 13, "#34d399", "rgba(16,185,129,0.16)", 7),
                        cardTitle("实时工具审计流"), sp2, clearAudit),
                mcpAuditArea);
        rightCard.getStyleClass().add("wb-card");
        rightCard.setMinWidth(0);

        grid.add(leftCard, 0, 0);
        grid.add(rightCard, 1, 0);
        GridPane.setVgrow(leftCard, Priority.ALWAYS);
        GridPane.setVgrow(rightCard, Priority.ALWAYS);
        return grid;
    }

    private void startMcpServer() {
        try {
            mcpServer.start();
            mcpToggleBtn.setText("停止本地 MCP 服务");
            mcpToggleBtn.getStyleClass().setAll("wb-btn-danger");
            mcpStatePill.setText("运行中 · :" + mcpServer.port());
            mcpStatePill.getStyleClass().setAll("wb-pill-live");
            setStatus("🟢 本地 MCP 网关已就绪：" + mcpServer.endpointUrl());
        } catch (Exception ex) {
            setStatus("启动 MCP 失败: " + ex.getMessage());
        }
    }

    private void stopMcpServer() {
        mcpServer.stop();
        mcpToggleBtn.setText("启动本地 MCP 服务");
        mcpToggleBtn.getStyleClass().setAll("wb-btn-primary");
        mcpStatePill.setText("已停止");
        mcpStatePill.getStyleClass().setAll("wb-pill-neutral");
    }

    private void refreshMcpSnippet() {
        mcpSnippetArea.setText(mcpServer.hermesYamlSnippet());
    }

    private void setStatus(String text) {
        statusBanner.setText(text);
    }

    private static void copyToClipboard(String text) {
        ClipboardContent cc = new ClipboardContent();
        cc.putString(text == null ? "" : text);
        Clipboard.getSystemClipboard().setContent(cc);
    }

    private static Label cardTitle(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("wb-card-title");
        return l;
    }

    private static Label tinyLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("wb-kv-label");
        return l;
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
