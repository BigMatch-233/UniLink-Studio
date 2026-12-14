package com.hnscrcpy.ui;

import com.hnscrcpy.android.AndroidAppCatalog;
import com.hnscrcpy.android.AndroidAppMetadataCache;
import com.hnscrcpy.audio.HapMetadata;
import com.hnscrcpy.device.AdbMdnsDiscovery;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.LanScanner;
import com.hnscrcpy.diag.DiagnosticExportService;
import com.hnscrcpy.diag.DiagnosticRegistry;
import com.hnscrcpy.stream.VideoConfig;
import com.hnscrcpy.sync.ClipboardSyncService;
import com.hnscrcpy.sync.NotificationSyncService;
import com.hnscrcpy.util.AppConfig;
import com.hnscrcpy.util.QrCodeGenerator;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.util.Duration;
import javafx.util.StringConverter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * UniLink Studio 跨平台无线远控与极客互联工作台（Linear / Raycast / Sensei 级双主题设计系统）：
 * 全矢量几何图标 · Bento 悬浮卡片矩阵 · 暗黑/极光一键热切换 · 零原生粗糙控件外露。
 */
public class MainView {

    public enum Page { DEVICES, MULTI_APP, SYNC, FILES, MONITOR, LAB, AI }

    public record Callbacks(
            Consumer<DeviceInfo> onMirror,
            Consumer<DeviceInfo> onAudioOnly,
            Consumer<DeviceInfo> onOpenFiles,
            BiConsumer<DeviceInfo, AndroidAppCatalog.AppItem> onLaunchVirtualApp,
            Function<String, String> wirelessConnector,
            Function<String, String> wirelessDisconnector,
            BiFunction<String, Consumer<String>, Optional<String>> portScanner,
            BiFunction<String, String, String> androidPairer,
            Supplier<List<AdbMdnsDiscovery.DiscoveredService>> mdnsScanner,
            Function<DeviceInfo, List<AndroidAppCatalog.AppItem>> appCatalogLoader,
            BiConsumer<DeviceInfo, List<String>> appIconFetcher,
            Consumer<String> onCopyToMac,
            Consumer<String> onPushClipboardToPhones,
            BiConsumer<String, Boolean> onSyncOptionChanged,
            BiFunction<AdbMdnsDiscovery.QrPairingSession, Consumer<String>, AutoCloseable> qrPairingStarter,
            MonitorPane.StreamStarter hardwareStreamStarter,
            PhotoGalleryPane.Callbacks photoGalleryCallbacks,
            Supplier<GeekLabPane> geekLabPaneFactory,
            Supplier<AiAssistantPane> aiAssistantPaneFactory,
            Function<DeviceInfo, OrionFileHubPane> fileHubFactory,
            Function<DeviceInfo, byte[]> monitorScreenCapturer) {

        public static Callbacks simple(Consumer<DeviceInfo> onSelect,
                                       Function<String, String> connector,
                                       Function<String, String> disconnector,
                                       BiFunction<String, Consumer<String>, Optional<String>> scanner) {
            return new Callbacks(
                    onSelect, d -> { }, d -> { }, (d, a) -> { },
                    connector, disconnector, scanner, (a, c) -> "ADB 不可用",
                    List::of, d -> List.of(), (d, pkgs) -> { }, s -> { }, s -> { }, (k, v) -> { },
                    (s, cb) -> () -> { }, (d, hz, c) -> () -> { }, PhotoGalleryPane.Callbacks.noop(),
                    () -> null, () -> null, d -> null, d -> null);
        }
    }

    private static final String[] AVATAR_COLORS = {
            "#4f46e5", "#059669", "#7c3aed", "#d97706", "#db2777", "#0891b2", "#2563eb"
    };

    private final BorderPane root = new BorderPane();
    private final StackPane contentStack = new StackPane();
    private final Map<Page, Node> pages = new LinkedHashMap<>();
    private final Map<Page, Button> navButtons = new LinkedHashMap<>();

    private final ObservableList<DeviceInfo> devices = FXCollections.observableArrayList();
    private final ObservableList<AdbMdnsDiscovery.DiscoveredService> mdnsDiscovered = FXCollections.observableArrayList();
    private final ObservableList<NotificationSyncService.SyncedNotification> notifications = FXCollections.observableArrayList();
    private final ObservableList<ClipboardSyncService.ClipboardItem> clipboardHistory = FXCollections.observableArrayList();

    private final ListView<DeviceInfo> deviceList = new ListView<>(devices);
    private final Label statusLabel = new Label("正在检测局域网与 USB 设备…");
    private final Label deviceCountBadge = new Label("0");
    private final Label notifyCountBadge = new Label("0");
    private final Button themeToggleBtn = new Button();

    private final TextField bitRateField = new TextField("30");
    private final TextField fpsField = new TextField("60");
    private final TextField wirelessField = new TextField();
    private final TextField pairAddrField = new TextField();
    private final TextField pairCodeField = new TextField();
    private final Button connectBtn = new Button("直连");
    private final Button scanPortBtn = new Button("智能扫端口");
    private final Button disconnectBtn = new Button("断开");
    private final Button pairBtn = new Button("配对连接");
    private final CheckBox autoAudioCheck = new CheckBox("投屏同步原声");
    private final CheckBox autoReconnectCheck = new CheckBox("离开自动重连");
    private final Label audioHapStatus = new Label();

    // 二维码配对状态
    private final ImageView qrImageView = new ImageView();
    private final Label qrStatusLabel = new Label("手机打开「无线调试 → 使用二维码配对设备」对准扫码即可自动入网");
    private volatile AutoCloseable activeQrWatcher;

    // 设备中心 Orion KPI & 2 列卡片网格
    private final Label kpiOnlineCount = new Label("0");
    private final Label kpiOnlinePill = new Label("等待接入");
    private final Label kpiEngineFps = new Label("60 FPS");
    private final javafx.scene.layout.GridPane deviceCardsGrid = new javafx.scene.layout.GridPane();
    private ScrollPane devicesScroll;
    private Button pairTabSwitchBtn;

    // mDNS 发现栏
    private final FlowPane mdnsContainer = new FlowPane(8, 8);
    private final VBox mdnsCard = new VBox(8);

    // 应用多开页
    private final ComboBox<DeviceInfo> appDeviceCombo = new ComboBox<>();
    private final TextField appSearchField = new TextField();
    private final CheckBox showSysAppsCheck = new CheckBox("包含系统应用");
    private final FlowPane appGrid = new FlowPane(12, 12);
    private final Label appPageHint = new Label("请选择一台已连接的 Android 10+ 设备，点击即可在独立虚拟屏窗口启动应用");
    private List<AndroidAppCatalog.AppItem> loadedApps = List.of();

    // 文件与相册页（内嵌 Orion 批量文件中心 + 无线相册）
    private final ComboBox<DeviceInfo> fileHubDeviceCombo = new ComboBox<>();
    private final StackPane fileHubHolder = new StackPane();
    private OrionFileHubPane activeFileHub;
    private String activeFileHubSerial;
    private boolean filesModeGallery;
    private Button filesTabFilesBtn;
    private MonitorPane monitorPane;
    private PhotoGalleryPane photoGalleryPane;
    private GeekLabPane geekLabPane;
    private AiAssistantPane aiAssistantPane;

    private final Callbacks cb;
    private final AppConfig appConfig;
    private final Timeline periodicRefresher;
    private Page currentPage = Page.DEVICES;
    private boolean qrTabActive;

    // ---- 兼容旧测试构造 ----
    public MainView(Consumer<DeviceInfo> onSelect,
                    Function<String, String> wirelessConnector,
                    Function<String, String> wirelessDisconnector) {
        this(Callbacks.simple(onSelect, wirelessConnector, wirelessDisconnector,
                (h, p) -> Optional.empty()), null);
    }

    public MainView(Consumer<DeviceInfo> onSelect,
                    Function<String, String> wirelessConnector,
                    Function<String, String> wirelessDisconnector,
                    BiFunction<String, Consumer<String>, Optional<String>> portScanner,
                    AppConfig appConfig) {
        this(Callbacks.simple(onSelect, wirelessConnector, wirelessDisconnector, portScanner), appConfig);
    }

    public MainView(Callbacks callbacks, AppConfig appConfig) {
        this.cb = callbacks;
        this.appConfig = appConfig;

        boolean initDark = appConfig == null || appConfig.darkMode();
        WorkbenchStyles.setDark(initDark);

        root.getStyleClass().add("wb-root");
        root.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl(initDark));

        root.setLeft(buildSidebar());
        buildAllPages();
        root.setCenter(contentStack);
        selectPage(Page.DEVICES);

