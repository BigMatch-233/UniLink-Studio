package com.hnscrcpy.ui;

import com.hnscrcpy.util.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.control.Button;
import javafx.scene.control.Separator;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 右侧悬浮竖排工具条（白底圆角胶囊）：关闭 / 菜单 / 文件管理 / 电脑听声 / 播控 /
 * 音量± / 截图 / 旋转 / 电源 / 粘贴 / 导航键（返回·主页·最近任务）。
 */
public final class SideToolbar extends VBox {

    /** 工具条与菜单共用的动作集。 */
    public record Actions(Runnable onClose, Runnable onScreenshot, Runnable onRotate,
                          Runnable onPower, Runnable onVolumeUp, Runnable onVolumeDown,
                          Runnable onBack, Runnable onHome, Runnable onRecent,
                          Runnable onPaste, Runnable onTextInput, Runnable onToggleTop,
                          Runnable onAbout, BooleanSupplier topState,
                          Runnable onToggleAudio, Runnable onConfigAudioHap,
                          BooleanSupplier audioState,
                          Runnable onMediaPrevious, Runnable onMediaPlayPause, Runnable onMediaNext,
                          Runnable onShowMainWindow,
                          Runnable onOpenFiles,
                          Runnable onToggleDisplayPower,
                          BooleanSupplier displayPowerOffState,
                          BooleanSupplier supportsDisplayPower,
                          Runnable onPhoneMute,
                          BooleanSupplier phoneMutedState,
                          Runnable onToggleRecordMp4,
                          BooleanSupplier mp4RecordingState,
                          Runnable onToggleRecordGif,
                          BooleanSupplier gifRecordingState) {

        /** 兼容旧 14 参数构造。 */
        public Actions(Runnable onClose, Runnable onScreenshot, Runnable onRotate,
                       Runnable onPower, Runnable onVolumeUp, Runnable onVolumeDown,
                       Runnable onBack, Runnable onHome, Runnable onRecent,
                       Runnable onPaste, Runnable onTextInput, Runnable onToggleTop,
                       Runnable onAbout, BooleanSupplier topState) {
            this(onClose, onScreenshot, onRotate, onPower, onVolumeUp, onVolumeDown,
                    onBack, onHome, onRecent, onPaste, onTextInput, onToggleTop,
                    onAbout, topState, () -> { }, () -> { }, () -> false,
                    () -> { }, () -> { }, () -> { }, () -> { },
                    () -> { }, () -> { }, () -> false, () -> false,
                    () -> { }, () -> false, () -> { }, () -> false, () -> { }, () -> false);
        }

        /** 兼容 17 参数构造。 */
        public Actions(Runnable onClose, Runnable onScreenshot, Runnable onRotate,
                       Runnable onPower, Runnable onVolumeUp, Runnable onVolumeDown,
                       Runnable onBack, Runnable onHome, Runnable onRecent,
                       Runnable onPaste, Runnable onTextInput, Runnable onToggleTop,
                       Runnable onAbout, BooleanSupplier topState,
                       Runnable onToggleAudio, Runnable onConfigAudioHap,
                       BooleanSupplier audioState) {
            this(onClose, onScreenshot, onRotate, onPower, onVolumeUp, onVolumeDown,
                    onBack, onHome, onRecent, onPaste, onTextInput, onToggleTop,
                    onAbout, topState, onToggleAudio, onConfigAudioHap, audioState,
                    () -> { }, () -> { }, () -> { }, () -> { },
                    () -> { }, () -> { }, () -> false, () -> false,
                    () -> { }, () -> false, () -> { }, () -> false, () -> { }, () -> false);
        }

        /** 兼容 20 参数构造。 */
        public Actions(Runnable onClose, Runnable onScreenshot, Runnable onRotate,
                       Runnable onPower, Runnable onVolumeUp, Runnable onVolumeDown,
                       Runnable onBack, Runnable onHome, Runnable onRecent,
                       Runnable onPaste, Runnable onTextInput, Runnable onToggleTop,
                       Runnable onAbout, BooleanSupplier topState,
                       Runnable onToggleAudio, Runnable onConfigAudioHap,
                       BooleanSupplier audioState,
                       Runnable onMediaPrevious, Runnable onMediaPlayPause, Runnable onMediaNext) {
            this(onClose, onScreenshot, onRotate, onPower, onVolumeUp, onVolumeDown,
                    onBack, onHome, onRecent, onPaste, onTextInput, onToggleTop,
                    onAbout, topState, onToggleAudio, onConfigAudioHap, audioState,
                    onMediaPrevious, onMediaPlayPause, onMediaNext, () -> { },
                    () -> { }, () -> { }, () -> false, () -> false,
                    () -> { }, () -> false, () -> { }, () -> false, () -> { }, () -> false);
        }

        /** 兼容 21 参数构造。 */
        public Actions(Runnable onClose, Runnable onScreenshot, Runnable onRotate,
                       Runnable onPower, Runnable onVolumeUp, Runnable onVolumeDown,
                       Runnable onBack, Runnable onHome, Runnable onRecent,
                       Runnable onPaste, Runnable onTextInput, Runnable onToggleTop,
                       Runnable onAbout, BooleanSupplier topState,
                       Runnable onToggleAudio, Runnable onConfigAudioHap,
                       BooleanSupplier audioState,
                       Runnable onMediaPrevious, Runnable onMediaPlayPause, Runnable onMediaNext,
                       Runnable onShowMainWindow) {
            this(onClose, onScreenshot, onRotate, onPower, onVolumeUp, onVolumeDown,
                    onBack, onHome, onRecent, onPaste, onTextInput, onToggleTop,
                    onAbout, topState, onToggleAudio, onConfigAudioHap, audioState,
                    onMediaPrevious, onMediaPlayPause, onMediaNext, onShowMainWindow,
                    () -> { }, () -> { }, () -> false, () -> false,
                    () -> { }, () -> false, () -> { }, () -> false, () -> { }, () -> false);
        }

        /** 兼容 25 参数构造。 */
        public Actions(Runnable onClose, Runnable onScreenshot, Runnable onRotate,
                       Runnable onPower, Runnable onVolumeUp, Runnable onVolumeDown,
                       Runnable onBack, Runnable onHome, Runnable onRecent,
                       Runnable onPaste, Runnable onTextInput, Runnable onToggleTop,
                       Runnable onAbout, BooleanSupplier topState,
                       Runnable onToggleAudio, Runnable onConfigAudioHap,
                       BooleanSupplier audioState,
                       Runnable onMediaPrevious, Runnable onMediaPlayPause, Runnable onMediaNext,
                       Runnable onShowMainWindow, Runnable onOpenFiles,
                       Runnable onToggleDisplayPower,
                       BooleanSupplier displayPowerOffState,
                       BooleanSupplier supportsDisplayPower) {
            this(onClose, onScreenshot, onRotate, onPower, onVolumeUp, onVolumeDown,
                    onBack, onHome, onRecent, onPaste, onTextInput, onToggleTop,
                    onAbout, topState, onToggleAudio, onConfigAudioHap, audioState,
                    onMediaPrevious, onMediaPlayPause, onMediaNext, onShowMainWindow,
                    onOpenFiles, onToggleDisplayPower, displayPowerOffState, supportsDisplayPower,
                    () -> { }, () -> false, () -> { }, () -> false, () -> { }, () -> false);
        }

        /** 兼容 27 参数构造。 */
        public Actions(Runnable onClose, Runnable onScreenshot, Runnable onRotate,
                       Runnable onPower, Runnable onVolumeUp, Runnable onVolumeDown,
                       Runnable onBack, Runnable onHome, Runnable onRecent,
                       Runnable onPaste, Runnable onTextInput, Runnable onToggleTop,
                       Runnable onAbout, BooleanSupplier topState,
                       Runnable onToggleAudio, Runnable onConfigAudioHap,
                       BooleanSupplier audioState,
                       Runnable onMediaPrevious, Runnable onMediaPlayPause, Runnable onMediaNext,
                       Runnable onShowMainWindow, Runnable onOpenFiles,
                       Runnable onToggleDisplayPower,
                       BooleanSupplier displayPowerOffState,
                       BooleanSupplier supportsDisplayPower,
                       Runnable onPhoneMute, BooleanSupplier phoneMutedState) {
            this(onClose, onScreenshot, onRotate, onPower, onVolumeUp, onVolumeDown,
                    onBack, onHome, onRecent, onPaste, onTextInput, onToggleTop,
                    onAbout, topState, onToggleAudio, onConfigAudioHap, audioState,
                    onMediaPrevious, onMediaPlayPause, onMediaNext, onShowMainWindow,
                    onOpenFiles, onToggleDisplayPower, displayPowerOffState, supportsDisplayPower,
                    onPhoneMute, phoneMutedState, () -> { }, () -> false, () -> { }, () -> false);
        }
    }

