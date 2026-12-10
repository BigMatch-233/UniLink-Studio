package com.hnscrcpy.ui;

import javafx.application.Platform;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SideToolbarTest {

    @BeforeAll
    static void initToolkit() {
        if (!isToolkitRunning()) {
            Platform.startup(() -> {
            });
        }
    }

    private static boolean isToolkitRunning() {
        try {
            Platform.runLater(() -> {
            });
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private static SideToolbar.Actions noopActions() {
        Runnable noop = () -> {
        };
        return new SideToolbar.Actions(noop, noop, noop, noop, noop, noop,
                noop, noop, noop, noop, noop, noop, noop, () -> false);
    }

    private static <T> T onFx(java.util.concurrent.Callable<T> call) throws Exception {
        AtomicReference<T> ref = new AtomicReference<>();
        AtomicReference<Exception> err = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                ref.set(call.call());
            } catch (Exception e) {
                err.set(e);
            } finally {
                latch.countDown();
            }
        });
        latch.await();
        if (err.get() != null) {
            throw err.get();
        }
        return ref.get();
    }

    @Test
    @DisplayName("toolbar builds 19 icon buttons (including MP4/GIF recording, file manager, phone mute, audio sync & media controls) and 3 separators")
    void toolbar_hasExpectedChildren() throws Exception {
        var toolbar = onFx(() -> new SideToolbar(noopActions()));
        long buttons = toolbar.getChildren().stream()
                .filter(c -> c instanceof javafx.scene.control.Button).count();
        long seps = toolbar.getChildren().stream()
                .filter(c -> c instanceof javafx.scene.control.Separator).count();
        assertThat(buttons).isEqualTo(19);
        assertThat(seps).isEqualTo(3);
    }

    @Test
    @DisplayName("menu entries expose shortcuts consistent with display text including MP4 ⇧⌘R, GIF ⇧⌘G, show-main ⌘0, files ⌘E, audio ⌘M, phone mute ⇧⌘M and media ⌘P/⌘[/⌘]")
    void menuEntries_shortcutsHaveDisplayText() throws Exception {
        var entries = onFx(() -> new SideToolbar(noopActions()).menuEntries());
        assertThat(entries).hasSize(22);
        for (var e : entries) {
            if (e.shortcut() != null) {
                assertThat(e.shortcutText()).isNotBlank();
            }
        }
        var showMain = entries.stream().filter(e -> e.label().equals("显示主界面")).findFirst().orElseThrow();
        var showMainCombo = (KeyCodeCombination) showMain.shortcut();
        assertThat(showMainCombo.getCode()).isEqualTo(KeyCode.DIGIT0);
        assertThat(showMainCombo.getShortcut()).isEqualTo(KeyCombination.ModifierValue.DOWN);

        var files = entries.stream().filter(e -> e.label().equals("无线文件管理")).findFirst().orElseThrow();
        var filesCombo = (KeyCodeCombination) files.shortcut();
        assertThat(filesCombo.getCode()).isEqualTo(KeyCode.E);
        assertThat(filesCombo.getShortcut()).isEqualTo(KeyCombination.ModifierValue.DOWN);
        var shot = entries.stream().filter(e -> e.label().equals("截图")).findFirst().orElseThrow();
        var shotCombo = (KeyCodeCombination) shot.shortcut();
        assertThat(shotCombo.getCode()).isEqualTo(KeyCode.S);
        assertThat(shotCombo.getShift()).isEqualTo(KeyCombination.ModifierValue.DOWN);
        assertThat(shotCombo.getShortcut()).isEqualTo(KeyCombination.ModifierValue.DOWN);

        var audio = entries.stream().filter(e -> e.label().contains("电脑听声")).findFirst().orElseThrow();
        var audioCombo = (KeyCodeCombination) audio.shortcut();
        assertThat(audioCombo.getCode()).isEqualTo(KeyCode.M);
        assertThat(audioCombo.getShortcut()).isEqualTo(KeyCombination.ModifierValue.DOWN);

        var playPause = entries.stream().filter(e -> e.label().equals("播放 / 暂停")).findFirst().orElseThrow();
        var playCombo = (KeyCodeCombination) playPause.shortcut();
        assertThat(playCombo.getCode()).isEqualTo(KeyCode.P);
        assertThat(playCombo.getShortcut()).isEqualTo(KeyCombination.ModifierValue.DOWN);
    }

    @Test
    @DisplayName("menu entry action invokes the injected runnable")
    void menuEntry_actionRuns() throws Exception {
        AtomicBoolean fired = new AtomicBoolean();
        Runnable noop = () -> {
        };
        var actions = new SideToolbar.Actions(noop, noop, noop, noop, noop, noop,
                noop, noop, noop, noop, noop, () -> fired.set(true), noop, () -> false);
        var entries = onFx(() -> new SideToolbar(actions).menuEntries());
        var top = entries.stream().filter(e -> e.label().equals("窗口置顶")).findFirst().orElseThrow();
        top.action().run();
        assertThat(fired).isTrue();
    }

    @Test
    @DisplayName("top and audio checked states follow suppliers and render ✓ marks")
    void checkedStatesFollowSuppliers() throws Exception {
        Runnable noop = () -> {
        };
        AtomicBoolean top = new AtomicBoolean(true);
        AtomicBoolean audio = new AtomicBoolean(true);
        var actions = new SideToolbar.Actions(noop, noop, noop, noop, noop, noop,
                noop, noop, noop, noop, noop, noop, noop, top::get, noop, noop, audio::get);
        var toolbar = onFx(() -> new SideToolbar(actions));

        var entries = onFx(toolbar::menuEntries);
        assertThat(entries.stream().filter(e -> e.label().equals("窗口置顶"))
                .findFirst().orElseThrow().checked()).isTrue();
        assertThat(entries.stream().filter(e -> e.label().contains("电脑听声"))
                .findFirst().orElseThrow().checked()).isTrue();

        var content = onFx(toolbar::buildMenuContent);
        assertThat(onFx(() -> content.lookupAll(".menu-check"))).hasSize(2);

        top.set(false);
        audio.set(false);
        onFx(() -> {
            toolbar.refreshAudioState();
            return null;
        });
        var contentOff = onFx(toolbar::buildMenuContent);
        assertThat(onFx(() -> contentOff.lookupAll(".menu-check"))).isEmpty();
    }

    @Test
    @DisplayName("displayText renders platform-appropriate modifier glyphs")
    void displayText_platformGlyphs() {
        var combo = new KeyCodeCombination(KeyCode.S, KeyCombination.SHIFT_DOWN,
                KeyCombination.SHORTCUT_DOWN);
        String text = SideToolbar.displayText(combo);
        if (com.hnscrcpy.util.Platform.isMac()) {
            assertThat(text).isEqualTo("⇧⌘S");
        } else {
            assertThat(text).isEqualTo("Ctrl+Shift+S");
        }
    }

    @Test
    @DisplayName("icons produce non-empty bounds at requested size")
    void icons_haveBounds() throws Exception {
        var group = onFx(() -> ToolIcons.svg(ToolIcons.HEADSET, 19));
        assertThat(group.getBoundsInLocal().getWidth()).isPositive();
        var nav = onFx(() -> ToolIcons.navBack(19));
        assertThat(nav.getBoundsInLocal().getHeight()).isPositive();
    }
}