        periodicRefresher = new Timeline(new KeyFrame(Duration.seconds(3), ev -> {
            renderDeviceCardsGrid();
            if (currentPage == Page.DEVICES) {
                refreshMdnsAsync();
            }
        }));
        periodicRefresher.setCycleCount(Timeline.INDEFINITE);
        periodicRefresher.play();
        refreshMdnsAsync();
    }

    private void toggleTheme() {
        boolean nextDark = !WorkbenchStyles.isDark();
        WorkbenchStyles.setDark(nextDark);
        if (appConfig != null) {
            appConfig.setDarkMode(nextDark);
            appConfig.save();
        }
        root.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl(nextDark));
        refreshThemeButtonIcon();
    }

    private void refreshThemeButtonIcon() {
        boolean dark = WorkbenchStyles.isDark();
        themeToggleBtn.setGraphic(UiIcons.stroke(
                dark ? UiIcons.SUN : UiIcons.MOON,
                14,
                dark ? "#fbbf24" : "#4f46e5"));
        themeToggleBtn.setTooltip(new Tooltip(dark ? "切换至极光浅色主题 (Porcelain Light)" : "切换至曜石暗黑主题 (Obsidian Dark)"));
    }

    // ==================== 左侧导航舱 ====================

    private VBox buildSidebar() {
        Label logoChar = new Label("U");
        logoChar.getStyleClass().add("wb-logo-letter");
        StackPane logoBox = new StackPane(logoChar);
        logoBox.getStyleClass().add("wb-logo-box");

        Label brand = new Label("UniLink");
        brand.getStyleClass().add("wb-brand-title");
        Label ver = new Label("STUDIO");
        ver.getStyleClass().add("wb-brand-ver");
        HBox brandTop = new HBox(6, brand, ver);
        brandTop.setAlignment(Pos.CENTER_LEFT);
        Label brandSub = new Label("Wireless Device Hub");
        brandSub.getStyleClass().add("wb-brand-sub");
        VBox brandTexts = new VBox(1, brandTop, brandSub);

        themeToggleBtn.getStyleClass().add("wb-theme-btn");
        refreshThemeButtonIcon();
        themeToggleBtn.setOnAction(e -> toggleTheme());

        HBox brandHeader = new HBox(10, logoBox, brandTexts, spacer(), themeToggleBtn);
        brandHeader.setAlignment(Pos.CENTER_LEFT);
        brandHeader.setPadding(new Insets(4, 2, 12, 4));

        Label sec1 = new Label("WORKSPACE · 核心互联");
        sec1.getStyleClass().add("wb-nav-section");

        deviceCountBadge.getStyleClass().add("wb-nav-badge");
        deviceCountBadge.setVisible(false);
        deviceCountBadge.setManaged(false);
        notifyCountBadge.getStyleClass().add("wb-nav-badge");
        notifyCountBadge.setVisible(false);
        notifyCountBadge.setManaged(false);

        Button navDevices = createNavButton(Page.DEVICES, "设备中心",
                UiIcons.SMARTPHONE, "#818cf8", "rgba(99,102,241,0.18)", deviceCountBadge);
        Button navMultiApp = createNavButton(Page.MULTI_APP, "应用多开",
                UiIcons.LAYERS, "#c084fc", "rgba(192,132,252,0.18)", null);
        Button navSync = createNavButton(Page.SYNC, "通知与剪贴板",
                UiIcons.BELL, "#fbbf24", "rgba(245,158,11,0.18)", notifyCountBadge);
        Button navFiles = createNavButton(Page.FILES, "相册与文件",
                UiIcons.IMAGE, "#38bdf8", "rgba(56,189,248,0.18)", null);

        Label sec2 = new Label("ENGINEERING · 极客引擎");
        sec2.getStyleClass().add("wb-nav-section");

        Button navMonitor = createNavButton(Page.MONITOR, "性能监控",
                UiIcons.ACTIVITY, "#34d399", "rgba(16,185,129,0.18)", null);
        Button navLab = createNavButton(Page.LAB, "玩机实验室",
                UiIcons.SLIDERS, "#fb7185", "rgba(244,63,94,0.18)", null);
        Button navAi = createNavButton(Page.AI, "AI 助手",
                UiIcons.BOT, "#818cf8", "rgba(99,102,241,0.22)", null);

        Region vSpacer = new Region();
        VBox.setVgrow(vSpacer, Priority.ALWAYS);

        autoAudioCheck.setSelected(appConfig == null || appConfig.audioEnabled());
        autoAudioCheck.setOnAction(e -> {
            if (appConfig != null) {
                appConfig.setAudioEnabled(autoAudioCheck.isSelected());
                appConfig.save();
            }
        });
        autoReconnectCheck.setSelected(appConfig == null || appConfig.autoReconnect());
        autoReconnectCheck.setOnAction(e -> {
            if (appConfig != null) {
                appConfig.setAutoReconnect(autoReconnectCheck.isSelected());
                appConfig.save();
            }
        });

        Button exportBtn = new Button("诊断包");
        exportBtn.getStyleClass().add("wb-btn-secondary");
        exportBtn.setGraphic(UiIcons.stroke(UiIcons.FILE_TEXT, 12.5, "#94a3b8"));
        exportBtn.setMaxWidth(Double.MAX_VALUE);
        exportBtn.setOnAction(e -> showExportDialog());

        Button logsBtn = new Button("日志");
        logsBtn.getStyleClass().add("wb-btn-secondary");
        logsBtn.setGraphic(UiIcons.stroke(UiIcons.FOLDER, 12.5, "#94a3b8"));
        logsBtn.setMaxWidth(Double.MAX_VALUE);
        logsBtn.setOnAction(e -> openLogsDir());

        HBox utilRow = new HBox(6, exportBtn, logsBtn);
        HBox.setHgrow(exportBtn, Priority.ALWAYS);
        HBox.setHgrow(logsBtn, Priority.ALWAYS);

        Label engineBadge = new Label("● 无线引擎就绪 · 0 蓝牙依赖");
        engineBadge.getStyleClass().add("wb-orion-delta-good");
        engineBadge.setMaxWidth(Double.MAX_VALUE);
        engineBadge.setAlignment(Pos.CENTER);

        VBox footerCard = new VBox(8, engineBadge, autoAudioCheck, autoReconnectCheck, new Separator(), utilRow);
        footerCard.getStyleClass().add("wb-sidebar-footer-card");

        VBox side = new VBox(4,
                brandHeader,
                sec1, navDevices, navMultiApp, navSync, navFiles,
                sec2, navMonitor, navLab, navAi,
                vSpacer, footerCard);
        side.getStyleClass().add("wb-sidebar");
        side.setPrefWidth(222);
        side.setMinWidth(214);
        side.setPadding(new Insets(16, 12, 14, 12));
        return side;
    }

    private Button createNavButton(Page page, String text, String iconSvg,
                                   String iconHex, String badgeBg, Label countBadge) {
        StackPane iconBox = UiIcons.badge(iconSvg, 26, 14, iconHex, badgeBg, 7.5);
        Label lbl = new Label(text);
        HBox content = countBadge != null
                ? new HBox(10, iconBox, lbl, spacer(), countBadge)
                : new HBox(10, iconBox, lbl);
        content.setAlignment(Pos.CENTER_LEFT);
        Button btn = new Button();
        btn.setGraphic(content);
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.getStyleClass().add("wb-nav-btn");
        btn.setOnAction(e -> selectPage(page));
        navButtons.put(page, btn);
        return btn;
    }

    public void selectPage(Page page) {
        this.currentPage = page;
        for (var entry : navButtons.entrySet()) {
            entry.getValue().getStyleClass().remove("wb-nav-btn-active");
            if (entry.getKey() == page) {
                entry.getValue().getStyleClass().add("wb-nav-btn-active");
            }
        }
        Node target = pages.get(page);
        if (target != null) {
            contentStack.getChildren().setAll(target);
        }
        if (page == Page.MULTI_APP && appDeviceCombo.getValue() != null && loadedApps.isEmpty()) {
            loadAppsForSelectedDevice();
        }
        if (page == Page.FILES) {
            if (filesModeGallery && photoGalleryPane != null) {
                photoGalleryPane.loadIfEmpty();
            } else {
                ensureEmbeddedFileHubForSelection();
            }
        }
        if (monitorPane != null) {
            monitorPane.setPageVisible(page == Page.MONITOR);
        }
        if (geekLabPane != null && page != Page.LAB) {
            geekLabPane.onPageHidden();
        }
        if (aiAssistantPane != null && page != Page.AI) {
            aiAssistantPane.onPageHidden();
        }
        if (aiAssistantPane != null && page == Page.AI) {
            aiAssistantPane.openFloatingCopilot(null);
        }
        if (page != Page.DEVICES) {
            stopQrWatcher();
        } else if (qrTabActive) {
            startFreshQrPairing();
        }
    }

    private void buildAllPages() {
        pages.put(Page.DEVICES, buildDevicesPage());
        pages.put(Page.MULTI_APP, buildMultiAppPage());
        pages.put(Page.SYNC, buildSyncPage());
        pages.put(Page.FILES, buildFilesPage());
        monitorPane = new MonitorPane(cb.hardwareStreamStarter(), cb.monitorScreenCapturer());
        pages.put(Page.MONITOR, monitorPane);
        geekLabPane = cb.geekLabPaneFactory() != null ? cb.geekLabPaneFactory().get() : null;
        pages.put(Page.LAB, geekLabPane != null ? geekLabPane : new VBox());
        aiAssistantPane = cb.aiAssistantPaneFactory() != null ? cb.aiAssistantPaneFactory().get() : null;
        pages.put(Page.AI, aiAssistantPane != null ? aiAssistantPane : new VBox());
    }

    // ==================== 页面 1：Orion 设备中心 ====================

    private Node buildDevicesPage() {
        Label title = new Label("设备中心");
        title.getStyleClass().add("wb-page-title");
        Label sub = new Label("无线 ADB / HDC 零线缆互联中枢");
        sub.getStyleClass().add("wb-page-sub");
        sub.setMinWidth(0);
        VBox titleBox = new VBox(2, title, sub);
        titleBox.setMinWidth(0);
        HBox.setHgrow(titleBox, Priority.ALWAYS);

        bitRateField.setPrefWidth(48);
        bitRateField.getStyleClass().add("wb-input");
        fpsField.setPrefWidth(46);
        fpsField.getStyleClass().add("wb-input");
        fpsField.textProperty().addListener((o, ov, nv) -> {
            String t = nv == null ? "" : nv.trim();
            kpiEngineFps.setText((t.isEmpty() ? "60" : t) + " FPS");
        });

        Button bindHapBtn = new Button("伴侣组件");
        bindHapBtn.getStyleClass().add("wb-btn-secondary");
        bindHapBtn.setGraphic(UiIcons.stroke(UiIcons.PACKAGE, 12.5, "#818cf8"));
        bindHapBtn.setMinWidth(Region.USE_PREF_SIZE);
        bindHapBtn.setOnAction(e -> chooseAudioHap());

        Button quickPairBtn = new Button("+ 扫码配对 / 无线连接");
        quickPairBtn.getStyleClass().add("wb-btn-primary");
        quickPairBtn.setMinWidth(Region.USE_PREF_SIZE);
        quickPairBtn.setOnAction(e -> {
            if (pairTabSwitchBtn != null) {
                pairTabSwitchBtn.fire();
            }
            if (devicesScroll != null) {
                devicesScroll.setVvalue(1.0);
            }
        });

        Label brLbl = new Label("码率");
        brLbl.getStyleClass().add("wb-hint");
        Label fpsLbl = new Label("帧率");
        fpsLbl.getStyleClass().add("wb-hint");
        HBox qualityBar = new HBox(6, brLbl, bitRateField, fpsLbl, fpsField, bindHapBtn);
        qualityBar.setAlignment(Pos.CENTER_LEFT);
        qualityBar.getStyleClass().add("wb-card-compact");
        qualityBar.setMinWidth(Region.USE_PREF_SIZE);

        HBox topRow = new HBox(10, titleBox, qualityBar, quickPairBtn);
        topRow.setAlignment(Pos.CENTER_LEFT);
        topRow.setMinWidth(0);

        // 3 列 Orion 顶部 KPI Bento 卡片（复刻渲染图 1）
        javafx.scene.layout.GridPane kpiStrip = new javafx.scene.layout.GridPane();
        kpiStrip.setHgap(14);
        kpiStrip.setMinWidth(0);
        for (int i = 0; i < 3; i++) {
            javafx.scene.layout.ColumnConstraints cc = new javafx.scene.layout.ColumnConstraints();
            cc.setPercentWidth(100.0 / 3.0);
            cc.setFillWidth(true);
            cc.setHgrow(Priority.ALWAYS);
            kpiStrip.getColumnConstraints().add(cc);
        }

        kpiOnlineCount.getStyleClass().add("wb-orion-kpi-value");
        kpiOnlinePill.getStyleClass().add("wb-orion-delta-neutral");
        kpiOnlinePill.setMinWidth(Region.USE_PREF_SIZE);
        kpiStrip.add(buildOrionDeviceKpi("在线设备", kpiOnlineCount, kpiOnlinePill), 0, 0);

        Label protoVal = new Label("ADB + HDC");
        protoVal.getStyleClass().add("wb-orion-kpi-value");
        protoVal.setStyle("-fx-font-size: 24px;");
        Label protoPill = new Label("纯无线 · 零蓝牙");
        protoPill.getStyleClass().add("wb-orion-delta-good");
        protoPill.setMinWidth(Region.USE_PREF_SIZE);
        kpiStrip.add(buildOrionDeviceKpi("无线双擎", protoVal, protoPill), 1, 0);

        kpiEngineFps.getStyleClass().add("wb-orion-kpi-value");
        Label enginePill = new Label("H.264 零拷贝");
        enginePill.getStyleClass().add("wb-pill-harmony");
        enginePill.setMinWidth(Region.USE_PREF_SIZE);
        kpiStrip.add(buildOrionDeviceKpi("投屏引擎", kpiEngineFps, enginePill), 2, 0);

        statusLabel.getStyleClass().add("wb-status-banner");
        statusLabel.setMaxWidth(Double.MAX_VALUE);
        statusLabel.setWrapText(true);

        // mDNS 自动发现浮层卡片
        Label mdnsTitle = new Label("局域网发现的无线调试设备（一键免输端口直连）");
        mdnsTitle.getStyleClass().add("wb-card-title");
        Button rescanMdns = new Button("重新扫描");
        rescanMdns.getStyleClass().add("wb-btn-secondary");
        rescanMdns.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        rescanMdns.setMinWidth(Region.USE_PREF_SIZE);
        rescanMdns.setOnAction(e -> refreshMdnsAsync());
        HBox mdnsHeader = new HBox(8,
                UiIcons.badge(UiIcons.WIFI, 24, 13, "#fbbf24", "rgba(245,158,11,0.16)", 7),
                mdnsTitle, spacer(), rescanMdns);
        mdnsHeader.setAlignment(Pos.CENTER_LEFT);
        mdnsContainer.setAlignment(Pos.CENTER_LEFT);
        mdnsCard.getStyleClass().add("wb-card");
        mdnsCard.getChildren().setAll(mdnsHeader, mdnsContainer);
        mdnsCard.setVisible(false);
        mdnsCard.setManaged(false);

        // 在线设备 2 列 Orion Bento 卡片矩阵（彻底消除单行 5 按钮拥挤裁切！）
        Label listTitle = new Label("已接入设备");
        listTitle.getStyleClass().add("wb-card-title");
        audioHapStatus.getStyleClass().add("wb-hint");
        refreshAudioHapLabel();
        HBox listHeader = new HBox(8, listTitle, spacer(), audioHapStatus);
        listHeader.setAlignment(Pos.CENTER_LEFT);

        deviceCardsGrid.setHgap(14);
        deviceCardsGrid.setVgap(14);
        deviceCardsGrid.setMinWidth(0);
        for (int i = 0; i < 2; i++) {
            javafx.scene.layout.ColumnConstraints cc = new javafx.scene.layout.ColumnConstraints();
            cc.setPercentWidth(50.0);
            cc.setFillWidth(true);
            cc.setHgrow(Priority.ALWAYS);
            deviceCardsGrid.getColumnConstraints().add(cc);
        }
        renderDeviceCardsGrid();

        // 无线直连与双模式配对舱
        VBox wirelessCard = buildWirelessConnectAndPairCard();

        VBox scrollBody = new VBox(14, kpiStrip, statusLabel, mdnsCard, listHeader, deviceCardsGrid, wirelessCard);
        scrollBody.setPadding(new Insets(0, 2, 18, 0));
        scrollBody.setMinWidth(0);

        devicesScroll = new ScrollPane(scrollBody);
        devicesScroll.setFitToWidth(true);
        devicesScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        devicesScroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(devicesScroll, Priority.ALWAYS);

        VBox page = new VBox(14, topRow, devicesScroll);
        page.setPadding(new Insets(22, 26, 16, 26));
        page.setMinSize(0, 0);
        return page;
    }

    private VBox buildOrionDeviceKpi(String caption, Label bigVal, Label pill) {
        Label cap = new Label(caption);
        cap.getStyleClass().add("wb-orion-kpi-label");
        HBox bottom = new HBox(10, bigVal, spacer(), pill);
        bottom.setAlignment(Pos.CENTER_LEFT);
        VBox card = new VBox(8, cap, bottom);
        card.getStyleClass().add("wb-card");
        card.setPadding(new Insets(14, 18, 14, 18));
        card.setMinWidth(0);
        return card;
    }

    private void renderDeviceCardsGrid() {
        deviceCardsGrid.getChildren().clear();
        if (devices.isEmpty()) {
            VBox emptyCard = buildEmptyState(
                    UiIcons.SMARTPHONE, "#818cf8", "rgba(99,102,241,0.15)",
                    "暂无在线设备",
                    "在下方使用无线直连、安卓扫码配对，或插入 USB 数据线即可自动接入");
            emptyCard.getStyleClass().add("wb-card");
            deviceCardsGrid.add(emptyCard, 0, 0, 2, 1);
            return;
        }
        for (int i = 0; i < devices.size(); i++) {
            DeviceInfo item = devices.get(i);
            deviceCardsGrid.add(buildOrionDeviceCard(item), i % 2, i / 2);
        }
    }

    private VBox buildOrionDeviceCard(DeviceInfo item) {
        StackPane emblem = item.isAndroid()
                ? UiIcons.badge(UiIcons.SMARTPHONE, 42, 20, "#34d399", "rgba(16,185,129,0.16)", 12)
                : UiIcons.badge(UiIcons.SMARTPHONE, 42, 20, "#60a5fa", "rgba(59,130,246,0.16)", 12);

        String displayName = (item.model() == null || item.model().isBlank()) ? item.serial() : item.model();
        Label nameLbl = new Label(displayName);
        nameLbl.getStyleClass().add("wb-device-name");
        nameLbl.setMinWidth(0);

        Label platformPill = new Label(item.isAndroid()
                ? (item.isWireless() ? "Android · 无线 ADB" : "Android · USB ADB")
                : (item.isWireless() ? "HarmonyOS · 无线 HDC" : "HarmonyOS · USB HDC"));
        platformPill.getStyleClass().add(item.isAndroid() ? "wb-pill-android" : "wb-pill-harmony");
        platformPill.setMinWidth(Region.USE_PREF_SIZE);

        Label connPill = new Label(item.isWireless() ? "WIRELESS" : "USB");
        connPill.getStyleClass().add("wb-pill-conn");
        connPill.setMinWidth(Region.USE_PREF_SIZE);

        VBox nameCol = new VBox(4, nameLbl, platformPill);
        nameCol.setMinWidth(0);
        HBox.setHgrow(nameCol, Priority.ALWAYS);

        HBox head = new HBox(12, emblem, nameCol, connPill);
        head.setAlignment(Pos.CENTER_LEFT);

        var diag = DiagnosticRegistry.get(item.serial(), item.model());
        int unread = diag == null ? 0 : diag.unreadErrors();
        if (unread > 0) {
            Label diagBadge = new Label(unread + " 异常");
            diagBadge.getStyleClass().add("wb-diag-badge");
            diagBadge.setMinWidth(Region.USE_PREF_SIZE);
            diagBadge.setOnMouseClicked(e -> {
                e.consume();
                exportDiagnostics(Set.of(item.serial()));
            });
            head.getChildren().add(diagBadge);
        }

        Label serialLine = new Label("设备标识：" + item.serial());
        serialLine.getStyleClass().add("wb-mono-sub");
        Label channelLine = new Label("传输模式：" + (item.isWireless() ? "局域网高速直连 · 低延迟音画同步" : "USB 备选通道"));
        channelLine.getStyleClass().add("wb-hint");
        VBox metaLines = new VBox(3, serialLine, channelLine);

        Button mirrorBtn = new Button("无线投屏");
        mirrorBtn.getStyleClass().add("wb-btn-primary");
        mirrorBtn.setGraphic(UiIcons.stroke(UiIcons.CAST, 12.5, "#ffffff"));
        mirrorBtn.setMinWidth(Region.USE_PREF_SIZE);
        mirrorBtn.setOnAction(e -> cb.onMirror().accept(item));

        Button audioOnlyBtn = new Button("仅听声");
        audioOnlyBtn.getStyleClass().add("wb-btn-secondary");
        audioOnlyBtn.setGraphic(UiIcons.stroke(UiIcons.HEADPHONES, 12.5, "#94a3b8"));
        audioOnlyBtn.setMinWidth(Region.USE_PREF_SIZE);
        audioOnlyBtn.setOnAction(e -> cb.onAudioOnly().accept(item));

        Button filesBtn = new Button("批量文件");
        filesBtn.getStyleClass().add("wb-btn-secondary");
        filesBtn.setGraphic(UiIcons.stroke(UiIcons.FOLDER, 12.5, "#94a3b8"));
        filesBtn.setMinWidth(Region.USE_PREF_SIZE);
        filesBtn.setOnAction(e -> {
            fileHubDeviceCombo.setValue(item);
            if (filesTabFilesBtn != null) {
                filesTabFilesBtn.fire();
            }
            selectPage(Page.FILES);
        });

        FlowPane actions = new FlowPane(8, 8, mirrorBtn, audioOnlyBtn, filesBtn);
        if (item.isAndroid()) {
            Button multiAppBtn = new Button("应用多开");
            multiAppBtn.getStyleClass().add("wb-btn-emerald");
            multiAppBtn.setGraphic(UiIcons.stroke(UiIcons.LAYERS, 12.5, "#34d399"));
            multiAppBtn.setMinWidth(Region.USE_PREF_SIZE);
            multiAppBtn.setOnAction(e -> {
                appDeviceCombo.setValue(item);
                loadedApps = List.of();
                selectPage(Page.MULTI_APP);
                loadAppsForSelectedDevice();
            });
            Button aiBtn = new Button("AI 悬浮窗");
            aiBtn.getStyleClass().add("wb-btn-soft");
            aiBtn.setGraphic(UiIcons.stroke(UiIcons.BOT, 12.5, "#a5b4fc"));
            aiBtn.setMinWidth(Region.USE_PREF_SIZE);
            aiBtn.setOnAction(e -> {
                if (aiAssistantPane != null) {
                    aiAssistantPane.openFloatingCopilot(item);
                }
            });
            actions.getChildren().addAll(multiAppBtn, aiBtn);
        }

        VBox card = new VBox(12, head, metaLines, actions);
        card.getStyleClass().add("wb-orion-device-card");
        card.setMinWidth(0);
        card.setMaxWidth(Double.MAX_VALUE);
        card.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                cb.onMirror().accept(item);
            }
        });
        return card;
    }

    private VBox buildWirelessConnectAndPairCard() {
        Button tabConnect = new Button("无线直连（鸿蒙 / 安卓）");
        tabConnect.setGraphic(UiIcons.stroke(UiIcons.WIFI, 12.5, "#818cf8"));
        tabConnect.setMinWidth(Region.USE_PREF_SIZE);
        Button tabPair = new Button("安卓首次配对（二维码 + 配对码）");
        tabPair.setGraphic(UiIcons.stroke(UiIcons.QR_CODE, 12.5, "#34d399"));
        tabPair.setMinWidth(Region.USE_PREF_SIZE);
        this.pairTabSwitchBtn = tabPair;
        tabConnect.getStyleClass().addAll("wb-seg-btn", "wb-seg-btn-active");
        tabPair.getStyleClass().add("wb-seg-btn");
        HBox segBar = new HBox(4, tabConnect, tabPair);
        segBar.getStyleClass().add("wb-seg-bar");

        // 面板 A：通用无线连接
        wirelessField.setPromptText("输入 IP:端口，或仅填局域网 IP 点击「智能扫端口」（自动识别鸿蒙 HDC / 安卓 ADB）");
        wirelessField.getStyleClass().add("wb-input");
        HBox.setHgrow(wirelessField, Priority.ALWAYS);
        connectBtn.getStyleClass().add("wb-btn-primary");
        connectBtn.setMinWidth(Region.USE_PREF_SIZE);
        scanPortBtn.getStyleClass().add("wb-btn-soft");
        scanPortBtn.setMinWidth(Region.USE_PREF_SIZE);
        disconnectBtn.getStyleClass().add("wb-btn-secondary");
        disconnectBtn.setMinWidth(Region.USE_PREF_SIZE);

        connectBtn.setOnAction(e -> wirelessToggle(true));
        scanPortBtn.setOnAction(e -> scanWirelessPort());
        disconnectBtn.setOnAction(e -> wirelessToggle(false));
        wirelessField.setOnAction(e -> {
            String t = wirelessField.getText().trim();
            if (isHostOnly(t)) scanWirelessPort();
            else wirelessToggle(true);
        });
        HBox connectRow = new HBox(8, wirelessField, connectBtn, scanPortBtn, disconnectBtn);
        connectRow.setAlignment(Pos.CENTER_LEFT);
        Label connectHint = new Label("已配对的 Android 11+ 设备开启「无线调试」后会自动浮现在上方发现栏，无需手动查端口");
        connectHint.getStyleClass().add("wb-hint");
        VBox connectPane = new VBox(8, connectRow, connectHint);

        // 面板 B：安卓首次无线配对（左侧二维码 + 右侧手动 6 位配对码双模式完整保留）
        qrImageView.setFitWidth(116);
        qrImageView.setFitHeight(116);
        qrImageView.setSmooth(false);
        StackPane qrFrame = new StackPane(qrImageView);
        qrFrame.getStyleClass().add("wb-qr-frame");

        Button refreshQrBtn = new Button("刷新二维码");
        refreshQrBtn.getStyleClass().add("wb-btn-secondary");
        refreshQrBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshQrBtn.setOnAction(e -> startFreshQrPairing());

        Label qrTitle = new Label("方式 A · 手机相机扫码配对");
        qrTitle.getStyleClass().add("wb-card-title");
        qrStatusLabel.getStyleClass().add("wb-hint");
        qrStatusLabel.setWrapText(true);
        qrStatusLabel.setMaxWidth(235);

        VBox qrInfo = new VBox(7, qrTitle, qrStatusLabel, refreshQrBtn);
        qrInfo.setAlignment(Pos.CENTER_LEFT);
        HBox qrSide = new HBox(14, qrFrame, qrInfo);
        qrSide.setAlignment(Pos.CENTER_LEFT);

        Separator vSep = new Separator(javafx.geometry.Orientation.VERTICAL);

        Label manualTitle = new Label("方式 B · 手动 6 位配对码");
        manualTitle.getStyleClass().add("wb-card-title");
        pairAddrField.setPromptText("配对 IP:端口 (例 192.168.1.50:37123)");
        pairAddrField.getStyleClass().add("wb-input");
        pairCodeField.setPromptText("6 位数字配对码");
        pairCodeField.getStyleClass().add("wb-input");
        pairBtn.getStyleClass().add("wb-btn-primary");
        pairBtn.setMinWidth(Region.USE_PREF_SIZE);
        pairBtn.setOnAction(e -> runAndroidPair());
        pairCodeField.setOnAction(e -> runAndroidPair());
        HBox codeRow = new HBox(8, pairCodeField, pairBtn);
        HBox.setHgrow(pairCodeField, Priority.ALWAYS);
        Label manualHint = new Label("路径：开发者选项 → 无线调试 → 使用配对码配对设备");
        manualHint.getStyleClass().add("wb-hint");
        VBox manualSide = new VBox(7, manualTitle, pairAddrField, codeRow, manualHint);
        HBox.setHgrow(manualSide, Priority.ALWAYS);

        HBox pairPane = new HBox(16, qrSide, vSep, manualSide);
        pairPane.setAlignment(Pos.CENTER_LEFT);
        pairPane.setVisible(false);
        pairPane.setManaged(false);

        tabConnect.setOnAction(e -> {
            qrTabActive = false;
            stopQrWatcher();
            tabConnect.getStyleClass().add("wb-seg-btn-active");
            tabPair.getStyleClass().remove("wb-seg-btn-active");
            connectPane.setVisible(true);
            connectPane.setManaged(true);
            pairPane.setVisible(false);
            pairPane.setManaged(false);
        });
        tabPair.setOnAction(e -> {
            qrTabActive = true;
            tabPair.getStyleClass().add("wb-seg-btn-active");
            tabConnect.getStyleClass().remove("wb-seg-btn-active");
            connectPane.setVisible(false);
            connectPane.setManaged(false);
            pairPane.setVisible(true);
            pairPane.setManaged(true);
            startFreshQrPairing();
        });

        HBox headerRow = new HBox(segBar, spacer());
        VBox card = new VBox(12, headerRow, connectPane, pairPane);
        card.getStyleClass().add("wb-card");
        return card;
    }

    private void configureDeviceList() {
        deviceList.getStyleClass().add("wb-list");
        deviceList.setPlaceholder(buildEmptyState(
                UiIcons.SMARTPHONE, "#818cf8", "rgba(99,102,241,0.15)",
                "暂无在线设备",
                "在下方使用无线直连、安卓扫码配对，或插入 USB 数据线即可自动接入"));
        deviceList.setCellFactory(lv -> new ListCell<>() {
            private final StackPane emblemHolder = new StackPane();
            private final Label platformPill = new Label();
            private final Label connPill = new Label();
            private final Label nameLabel = new Label();
            private final Label subLabel = new Label();
            private final Label diagBadge = new Label();
            private final Button mirrorBtn = new Button("投屏");
            private final Button multiAppBtn = new Button("多开");
            private final Button audioOnlyBtn = new Button("听声");
            private final Button filesBtn = new Button("文件");
            private final HBox titleRow = new HBox(7, nameLabel, platformPill, connPill);
            private final VBox textCol = new VBox(4, titleRow, subLabel);
            private final HBox card = new HBox(12, emblemHolder, textCol, spacer(),
                    diagBadge, multiAppBtn, audioOnlyBtn, filesBtn, mirrorBtn);

            {
                nameLabel.getStyleClass().add("wb-device-name");
                subLabel.getStyleClass().add("wb-mono-sub");
                connPill.getStyleClass().add("wb-pill-conn");
                diagBadge.getStyleClass().add("wb-diag-badge");

                mirrorBtn.getStyleClass().add("wb-btn-primary");
                mirrorBtn.setGraphic(UiIcons.stroke(UiIcons.CAST, 12.5, "#ffffff"));
                mirrorBtn.setMinWidth(Region.USE_PREF_SIZE);

                multiAppBtn.getStyleClass().add("wb-btn-emerald");
                multiAppBtn.setGraphic(UiIcons.stroke(UiIcons.LAYERS, 12.5, "#34d399"));
                multiAppBtn.setMinWidth(Region.USE_PREF_SIZE);
                multiAppBtn.setTooltip(new Tooltip("在独立虚拟屏窗口启动安卓 App，手机主屏互不干扰"));

                audioOnlyBtn.getStyleClass().add("wb-btn-secondary");
                audioOnlyBtn.setGraphic(UiIcons.stroke(UiIcons.HEADPHONES, 12.5, "#94a3b8"));
                audioOnlyBtn.setMinWidth(Region.USE_PREF_SIZE);
                audioOnlyBtn.setTooltip(new Tooltip("纯声音流转模式（零画面开销 + Mac 媒体键播控）"));

                filesBtn.getStyleClass().add("wb-btn-secondary");
                filesBtn.setGraphic(UiIcons.stroke(UiIcons.FOLDER, 12.5, "#94a3b8"));
                filesBtn.setMinWidth(Region.USE_PREF_SIZE);

                titleRow.setAlignment(Pos.CENTER_LEFT);
                card.getStyleClass().add("wb-device-card");
                card.setAlignment(Pos.CENTER_LEFT);

                diagBadge.setOnMouseClicked(e -> {
                    e.consume();
                    if (!isEmpty() && getItem() != null) exportDiagnostics(Set.of(getItem().serial()));
                });
                mirrorBtn.setOnAction(e -> {
                    if (!isEmpty() && getItem() != null) cb.onMirror().accept(getItem());
                });
                multiAppBtn.setOnAction(e -> {
                    if (!isEmpty() && getItem() != null) {
                        appDeviceCombo.setValue(getItem());
                        loadedApps = List.of();
                        selectPage(Page.MULTI_APP);
                        loadAppsForSelectedDevice();
                    }
                });
                audioOnlyBtn.setOnAction(e -> {
                    if (!isEmpty() && getItem() != null) cb.onAudioOnly().accept(getItem());
                });
                filesBtn.setOnAction(e -> {
                    if (!isEmpty() && getItem() != null) cb.onOpenFiles().accept(getItem());
                });
            }

            @Override
            protected void updateItem(DeviceInfo item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                emblemHolder.getChildren().setAll(item.isAndroid()
                        ? UiIcons.badge(UiIcons.SMARTPHONE, 42, 20, "#34d399", "rgba(16,185,129,0.16)", 12)
                        : UiIcons.badge(UiIcons.SMARTPHONE, 42, 20, "#60a5fa", "rgba(59,130,246,0.16)", 12));

                platformPill.setText(item.platform().label());
                platformPill.getStyleClass().removeAll("wb-pill-harmony", "wb-pill-android");
                platformPill.getStyleClass().add(item.isAndroid() ? "wb-pill-android" : "wb-pill-harmony");
                connPill.setText(item.isWireless() ? "WIRELESS" : "USB");
                nameLabel.setText((item.model() == null || item.model().isBlank()) ? item.serial() : item.model());
                subLabel.setText(item.subtitle());

                multiAppBtn.setVisible(item.isAndroid());
                multiAppBtn.setManaged(item.isAndroid());

                var diag = DiagnosticRegistry.get(item.serial(), item.model());
                int unread = diag == null ? 0 : diag.unreadErrors();
                diagBadge.setVisible(unread > 0);
                diagBadge.setManaged(unread > 0);
                diagBadge.setText(unread + " 异常");

                setText(null);
                setGraphic(card);
            }
        });
        deviceList.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                DeviceInfo sel = deviceList.getSelectionModel().getSelectedItem();
                if (sel != null) cb.onMirror().accept(sel);
            }
        });
    }

    private void startFreshQrPairing() {
        stopQrWatcher();
        AdbMdnsDiscovery.QrPairingSession session = AdbMdnsDiscovery.QrPairingSession.createNew();
        try {
            qrImageView.setImage(QrCodeGenerator.renderToImage(session.qrPayload(), 4));
            qrStatusLabel.setText("等待手机扫码…\n开发者选项 → 无线调试 → 使用二维码配对设备");
            activeQrWatcher = cb.qrPairingStarter().apply(session, msg ->
                    Platform.runLater(() -> {
                        qrStatusLabel.setText(msg);
                        statusLabel.setText(msg);
                    }));
        } catch (Exception ex) {
            qrStatusLabel.setText("生成二维码失败: " + ex.getMessage());
        }
    }

    private void stopQrWatcher() {
        AutoCloseable w = this.activeQrWatcher;
        this.activeQrWatcher = null;
        if (w != null) {
            try {
                w.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void refreshMdnsAsync() {
        Thread t = new Thread(() -> {
            List<AdbMdnsDiscovery.DiscoveredService> found = cb.mdnsScanner().get();
            Platform.runLater(() -> updateMdnsStrip(found));
        }, "mdns-ui-refresh");
        t.setDaemon(true);
        t.start();
    }

    private void updateMdnsStrip(List<AdbMdnsDiscovery.DiscoveredService> found) {
        Set<String> connectedSerials = new java.util.HashSet<>();
        for (DeviceInfo d : devices) {
            connectedSerials.add(d.serial());
        }
        List<AdbMdnsDiscovery.DiscoveredService> unconnected = found.stream()
                .filter(s -> !connectedSerials.contains(s.address()))
                .toList();
        mdnsDiscovered.setAll(unconnected);
        mdnsContainer.getChildren().clear();
        boolean show = !unconnected.isEmpty();
        mdnsCard.setVisible(show);
        mdnsCard.setManaged(show);
        for (var svc : unconnected) {
            Label tag = new Label("ADB mDNS");
            tag.getStyleClass().add("wb-pill-mdns");
            Label addrLbl = new Label(svc.address());
            addrLbl.getStyleClass().add("wb-row-title");
            Button quickConn = new Button("一键接入");
            quickConn.getStyleClass().add("wb-btn-primary");
            quickConn.setOnAction(e -> {
                wirelessField.setText(svc.address());
                wirelessToggle(true);
            });
            HBox chip = new HBox(9, tag, addrLbl, quickConn);
            chip.setAlignment(Pos.CENTER_LEFT);
            chip.getStyleClass().add("wb-mdns-chip");
            mdnsContainer.getChildren().add(chip);
        }
    }

    // ==================== 页面 2：安卓应用多开（独立虚拟屏） ====================

    private Node buildMultiAppPage() {
        Label title = new Label("应用多开");
        title.getStyleClass().add("wb-page-title");
        Label sub = new Label("基于 Android 10+ 独立虚拟显示屏，在电脑桌面并行运行多个手机 App 窗口，与手机主屏互不干扰");
        sub.getStyleClass().add("wb-page-sub");
        sub.setWrapText(true);

        appDeviceCombo.setPromptText("选择已连接安卓设备");
        appDeviceCombo.setMinWidth(150);
        appDeviceCombo.setPrefWidth(215);
        appDeviceCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(DeviceInfo d) {
                return d == null ? "" : d.displayName();
            }

            @Override
            public DeviceInfo fromString(String s) {
                return null;
            }
        });
        appDeviceCombo.setOnAction(e -> loadAppsForSelectedDevice());

        Button refreshAppsBtn = new Button("刷新");
        refreshAppsBtn.getStyleClass().add("wb-btn-secondary");
        refreshAppsBtn.setGraphic(UiIcons.stroke(UiIcons.REFRESH, 12, "#94a3b8"));
        refreshAppsBtn.setMinWidth(Region.USE_PREF_SIZE);
        refreshAppsBtn.setOnAction(e -> loadAppsForSelectedDevice());

        appSearchField.setPromptText("搜索应用名称或包名（如 微信 / 哔哩哔哩 / Telegram）…");
        appSearchField.getStyleClass().add("wb-input");
        HBox.setHgrow(appSearchField, Priority.ALWAYS);
        appSearchField.textProperty().addListener((o, ov, nv) -> renderAppGrid());

        showSysAppsCheck.setOnAction(e -> renderAppGrid());

        HBox bar = new HBox(10, appDeviceCombo, refreshAppsBtn, appSearchField, showSysAppsCheck);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("wb-card-compact");

        appPageHint.getStyleClass().add("wb-status-banner");
        appPageHint.setMaxWidth(Double.MAX_VALUE);

        appGrid.setPadding(new Insets(4, 2, 14, 2));
        ScrollPane scroll = new ScrollPane(appGrid);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("wb-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox page = new VBox(13, new VBox(3, title, sub), bar, appPageHint, scroll);
        page.setPadding(new Insets(22, 26, 18, 26));
        return page;
    }

    private void loadAppsForSelectedDevice() {
        DeviceInfo d = appDeviceCombo.getValue();
        if (d == null || !d.isAndroid()) {
            loadedApps = List.of();
            appPageHint.setText("请先在「设备中心」接入一台 Android 10+ 设备（独立虚拟屏多开为安卓底层能力）");
            renderAppGrid();
            return;
        }
        appPageHint.setText("正在读取 " + d.displayName() + " 的应用目录与高清图标…");
        Thread t = new Thread(() -> {
            List<AndroidAppCatalog.AppItem> list = cb.appCatalogLoader().apply(d);
            long userCount = list.stream().filter(a -> !a.systemApp()).count();
            Platform.runLater(() -> {
                loadedApps = list;
                appPageHint.setText("共发现 " + list.size() + " 款应用（第三方 " + userCount
                        + " 款）· 点击「启动」即可在独立窗口运行（后台正在同步高清图标…）");
                renderAppGrid();
            });
            List<String> orderedPkgs = list.stream()
                    .map(AndroidAppCatalog.AppItem::packageName)
                    .toList();
            for (int i = 0; i < orderedPkgs.size(); i += 16) {
                DeviceInfo cur = appDeviceCombo.getValue();
                if (cur == null || !cur.serial().equals(d.serial())) {
                    return;
                }
                List<String> batch = orderedPkgs.subList(i, Math.min(orderedPkgs.size(), i + 16));
                cb.appIconFetcher().accept(d, batch);
                Platform.runLater(this::renderAppGrid);
            }
            Platform.runLater(() -> {
                DeviceInfo cur = appDeviceCombo.getValue();
                if (cur != null && cur.serial().equals(d.serial())) {
                    appPageHint.setText("已就绪 " + list.size() + " 款应用（第三方 " + userCount
                            + " 款）· 点击任意卡片的「启动」即可开启独立窗口");
                }
            });
        }, "load-android-apps");
        t.setDaemon(true);
        t.start();
    }

    private void renderAppGrid() {
        appGrid.getChildren().clear();
        DeviceInfo dev = appDeviceCombo.getValue();
        if (dev == null) {
            return;
        }
        String q = appSearchField.getText() == null ? "" : appSearchField.getText().trim().toLowerCase();
        boolean includeSys = showSysAppsCheck.isSelected();
        int shown = 0;
        for (AndroidAppCatalog.AppItem app : loadedApps) {
            if (!includeSys && app.systemApp()) {
                continue;
            }
            if (!q.isEmpty()
                    && !app.label().toLowerCase().contains(q)
                    && !app.packageName().toLowerCase().contains(q)) {
                continue;
            }
            appGrid.getChildren().add(buildAppCard(dev, app));
            if (++shown >= 96) {
                break;
            }
        }
    }

    private HBox buildAppCard(DeviceInfo dev, AndroidAppCatalog.AppItem app) {
        Node iconNode = createAppIconNode(app.packageName(), app.shortInitial(), 40, 10);

        Label name = new Label(app.label());
        name.getStyleClass().add("wb-row-title");
        name.setMinWidth(0);
        name.setMaxWidth(Double.MAX_VALUE);
        name.setTooltip(new Tooltip(app.label() + "\n" + app.packageName()));
        Label pkg = new Label(app.packageName());
        pkg.getStyleClass().add("wb-mono-sub");
        pkg.setMinWidth(0);
        pkg.setMaxWidth(Double.MAX_VALUE);
        VBox info = new VBox(3, name, pkg);
        info.setMinWidth(0);
        HBox.setHgrow(info, Priority.ALWAYS);

        Button launch = new Button("启动");
        launch.getStyleClass().add("wb-btn-soft");
        launch.setMinWidth(Region.USE_PREF_SIZE);
        launch.setPrefWidth(Region.USE_COMPUTED_SIZE);
        launch.setOnAction(e -> cb.onLaunchVirtualApp().accept(dev, app));

        HBox card = new HBox(11, iconNode, info, launch);
        card.getStyleClass().add("wb-app-card");
        card.setAlignment(Pos.CENTER_LEFT);
        card.setPrefWidth(262);
        card.setMinWidth(246);
        card.setMaxWidth(262);
        return card;
    }

    private Node createAppIconNode(String packageName, String fallbackInitial, double size, double radius) {
        Image realIcon = AndroidAppMetadataCache.getCachedIcon(packageName);
        if (realIcon != null) {
            ImageView iv = new ImageView(realIcon);
            iv.setFitWidth(size);
            iv.setFitHeight(size);
            iv.setPreserveRatio(true);
            iv.setSmooth(true);
            Rectangle clip = new Rectangle(size, size);
            clip.setArcWidth(radius * 2);
            clip.setArcHeight(radius * 2);
            iv.setClip(clip);
            StackPane holder = new StackPane(iv);
            holder.setMinSize(size, size);
            holder.setPrefSize(size, size);
            holder.setMaxSize(size, size);
            return holder;
        }
        String key = packageName != null ? packageName : fallbackInitial;
        String bgColor = AVATAR_COLORS[Math.abs(key.hashCode()) % AVATAR_COLORS.length];
        Label initial = new Label(fallbackInitial != null && !fallbackInitial.isBlank() ? fallbackInitial : "A");
        double fontSize = Math.max(10, size * 0.42);
        initial.setStyle("-fx-text-fill: #ffffff; -fx-font-size: " + fontSize + "px; -fx-font-weight: bold;");
        StackPane avatar = new StackPane(initial);
        avatar.setMinSize(size, size);
        avatar.setPrefSize(size, size);
        avatar.setMaxSize(size, size);
        avatar.setStyle("-fx-background-color: " + bgColor + "; -fx-background-radius: " + radius + ";");
        return avatar;
    }

    // ==================== 页面 3：通知同步 + 验证码 + 双向剪贴板 ====================

    private Node buildSyncPage() {
        Label title = new Label("通知与剪贴板");
        title.getStyleClass().add("wb-page-title");
        Label sub = new Label("手机新消息实时流转 · 短信验证码智能提取自动入剪贴板（直接 ⌘V） · 跨端双向剪贴板历史");
        sub.getStyleClass().add("wb-page-sub");

        CheckBox enableNotify = new CheckBox("通知流转");
        enableNotify.setSelected(appConfig == null || appConfig.notificationSync());
        enableNotify.setOnAction(e -> cb.onSyncOptionChanged().accept("notificationSync", enableNotify.isSelected()));

        CheckBox autoOtp = new CheckBox("自动复制验证码");
        autoOtp.setSelected(appConfig == null || appConfig.autoCopyOtp());
        autoOtp.setOnAction(e -> cb.onSyncOptionChanged().accept("autoCopyOtp", autoOtp.isSelected()));

        CheckBox desktopPopup = new CheckBox("系统横幅提醒");
        desktopPopup.setSelected(appConfig == null || appConfig.desktopNotifyPopup());
        desktopPopup.setOnAction(e -> cb.onSyncOptionChanged().accept("desktopNotifyPopup", desktopPopup.isSelected()));

        CheckBox autoClip = new CheckBox("电脑剪贴板自动推送手机");
        autoClip.setSelected(appConfig == null || appConfig.autoClipboardSync());
        autoClip.setOnAction(e -> cb.onSyncOptionChanged().accept("autoClipboardSync", autoClip.isSelected()));

        Button clearBtn = new Button("清空记录");
        clearBtn.getStyleClass().add("wb-btn-secondary");
        clearBtn.setGraphic(UiIcons.stroke(UiIcons.TRASH, 12, "#94a3b8"));
        clearBtn.setMinWidth(Region.USE_PREF_SIZE);
        clearBtn.setOnAction(e -> {
            notifications.clear();
            clipboardHistory.clear();
            updateNotifyBadge();
        });

        FlowPane checksWrap = new FlowPane(14, 8, enableNotify, autoOtp, desktopPopup, autoClip);
        checksWrap.setAlignment(Pos.CENTER_LEFT);
        checksWrap.setMinWidth(0);
        HBox.setHgrow(checksWrap, Priority.ALWAYS);

        HBox toggleBar = new HBox(12, checksWrap, clearBtn);
        toggleBar.setAlignment(Pos.CENTER_LEFT);
        toggleBar.getStyleClass().add("wb-card-compact");

        // 左列：通知与验证码流
        HBox leftHeader = new HBox(8,
                UiIcons.badge(UiIcons.BELL, 24, 13, "#fbbf24", "rgba(245,158,11,0.16)", 7),
                styledTitle("实时通知 & 验证码"));
        leftHeader.setAlignment(Pos.CENTER_LEFT);

        ListView<NotificationSyncService.SyncedNotification> notifyList = new ListView<>(notifications);
        notifyList.getStyleClass().add("wb-list");
        notifyList.setPlaceholder(buildEmptyState(
                UiIcons.BELL, "#fbbf24", "rgba(245,158,11,0.14)",
                "暂无新通知",
                "收到手机消息或短信验证码时将实时呈现，并自动复制验证码到 Mac 剪贴板"));
        notifyList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(NotificationSyncService.SyncedNotification n, boolean empty) {
                super.updateItem(n, empty);
                if (empty || n == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                String fallbackChar = n.appName() != null && !n.appName().isBlank()
                        ? n.appName().substring(0, 1).toUpperCase() : "N";
                Node appIcon = createAppIconNode(n.packageName(), fallbackChar, 24, 6.5);
                Label appLbl = new Label(n.appName());
                appLbl.getStyleClass().add(n.platform().name().equals("ANDROID")
                        ? "wb-pill-android" : "wb-pill-harmony");
                appLbl.setMinWidth(Region.USE_PREF_SIZE);
                Label titleLbl = new Label(n.title());
                titleLbl.getStyleClass().add("wb-row-title");
                Label timeLbl = new Label(n.timeStr());
                timeLbl.getStyleClass().add("wb-mono-sub");
                timeLbl.setMinWidth(Region.USE_PREF_SIZE);
                HBox top = new HBox(8, appIcon, appLbl, titleLbl, spacer(), timeLbl);
                top.setAlignment(Pos.CENTER_LEFT);

                VBox box = new VBox(6, top);
                if (n.content() != null && !n.content().isBlank()) {
                    Label body = new Label(n.content());
                    body.setWrapText(true);
                    body.getStyleClass().add("wb-body-text");
                    box.getChildren().add(body);
                }
                if (n.hasOtp()) {
                    Label codeLbl = new Label(n.otpCode());
                    codeLbl.getStyleClass().add("wb-otp-code");
                    Button copyOtp = new Button("复制验证码");
                    copyOtp.getStyleClass().add("wb-btn-emerald");
                    copyOtp.setOnAction(e -> cb.onCopyToMac().accept(n.otpCode()));
                    HBox otpRow = new HBox(10, codeLbl, spacer(), copyOtp);
                    otpRow.setAlignment(Pos.CENTER_LEFT);
                    box.getChildren().add(otpRow);
                    box.getStyleClass().add("wb-otp-card");
                } else {
                    box.getStyleClass().add("wb-notify-card");
                }
                setText(null);
                setGraphic(box);
            }
        });
        VBox leftCol = new VBox(10, leftHeader, notifyList);
        leftCol.setMinWidth(0);
        VBox.setVgrow(notifyList, Priority.ALWAYS);
        HBox.setHgrow(leftCol, Priority.ALWAYS);

        // 右列：双向剪贴板流
        HBox rightHeader = new HBox(8,
                UiIcons.badge(UiIcons.CLIPBOARD, 24, 13, "#818cf8", "rgba(99,102,241,0.16)", 7),
                styledTitle("跨端剪贴板流"));
        rightHeader.setAlignment(Pos.CENTER_LEFT);

        ListView<ClipboardSyncService.ClipboardItem> clipList = new ListView<>(clipboardHistory);
        clipList.getStyleClass().add("wb-list");
        clipList.setPlaceholder(buildEmptyState(
                UiIcons.CLIPBOARD, "#818cf8", "rgba(99,102,241,0.14)",
                "剪贴板记录为空",
                "在 Mac 或已投屏手机上复制任意文本，将自动同步并在此留存历史"));
        clipList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(ClipboardSyncService.ClipboardItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                Label src = new Label(item.source());
                src.getStyleClass().add("Mac".equals(item.source()) ? "wb-pill-harmony" : "wb-pill-android");
                Label time = new Label(item.timeStr());
                time.getStyleClass().add("wb-mono-sub");
                Button copyBtn = new Button("复制");
                copyBtn.getStyleClass().add("wb-btn-secondary");
                copyBtn.setMinWidth(Region.USE_PREF_SIZE);
                copyBtn.setOnAction(e -> cb.onCopyToMac().accept(item.text()));
                Button pushBtn = new Button("推送手机");
                pushBtn.getStyleClass().add("wb-btn-soft");
                pushBtn.setMinWidth(Region.USE_PREF_SIZE);
                pushBtn.setOnAction(e -> cb.onPushClipboardToPhones().accept(item.text()));
                HBox top = new HBox(7, src, time, spacer(), copyBtn, pushBtn);
                top.setAlignment(Pos.CENTER_LEFT);

                String preview = item.text().length() > 150
                        ? item.text().substring(0, 150) + "…" : item.text();
                Label txt = new Label(preview);
                txt.setWrapText(true);
                txt.getStyleClass().add("wb-body-text");

                VBox box = new VBox(6, top, txt);
                box.getStyleClass().add("wb-notify-card");
                setText(null);
                setGraphic(box);
            }
        });
        VBox rightCol = new VBox(10, rightHeader, clipList);
        rightCol.setMinWidth(0);
        VBox.setVgrow(clipList, Priority.ALWAYS);
        HBox.setHgrow(rightCol, Priority.ALWAYS);

        HBox split = new HBox(16, leftCol, rightCol);
        VBox.setVgrow(split, Priority.ALWAYS);

        VBox page = new VBox(13, new VBox(3, title, sub), toggleBar, split);
        page.setPadding(new Insets(22, 26, 18, 26));
        return page;
    }

    // ==================== 页面 4：Orion 批量文件传输中心 + 无线相册 ====================

    private Node buildFilesPage() {
        Label title = new Label("相册与批量文件");
        title.getStyleClass().add("wb-page-title");
        Label sub = new Label("3 路并发批量导入导出 · 文件夹递归传输 · 无线高清相册墙");
        sub.getStyleClass().add("wb-page-sub");
        sub.setMinWidth(0);
        VBox titleBox = new VBox(2, title, sub);
        titleBox.setMinWidth(0);
        HBox.setHgrow(titleBox, Priority.ALWAYS);

        fileHubDeviceCombo.setPromptText("选择手机设备");
        fileHubDeviceCombo.setMinWidth(135);
        fileHubDeviceCombo.setPrefWidth(190);
        fileHubDeviceCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(DeviceInfo d) {
                return d == null ? "" : "[" + d.platform().label() + "] " + d.displayName();
            }

            @Override
            public DeviceInfo fromString(String s) {
                return null;
            }
        });
        fileHubDeviceCombo.setOnAction(e -> {
            if (!filesModeGallery) {
                ensureEmbeddedFileHubForSelection();
            }
        });

        Button tabFiles = new Button("批量文件");
        tabFiles.setGraphic(UiIcons.stroke(UiIcons.FOLDER, 12.5, "#38bdf8"));
        this.filesTabFilesBtn = tabFiles;
        Button tabGallery = new Button("无线相册");
        tabGallery.setGraphic(UiIcons.stroke(UiIcons.IMAGE, 12.5, "#a78bfa"));
        tabFiles.getStyleClass().addAll("wb-seg-btn", "wb-seg-btn-active");
        tabGallery.getStyleClass().add("wb-seg-btn");
        tabFiles.setMinWidth(Region.USE_PREF_SIZE);
        tabGallery.setMinWidth(Region.USE_PREF_SIZE);
        HBox segBar = new HBox(3, tabFiles, tabGallery);
        segBar.getStyleClass().add("wb-seg-bar");
        segBar.setMinWidth(Region.USE_PREF_SIZE);

        Button popoutBtn = new Button("独立窗口");
        popoutBtn.getStyleClass().add("wb-btn-secondary");
        popoutBtn.setGraphic(UiIcons.stroke(UiIcons.EXTERNAL, 12, "#94a3b8"));
        popoutBtn.setMinWidth(Region.USE_PREF_SIZE);
        popoutBtn.setOnAction(e -> {
            DeviceInfo d = fileHubDeviceCombo.getValue();
            if (d != null) {
                cb.onOpenFiles().accept(d);
            }
        });

        HBox header = new HBox(10, titleBox, fileHubDeviceCombo, segBar, popoutBtn);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setMinWidth(0);

        fileHubHolder.setMinSize(0, 0);
        VBox.setVgrow(fileHubHolder, Priority.ALWAYS);

        photoGalleryPane = new PhotoGalleryPane(cb.photoGalleryCallbacks());
        photoGalleryPane.setVisible(false);
        photoGalleryPane.setManaged(false);
        VBox.setVgrow(photoGalleryPane, Priority.ALWAYS);

        tabFiles.setOnAction(e -> {
            filesModeGallery = false;
            tabFiles.getStyleClass().add("wb-seg-btn-active");
            tabGallery.getStyleClass().remove("wb-seg-btn-active");
            fileHubDeviceCombo.setVisible(true);
            fileHubDeviceCombo.setManaged(true);
            fileHubHolder.setVisible(true);
            fileHubHolder.setManaged(true);
            photoGalleryPane.setVisible(false);
            photoGalleryPane.setManaged(false);
            ensureEmbeddedFileHubForSelection();
        });
        tabGallery.setOnAction(e -> {
            filesModeGallery = true;
            tabGallery.getStyleClass().add("wb-seg-btn-active");
            tabFiles.getStyleClass().remove("wb-seg-btn-active");
            fileHubDeviceCombo.setVisible(false);
            fileHubDeviceCombo.setManaged(false);
            fileHubHolder.setVisible(false);
            fileHubHolder.setManaged(false);
            photoGalleryPane.setVisible(true);
            photoGalleryPane.setManaged(true);
            photoGalleryPane.loadIfEmpty();
        });

        ensureEmbeddedFileHubForSelection();

        StackPane body = new StackPane(fileHubHolder, photoGalleryPane);
        body.setMinSize(0, 0);
        VBox.setVgrow(body, Priority.ALWAYS);

        VBox page = new VBox(12, header, body);
        page.setPadding(new Insets(20, 24, 14, 24));
        page.setMinSize(0, 0);
        return page;
    }

    private void ensureEmbeddedFileHubForSelection() {
        DeviceInfo selected = fileHubDeviceCombo.getValue();
        if (selected == null) {
            closeActiveFileHub();
            VBox empty = buildEmptyState(
                    UiIcons.FOLDER, "#38bdf8", "rgba(56,189,248,0.15)",
                    "暂无已连接设备",
                    "请先在「设备中心」接入鸿蒙或安卓手机，即可使用 3 路并发批量文件与文件夹传输");
            empty.getStyleClass().add("wb-card");
            fileHubHolder.getChildren().setAll(empty);
            return;
        }
        if (activeFileHub != null && selected.serial().equals(activeFileHubSerial)) {
            return;
        }
        closeActiveFileHub();
        OrionFileHubPane hub = cb.fileHubFactory() != null ? cb.fileHubFactory().apply(selected) : null;
        if (hub == null) {
            VBox fallback = buildEmptyState(
                    UiIcons.FOLDER, "#38bdf8", "rgba(56,189,248,0.15)",
                    selected.displayName(),
                    "点击右上角「独立窗口」打开批量文件传输器");
            fallback.getStyleClass().add("wb-card");
            fileHubHolder.getChildren().setAll(fallback);
            return;
        }
        activeFileHub = hub;
        activeFileHubSerial = selected.serial();
        fileHubHolder.getChildren().setAll(hub);
    }

    private void closeActiveFileHub() {
        OrionFileHubPane old = activeFileHub;
        activeFileHub = null;
        activeFileHubSerial = null;
        if (old != null) {
            old.close();
        }
    }

    private static Label styledTitle(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("wb-card-title");
        return l;
    }

    private static VBox buildEmptyState(String svgPath, String iconHex, String badgeBg,
                                        String headline, String caption) {
        StackPane badge = UiIcons.badge(svgPath, 46, 21, iconHex, badgeBg, 14);
        Label h = new Label(headline);
        h.getStyleClass().add("wb-card-title");
        Label c = new Label(caption);
        c.getStyleClass().add("wb-hint");
        c.setWrapText(true);
        c.setMaxWidth(340);
        c.setAlignment(Pos.CENTER);
        VBox box = new VBox(8, badge, h, c);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(26, 16, 26, 16));
        return box;
    }

    // ==================== 外部数据注入 ====================

    public void setDevices(List<DeviceInfo> list) {
        devices.setAll(list);
        deviceCountBadge.setText(String.valueOf(list.size()));
        deviceCountBadge.setVisible(!list.isEmpty());
        deviceCountBadge.setManaged(!list.isEmpty());

        kpiOnlineCount.setText(String.valueOf(list.size()));
        kpiOnlinePill.getStyleClass().removeAll("wb-orion-delta-good", "wb-orion-delta-neutral");
        if (list.isEmpty()) {
            kpiOnlinePill.setText("等待接入");
            kpiOnlinePill.getStyleClass().add("wb-orion-delta-neutral");
        } else {
            kpiOnlinePill.setText("● 已连接");
            kpiOnlinePill.getStyleClass().add("wb-orion-delta-good");
        }
        renderDeviceCardsGrid();

        statusLabel.setText(list.isEmpty()
                ? "等待设备接入 · 支持无线直连、Android 扫码配对、mDNS 零配置自动发现或 USB 数据线"
                : "● 已在线 " + list.size() + " 台设备 · 双击任意设备卡片即可立即发起高清原声投屏");

        List<DeviceInfo> androids = list.stream().filter(DeviceInfo::isAndroid).toList();
        DeviceInfo prevSel = appDeviceCombo.getValue();
        appDeviceCombo.getItems().setAll(androids);
        if (prevSel != null && androids.stream().anyMatch(d -> d.serial().equals(prevSel.serial()))) {
            appDeviceCombo.setValue(androids.stream()
                    .filter(d -> d.serial().equals(prevSel.serial())).findFirst().orElse(null));
        } else if (!androids.isEmpty()) {
            appDeviceCombo.setValue(androids.get(0));
        } else {
            appDeviceCombo.setValue(null);
            loadedApps = List.of();
            renderAppGrid();
        }

        DeviceInfo prevFileDev = fileHubDeviceCombo.getValue();
        fileHubDeviceCombo.getItems().setAll(list);
        if (prevFileDev != null && list.stream().anyMatch(d -> d.serial().equals(prevFileDev.serial()))) {
            fileHubDeviceCombo.setValue(list.stream()
                    .filter(d -> d.serial().equals(prevFileDev.serial())).findFirst().orElse(null));
        } else if (!list.isEmpty()) {
            DeviceInfo preferred = list.stream().filter(DeviceInfo::isAndroid).findFirst().orElse(list.get(0));
            fileHubDeviceCombo.setValue(preferred);
        } else {
            fileHubDeviceCombo.setValue(null);
        }
        if (currentPage == Page.FILES && !filesModeGallery) {
            ensureEmbeddedFileHubForSelection();
        }
        if (monitorPane != null) {
            monitorPane.setDevices(list);
        }
        if (photoGalleryPane != null) {
            photoGalleryPane.setDevices(list);
        }
        if (geekLabPane != null) {
            geekLabPane.setDevices(list);
        }
        if (aiAssistantPane != null) {
            aiAssistantPane.setDevices(list);
        }
        updateMdnsStrip(new ArrayList<>(mdnsDiscovered));
    }

    public void setBackgroundMode(boolean hidden) {
        if (monitorPane != null) {
            monitorPane.setPageVisible(!hidden && currentPage == Page.MONITOR);
        }
        if (hidden && geekLabPane != null) {
            geekLabPane.onPageHidden();
        }
        if (hidden && aiAssistantPane != null) {
            aiAssistantPane.onPageHidden();
        }
    }

    public void addNotification(NotificationSyncService.SyncedNotification n) {
        Platform.runLater(() -> {
            notifications.add(0, n);
            while (notifications.size() > 80) {
                notifications.remove(notifications.size() - 1);
            }
            updateNotifyBadge();
        });
    }

    public void addClipboardItem(ClipboardSyncService.ClipboardItem item) {
        Platform.runLater(() -> {
            clipboardHistory.add(0, item);
            while (clipboardHistory.size() > 60) {
                clipboardHistory.remove(clipboardHistory.size() - 1);
            }
        });
    }

    private void updateNotifyBadge() {
        int count = notifications.size();
        notifyCountBadge.setText(count > 99 ? "99+" : String.valueOf(count));
        notifyCountBadge.setVisible(count > 0);
        notifyCountBadge.setManaged(count > 0);
    }

    // ==================== 无线操作与校验 ====================

    private void runAndroidPair() {
        String addr = pairAddrField.getText().trim();
        String code = pairCodeField.getText().trim();
        String addrErr = validateAddr(addr);
        if (addrErr != null) {
            statusLabel.setText("配对地址格式有误: " + addrErr);
            return;
        }
        if (code.length() < 6) {
            statusLabel.setText("请输入手机无线调试显示的 6 位配对码");
            return;
        }
        pairBtn.setDisable(true);
        statusLabel.setText("正在与 Android 设备 " + addr + " 执行配对握手…");
        Thread t = new Thread(() -> {
            String err = cb.androidPairer().apply(addr, code);
            Platform.runLater(() -> {
                pairBtn.setDisable(false);
                if (err == null) {
                    String ip = LanScanner.extractHost(addr);
                    if (!ip.isEmpty()) wirelessField.setText(ip);
                    pairCodeField.clear();
                    statusLabel.setText("安卓无线配对成功 · 正在通过 mDNS 自动发现接入端口…");
                    refreshMdnsAsync();
                } else {
                    statusLabel.setText("配对失败: " + err);
                }
            });
        }, "android-pair");
        t.setDaemon(true);
        t.start();
    }

    private void scanWirelessPort() {
        String raw = wirelessField.getText().trim();
        String host = LanScanner.extractHost(raw);
        if (host.isEmpty() || !host.matches("[A-Za-z0-9.\\-]+")) {
            statusLabel.setText("请先填写手机局域网 IP（如 192.168.1.50）");
            return;
        }
        setWirelessButtonsDisabled(true);
        Thread t = new Thread(() -> {
            Optional<String> found = cb.portScanner().apply(host,
                    msg -> Platform.runLater(() -> statusLabel.setText(msg)));
            Platform.runLater(() -> {
                setWirelessButtonsDisabled(false);
                if (found.isPresent()) {
                    wirelessField.setText(found.get());
                    statusLabel.setText("已自动发现并接入无线端口 " + found.get());
                } else {
                    statusLabel.setText("未扫到开放的无线调试端口，请确认手机已开启「无线调试」");
                }
            });
        }, "wireless-port-scan");
        t.setDaemon(true);
        t.start();
    }

    private void wirelessToggle(boolean connect) {
        String addr = wirelessField.getText().trim();
        if (addr.isEmpty()) {
            statusLabel.setText("请输入 IP:端口（或只填 IP 点「智能扫端口」）");
            return;
        }
        if (connect && isHostOnly(addr)) {
            scanWirelessPort();
            return;
        }
        String err = validateAddr(addr);
        if (err != null) {
            statusLabel.setText(err);
            return;
        }
        var action = connect ? cb.wirelessConnector() : cb.wirelessDisconnector();
        setWirelessButtonsDisabled(true);
        statusLabel.setText((connect ? "正在连接 " : "正在断开 ") + addr + " …");
        Thread t = new Thread(() -> {
            String failure = action.apply(addr);
            Platform.runLater(() -> {
                setWirelessButtonsDisabled(false);
                if (failure == null) {
                    statusLabel.setText((connect ? "已无线接入 " : "已断开 ") + addr);
                } else {
                    statusLabel.setText((connect ? "连接失败: " : "断开失败: ") + failure);
                }
            });
        }, "wireless-toggle");
        t.setDaemon(true);
        t.start();
    }

    private void setWirelessButtonsDisabled(boolean disabled) {
        connectBtn.setDisable(disabled);
        scanPortBtn.setDisable(disabled);
        disconnectBtn.setDisable(disabled);
    }

    private void refreshAudioHapLabel() {
        if (appConfig == null) {
            audioHapStatus.setText("");
            return;
        }
        String hapPath = appConfig.audioHapPath();
        if (hapPath != null && !hapPath.isBlank() && Files.isRegularFile(Path.of(hapPath))) {
            audioHapStatus.setText("鸿蒙伴侣: " + Path.of(hapPath).getFileName());
        } else {
            Optional<Path> autoHap = HapMetadata.findLocalSignedHap();
            audioHapStatus.setText(autoHap.isPresent()
                    ? "鸿蒙伴侣: " + autoHap.get().getFileName()
                    : "鸿蒙伴侣: 自动识别手机已装组件");
        }
    }

    private void chooseAudioHap() {
        var owner = root.getScene() == null ? null : root.getScene().getWindow();
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择已签名的鸿蒙 UniLink 伴侣组件 (.hap)");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("鸿蒙应用安装包 (*.hap)", "*.hap"));
        File chosen = chooser.showOpenDialog(owner);
        if (chosen == null || appConfig == null) return;
        Path p = chosen.toPath();
        String bundle = HapMetadata.readBundleName(p).orElse(appConfig.audioBundleName());
        appConfig.setAudioHapPath(p.toString());
        appConfig.setAudioBundleName(bundle);
        appConfig.setAudioEnabled(true);
        appConfig.save();
        autoAudioCheck.setSelected(true);
        refreshAudioHapLabel();
        statusLabel.setText("已绑定鸿蒙伴侣组件: " + p.getFileName());
    }

    public Parent getRoot() {
        return root;
    }

    public VideoConfig videoConfig() {
        VideoConfig cfg = VideoConfig.defaults();
        try {
            cfg = cfg.withBitRate(Integer.parseInt(bitRateField.getText().trim()));
        } catch (NumberFormatException ignored) {
        }
        try {
            cfg = cfg.withFps(Integer.parseInt(fpsField.getText().trim()));
        } catch (NumberFormatException ignored) {
        }
        return cfg;
    }

    public void applyConfig(int bitRateMbps, int fps) {
        bitRateField.setText(String.valueOf(bitRateMbps));
        fpsField.setText(String.valueOf(fps));
    }

    public void setWirelessAddr(String addr) {
        if (addr != null && !addr.isBlank()) {
            wirelessField.setText(addr.trim());
        }
    }

    public void dispose() {
        stopQrWatcher();
        periodicRefresher.stop();
        closeActiveFileHub();
        if (monitorPane != null) {
            monitorPane.stop();
        }
        if (geekLabPane != null) {
            geekLabPane.onPageHidden();
        }
        if (aiAssistantPane != null) {
            aiAssistantPane.dispose();
        }
    }

    static boolean isHostOnly(String addr) {
        return addr != null && !addr.isEmpty() && !addr.contains(":") && addr.matches("[A-Za-z0-9.\\-]+");
    }

    static String validateAddr(String addr) {
        int idx = addr.lastIndexOf(':');
        if (idx <= 0 || idx == addr.length() - 1) {
            return "格式应为 IP:端口，如 192.168.1.100:10123";
        }
        String host = addr.substring(0, idx);
        String port = addr.substring(idx + 1);
        if (!host.matches("[A-Za-z0-9.\\-]+")) {
            return "IP 地址格式不正确: " + host;
        }
        try {
            int p = Integer.parseInt(port);
            if (p < 1 || p > 65535) return "端口超出范围 (1-65535): " + port;
        } catch (NumberFormatException e) {
            return "端口格式不正确: " + port;
        }
        return null;
    }

    private Region spacer() {
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        return s;
    }

    private void showExportDialog() {
        var entries = DiagnosticRegistry.all();
        if (entries.isEmpty()) {
            statusLabel.setText("暂无诊断记录");
            return;
        }
        Dialog<Set<String>> dialog = new Dialog<>();
        dialog.setTitle("导出诊断日志");
        dialog.setHeaderText("选择要导出的设备（包含异常事件记录与运行日志）");
        var pane = dialog.getDialogPane();
        pane.setMinWidth(400);
        ToggleGroup group = new ToggleGroup();
        VBox box = new VBox(6);
        box.setPadding(new Insets(10, 6, 10, 6));
        for (var d : entries) {
            String text = d.deviceName() + " (" + d.serial() + ")"
                    + (d.isOnline() ? " · 在线" : " · 离线")
                    + (d.unreadErrors() > 0 ? " · " + d.unreadErrors() + " 条异常" : "");
            RadioButton rb = new RadioButton(text);
            rb.setToggleGroup(group);
            rb.setUserData(d.serial());
            box.getChildren().add(rb);
        }
        RadioButton all = new RadioButton("全部设备（合并导出）");
        all.setToggleGroup(group);
        all.setUserData("ALL");
        box.getChildren().add(all);
        group.getToggles().get(0).setSelected(true);
        pane.setContent(box);
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.setResultConverter(bt -> {
            if (bt.getButtonData() != ButtonBar.ButtonData.OK_DONE || group.getSelectedToggle() == null) return null;
            String v = (String) group.getSelectedToggle().getUserData();
            if ("ALL".equals(v)) {
                Set<String> allSet = new java.util.HashSet<>();
                for (var t : group.getToggles()) {
                    if (t.getUserData() instanceof String s && !"ALL".equals(s)) allSet.add(s);
                }
                return allSet;
            }
            return Set.of(v);
        });
        var owner = root.getScene() == null ? null : root.getScene().getWindow();
        if (owner != null) dialog.initOwner(owner);
        dialog.showAndWait().ifPresent(this::exportDiagnostics);
    }

    private void exportDiagnostics(Set<String> serials) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("导出诊断日志");
        chooser.setInitialFileName(DiagnosticExportService.suggestedFileName());
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Zip 压缩包", "*.zip"));
        var owner = root.getScene() == null ? null : root.getScene().getWindow();
        var chosen = chooser.showSaveDialog(owner);
        if (chosen == null) return;
        try {
            Path saved = DiagnosticExportService.export(serials, chosen.toPath());
            statusLabel.setText("诊断日志已导出: " + saved);
        } catch (Exception ex) {
            statusLabel.setText("导出失败: " + ex.getMessage());
            new Alert(Alert.AlertType.ERROR, "导出失败: " + ex.getMessage()).showAndWait();
        }
    }

    private void openLogsDir() {
        openLocalDir(Paths.get(System.getProperty("user.home"), ".hnscrcpy", "logs"));
    }

    private void openDownloadsDir() {
        openLocalDir(Paths.get(System.getProperty("user.home"), "Downloads", "UniLink"));
    }

    private void openLocalDir(Path dir) {
        try {
            Files.createDirectories(dir);
            String cmd = com.hnscrcpy.util.Platform.isMac() ? "open"
                    : (com.hnscrcpy.util.Platform.isWindows() ? "explorer" : "xdg-open");
            new ProcessBuilder(cmd, dir.toString()).start();
        } catch (Exception ex) {
            statusLabel.setText("打开目录失败: " + ex.getMessage());
        }
    }
}