    /** 菜单项：图标 + 文案 + 快捷键（可空）+ 勾选态。MirrorWindow 用 shortcut 注册加速器。 */
    public record MenuEntry(String label, Group icon, KeyCombination shortcut,
                            String shortcutText, Runnable action, boolean checked) {
    }

    private static final double ICON = 17.5;
    private static final double MENU_ICON = 15;
    private static final double MENU_ICON_CELL = 20;

    private final Actions actions;
    private final Popup menu = new Popup();
    private final Button audioBtn;
    private final Button phoneMuteBtn;
    private final Button recMp4Btn;
    private final Button recGifBtn;

    public SideToolbar(Actions actions) {
        this.actions = actions;
        getStyleClass().add("tool-pill");
        setAlignment(Pos.CENTER);
        setSpacing(3);

        Button close = iconButton(ToolIcons.svg(ToolIcons.CLOSE, ICON), "关闭窗口");
        close.setOnAction(e -> actions.onClose().run());
        Button menuBtn = iconButton(ToolIcons.svg(ToolIcons.MENU, ICON), "菜单");
        menuBtn.setOnAction(e -> showMenu(menuBtn));
        Button filesBtn = iconButton(ToolIcons.svg(ToolIcons.FOLDER_HAP, ICON), "无线文件管理 (⌘E)");
        filesBtn.setOnAction(e -> actions.onOpenFiles().run());

        audioBtn = iconButton(ToolIcons.svg(ToolIcons.HEADSET_OFF, ICON), "电脑听声同步");
        audioBtn.setOnAction(e -> actions.onToggleAudio().run());
        refreshAudioState();

        Button mediaPrev = iconButton(ToolIcons.svg(ToolIcons.SKIP_PREV, ICON), "上一首 (⌘[)");
        mediaPrev.setOnAction(e -> actions.onMediaPrevious().run());
        Button mediaPlayPause = iconButton(ToolIcons.svg(ToolIcons.PLAY_PAUSE, ICON), "播放 / 暂停 (⌘P)");
        mediaPlayPause.setOnAction(e -> actions.onMediaPlayPause().run());
        Button mediaNext = iconButton(ToolIcons.svg(ToolIcons.SKIP_NEXT, ICON), "下一首 (⌘])");
        mediaNext.setOnAction(e -> actions.onMediaNext().run());

        Button volUp = iconButton(ToolIcons.svg(ToolIcons.VOL_UP, ICON), "手机音量加");
        volUp.setOnAction(e -> actions.onVolumeUp().run());
        Button volDown = iconButton(ToolIcons.svg(ToolIcons.VOL_DOWN, ICON), "手机音量减");
        volDown.setOnAction(e -> actions.onVolumeDown().run());
        phoneMuteBtn = iconButton(ToolIcons.svg(ToolIcons.VOL_MUTE, ICON), "手机一键静音 (0) (⇧⌘M)");
        phoneMuteBtn.setOnAction(e -> actions.onPhoneMute().run());
        refreshPhoneMuteState();

        Button shot = iconButton(ToolIcons.svg(ToolIcons.CAMERA, ICON, true), "截图");
        shot.setOnAction(e -> actions.onScreenshot().run());
        recMp4Btn = iconButton(ToolIcons.svg(ToolIcons.RECORD_VIDEO, ICON), "录制高清 MP4（含声音 · ⇧⌘R）");
        recMp4Btn.setOnAction(e -> actions.onToggleRecordMp4().run());
        recGifBtn = iconButton(ToolIcons.svg(ToolIcons.RECORD_GIF, ICON), "录制 GIF 动图 (⇧⌘G)");
        recGifBtn.setOnAction(e -> actions.onToggleRecordGif().run());
        refreshRecordingState();
        Button rotate = iconButton(ToolIcons.svg(ToolIcons.ROTATE, ICON), "旋转");
        rotate.setOnAction(e -> actions.onRotate().run());
        Button power = iconButton(ToolIcons.svg(ToolIcons.POWER, ICON), "电源");
        power.setOnAction(e -> actions.onPower().run());
        Button paste = iconButton(ToolIcons.svg(ToolIcons.PASTE, ICON), "粘贴到输入框");
        paste.setOnAction(e -> actions.onPaste().run());

        Button back = iconButton(ToolIcons.navBack(ICON), "返回");
        back.setOnAction(e -> actions.onBack().run());
        Button home = iconButton(ToolIcons.navHome(ICON), "主页");
        home.setOnAction(e -> actions.onHome().run());
        Button recent = iconButton(ToolIcons.navRecent(ICON), "最近任务");
        recent.setOnAction(e -> actions.onRecent().run());

        getChildren().addAll(
                close, menuBtn, filesBtn,
                hSep(),
                audioBtn, mediaPrev, mediaPlayPause, mediaNext, volUp, volDown, phoneMuteBtn,
                hSep(),
                shot, recMp4Btn, recGifBtn, rotate, power, paste,
                hSep(),
                back, home, recent);
    }

    /** 刷新工具栏上手机静音按钮高亮与提示。 */
    public void refreshPhoneMuteState() {
        boolean muted = actions.phoneMutedState().getAsBoolean();
        if (muted) {
            phoneMuteBtn.setGraphic(ToolIcons.svgColored(ToolIcons.VOL_MUTE, ICON, ToolIcons.ACTIVE_GREEN));
            phoneMuteBtn.getStyleClass().remove("tool-btn-active");
            phoneMuteBtn.getStyleClass().add("tool-btn-active");
            phoneMuteBtn.setTooltip(new Tooltip("手机当前已静音 (0) · 点击再次确认静音 (⇧⌘M)"));
        } else {
            phoneMuteBtn.setGraphic(ToolIcons.svg(ToolIcons.VOL_MUTE, ICON));
            phoneMuteBtn.getStyleClass().remove("tool-btn-active");
            phoneMuteBtn.setTooltip(new Tooltip("手机一键静音 (0) (⇧⌘M)"));
        }
    }

    /** 刷新工具栏上录屏 / GIF 录制按钮的激活样式与提示。 */
    public void refreshRecordingState() {
        boolean mp4 = actions.mp4RecordingState().getAsBoolean();
        if (mp4) {
            recMp4Btn.setGraphic(ToolIcons.svgColored(ToolIcons.RECORD_VIDEO, ICON, ToolIcons.ACTIVE_RED));
            recMp4Btn.getStyleClass().remove("tool-btn-active");
            recMp4Btn.getStyleClass().add("tool-btn-active");
            recMp4Btn.setTooltip(new Tooltip("🔴 正在录制 MP4（点击停止并保存 · ⇧⌘R）"));
        } else {
            recMp4Btn.setGraphic(ToolIcons.svg(ToolIcons.RECORD_VIDEO, ICON));
            recMp4Btn.getStyleClass().remove("tool-btn-active");
            recMp4Btn.setTooltip(new Tooltip("录制高清 MP4（含声音 · ⇧⌘R）"));
        }
        boolean gif = actions.gifRecordingState().getAsBoolean();
        if (gif) {
            recGifBtn.setGraphic(ToolIcons.svgColored(ToolIcons.RECORD_GIF, ICON, ToolIcons.ACTIVE_RED));
            recGifBtn.getStyleClass().remove("tool-btn-active");
            recGifBtn.getStyleClass().add("tool-btn-active");
            recGifBtn.setTooltip(new Tooltip("🎞 正在录制 GIF（点击停止并保存 · ⇧⌘G）"));
        } else {
            recGifBtn.setGraphic(ToolIcons.svg(ToolIcons.RECORD_GIF, ICON));
            recGifBtn.getStyleClass().remove("tool-btn-active");
            recGifBtn.setTooltip(new Tooltip("录制 GIF 动图 (⇧⌘G)"));
        }
    }

    /** 刷新工具栏上耳机按钮的激活样式与提示。 */
    public void refreshAudioState() {
        boolean active = actions.audioState().getAsBoolean();
        if (active) {
            audioBtn.setGraphic(ToolIcons.svgColored(ToolIcons.HEADSET, ICON, ToolIcons.ACTIVE_GREEN));
            audioBtn.getStyleClass().remove("tool-btn-active");
            audioBtn.getStyleClass().add("tool-btn-active");
            audioBtn.setTooltip(new Tooltip("电脑听声同步：已开启（点击关闭）"));
        } else {
            audioBtn.setGraphic(ToolIcons.svg(ToolIcons.HEADSET_OFF, ICON));
            audioBtn.getStyleClass().remove("tool-btn-active");
            audioBtn.setTooltip(new Tooltip("电脑听声同步：已关闭（点击开启）"));
        }
    }

    /** 菜单项列表（与下拉菜单、场景加速器共用同一定义）；每次打开菜单时重建，勾选态实时反映。 */
    public List<MenuEntry> menuEntries() {
        boolean top = actions.topState().getAsBoolean();
        boolean audioOn = actions.audioState().getAsBoolean();
        boolean displayOff = actions.displayPowerOffState().getAsBoolean();
        boolean canDisplayOff = actions.supportsDisplayPower().getAsBoolean();
        List<MenuEntry> entries = new ArrayList<>();
        entries.add(new MenuEntry("显示主界面",
                ToolIcons.svg(ToolIcons.DEVICES, MENU_ICON),
                sc(KeyCode.DIGIT0), null, actions.onShowMainWindow(), false));
        entries.add(new MenuEntry("无线文件管理",
                ToolIcons.svgColored(ToolIcons.FOLDER_HAP, MENU_ICON, ToolIcons.ACTIVE_BLUE),
                sc(KeyCode.E), null, actions.onOpenFiles(), false));
        entries.add(new MenuEntry("电脑听声同步",
                audioOn ? ToolIcons.svgColored(ToolIcons.HEADSET, MENU_ICON, ToolIcons.ACTIVE_GREEN)
                        : ToolIcons.svg(ToolIcons.HEADSET_OFF, MENU_ICON),
                sc(KeyCode.M), null, actions.onToggleAudio(), audioOn));
        entries.add(new MenuEntry("播放 / 暂停",
                ToolIcons.svg(ToolIcons.PLAY_PAUSE, MENU_ICON),
                sc(KeyCode.P), null, actions.onMediaPlayPause(), false));
        entries.add(new MenuEntry("上一首",
                ToolIcons.svg(ToolIcons.SKIP_PREV, MENU_ICON),
                sc(KeyCode.OPEN_BRACKET), null, actions.onMediaPrevious(), false));
        entries.add(new MenuEntry("下一首",
                ToolIcons.svg(ToolIcons.SKIP_NEXT, MENU_ICON),
                sc(KeyCode.CLOSE_BRACKET), null, actions.onMediaNext(), false));
        if (canDisplayOff) {
            entries.add(new MenuEntry("息屏操控（省电）",
                    displayOff ? ToolIcons.svgColored(ToolIcons.DISPLAY_OFF, MENU_ICON, ToolIcons.ACTIVE_BLUE)
                            : ToolIcons.svg(ToolIcons.DISPLAY_OFF, MENU_ICON),
                    sc(KeyCode.L), null, actions.onToggleDisplayPower(), displayOff));
        } else {
            entries.add(new MenuEntry("配置鸿蒙伴侣 (.hap)…",
                    ToolIcons.svg(ToolIcons.FOLDER_HAP, MENU_ICON),
                    null, null, actions.onConfigAudioHap(), false));
        }
        entries.add(new MenuEntry("窗口置顶", ToolIcons.svg(ToolIcons.PIN, MENU_ICON),
                sc(KeyCode.T), null, actions.onToggleTop(), top));
        entries.add(new MenuEntry("截图", ToolIcons.svg(ToolIcons.CAMERA, MENU_ICON, true),
                sc(KeyCode.S, KeyCombination.SHIFT_DOWN), null, actions.onScreenshot(), false));
        entries.add(new MenuEntry(actions.mp4RecordingState().getAsBoolean() ? "停止录制 MP4" : "录制高清 MP4（含声音）",
                actions.mp4RecordingState().getAsBoolean()
                        ? ToolIcons.svgColored(ToolIcons.RECORD_VIDEO, MENU_ICON, ToolIcons.ACTIVE_RED)
                        : ToolIcons.svg(ToolIcons.RECORD_VIDEO, MENU_ICON),
                sc(KeyCode.R, KeyCombination.SHIFT_DOWN), null, actions.onToggleRecordMp4(),
                actions.mp4RecordingState().getAsBoolean()));
        entries.add(new MenuEntry(actions.gifRecordingState().getAsBoolean() ? "停止录制 GIF" : "录制 GIF 动图",
                actions.gifRecordingState().getAsBoolean()
                        ? ToolIcons.svgColored(ToolIcons.RECORD_GIF, MENU_ICON, ToolIcons.ACTIVE_RED)
                        : ToolIcons.svg(ToolIcons.RECORD_GIF, MENU_ICON),
                sc(KeyCode.G, KeyCombination.SHIFT_DOWN), null, actions.onToggleRecordGif(),
                actions.gifRecordingState().getAsBoolean()));
        entries.add(new MenuEntry("旋转", ToolIcons.svg(ToolIcons.ROTATE, MENU_ICON),
                sc(KeyCode.R), null, actions.onRotate(), false));
        entries.add(new MenuEntry("音量加", ToolIcons.svg(ToolIcons.VOL_UP, MENU_ICON),
                sc(KeyCode.EQUALS, KeyCombination.SHIFT_DOWN), null, actions.onVolumeUp(), false));
        entries.add(new MenuEntry("音量减", ToolIcons.svg(ToolIcons.VOL_DOWN, MENU_ICON),
                sc(KeyCode.MINUS), null, actions.onVolumeDown(), false));
        entries.add(new MenuEntry("手机一键静音 (0)", ToolIcons.svg(ToolIcons.VOL_MUTE, MENU_ICON),
                sc(KeyCode.M, KeyCombination.SHIFT_DOWN), null, actions.onPhoneMute(),
                actions.phoneMutedState().getAsBoolean()));
        entries.add(new MenuEntry("返回", ToolIcons.navBack(MENU_ICON),
                sc(KeyCode.BACK_SPACE), null, actions.onBack(), false));
        entries.add(new MenuEntry("主页", ToolIcons.navHome(MENU_ICON),
                sc(KeyCode.H, KeyCombination.SHIFT_DOWN), null, actions.onHome(), false));
        entries.add(new MenuEntry("最近任务", ToolIcons.navRecent(MENU_ICON),
                sc(KeyCode.O, KeyCombination.SHIFT_DOWN), null, actions.onRecent(), false));
        entries.add(new MenuEntry("粘贴到输入框", ToolIcons.svg(ToolIcons.PASTE, MENU_ICON),
                sc(KeyCode.V), null, actions.onPaste(), false));
        entries.add(new MenuEntry("输入文本…", ToolIcons.svg(ToolIcons.KEYBOARD, MENU_ICON),
                sc(KeyCode.I), null, actions.onTextInput(), false));
        entries.add(new MenuEntry("电源", ToolIcons.svg(ToolIcons.POWER, MENU_ICON),
                null, null, actions.onPower(), false));
        entries.add(new MenuEntry("关于 UniLink", ToolIcons.svg(ToolIcons.INFO, MENU_ICON),
                null, null, actions.onAbout(), false));
        return entries.stream()
                .map(e -> new MenuEntry(e.label(), e.icon(), e.shortcut(),
                        e.shortcut() != null ? displayText((KeyCodeCombination) e.shortcut()) : null,
                        e.action(), e.checked()))
                .toList();
    }

    private void showMenu(Button anchor) {
        if (menu.isShowing()) {
            menu.hide();
            return;
        }
        menu.getContent().setAll(buildMenuContent());
        menu.setAutoHide(true);
        var pos = anchor.localToScreen(anchor.getLayoutBounds().getMaxX() + 6, 0);
        menu.show(anchor.getScene().getWindow(), pos.getX(), pos.getY());
        menu.getScene().getStylesheets().setAll(anchor.getScene().getStylesheets());
    }

    VBox buildMenuContent() {
        VBox box = new VBox();
        box.getStyleClass().add("menu-panel");
        List<MenuEntry> entries = menuEntries();
        for (int i = 0; i < entries.size(); i++) {
            if (i == 2 || i == 7 || i == entries.size() - 1) {
                Separator sep = new Separator();
                sep.getStyleClass().add("menu-sep");
                VBox.setMargin(sep, new Insets(6, 10, 6, 10));
                box.getChildren().add(sep);
            }
            box.getChildren().add(menuRow(entries.get(i)));
        }
        return box;
    }

    private HBox menuRow(MenuEntry entry) {
        var label = new javafx.scene.control.Label(entry.label());
        label.getStyleClass().add("menu-label");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox row = new HBox(iconCell(entry.icon()), label, spacer);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setSpacing(10);
        row.getStyleClass().add("menu-row");
        if (entry.checked()) {
            var check = new javafx.scene.control.Label("✓");
            check.getStyleClass().add("menu-check");
            row.getChildren().add(check);
        }
        if (entry.shortcutText() != null) {
            var sc = new javafx.scene.control.Label(entry.shortcutText());
            sc.getStyleClass().add("menu-shortcut");
            row.getChildren().add(sc);
        }
        row.setOnMouseClicked(e -> {
            menu.hide();
            entry.action().run();
        });
        return row;
    }

    private static javafx.scene.layout.StackPane iconCell(javafx.scene.Node icon) {
        var cell = new javafx.scene.layout.StackPane(icon);
        cell.setMinWidth(MENU_ICON_CELL);
        cell.setPrefWidth(MENU_ICON_CELL);
        cell.setMaxWidth(MENU_ICON_CELL);
        return cell;
    }

    private static Button iconButton(Group icon, String tooltip) {
        Button b = new Button();
        b.setGraphic(icon);
        b.getStyleClass().add("tool-btn");
        b.setTooltip(new Tooltip(tooltip));
        b.setMinSize(32, 32);
        b.setPrefSize(32, 32);
        return b;
    }

    private static Separator hSep() {
        Separator sep = new Separator();
        sep.setPrefWidth(22);
        sep.getStyleClass().add("tool-sep");
        VBox.setMargin(sep, new Insets(2, 0, 2, 0));
        return sep;
    }

    private static KeyCombination sc(KeyCode code, KeyCombination.Modifier... mods) {
        KeyCombination.Modifier[] all = new KeyCombination.Modifier[mods.length + 1];
        all[0] = KeyCombination.SHORTCUT_DOWN;
        System.arraycopy(mods, 0, all, 1, mods.length);
        return new KeyCodeCombination(code, all);
    }

    static String displayText(KeyCodeCombination kc) {
        boolean mac = Platform.isMac();
        StringBuilder sb = new StringBuilder();
        if (mac) {
            if (kc.getShift() == KeyCombination.ModifierValue.DOWN) sb.append('⇧');
            if (kc.getShortcut() == KeyCombination.ModifierValue.DOWN) sb.append('⌘');
            if (kc.getAlt() == KeyCombination.ModifierValue.DOWN) sb.append('⌥');
        } else {
            if (kc.getShortcut() == KeyCombination.ModifierValue.DOWN) sb.append("Ctrl+");
            if (kc.getShift() == KeyCombination.ModifierValue.DOWN) sb.append("Shift+");
            if (kc.getAlt() == KeyCombination.ModifierValue.DOWN) sb.append("Alt+");
        }
        sb.append(switch (kc.getCode()) {
            case BACK_SPACE -> mac ? "⌫" : "Backspace";
            case EQUALS -> "=";
            case MINUS -> "-";
            case OPEN_BRACKET -> "[";
            case CLOSE_BRACKET -> "]";
            case DIGIT0 -> "0";
            default -> kc.getCode().getName();
        });
        return sb.toString();
    }

    public boolean isMenuShowing() {
        return menu.isShowing();
    }
}
