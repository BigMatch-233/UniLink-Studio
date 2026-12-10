package com.hnscrcpy.sync;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/**
 * 双向剪贴板同步服务：
 * <ul>
 *   <li>定时监听 Mac 剪贴板变更（FX 线程安全，零并发风险），自动记录历史并静默同步到已投屏的 Android 手机；</li>
 *   <li>接收手机端同步来的剪贴板文本或自动提取的短信验证码，带回声抑制避免循环反弹。</li>
 * </ul>
 */
public final class ClipboardSyncService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    public record ClipboardItem(String text, String source, String timeStr) { }

    private final Consumer<ClipboardItem> onHistoryAdded;
    private final Consumer<String> onPushMacToDevices;
    private final Timeline watcher;

    private volatile boolean autoPushToAndroid = true;
    private String lastObservedMacText = "";

    public ClipboardSyncService(Consumer<ClipboardItem> onHistoryAdded,
                                Consumer<String> onPushMacToDevices) {
        this.onHistoryAdded = onHistoryAdded != null ? onHistoryAdded : item -> { };
        this.onPushMacToDevices = onPushMacToDevices != null ? onPushMacToDevices : s -> { };
        this.watcher = new Timeline(new KeyFrame(Duration.seconds(1), e -> pollMacClipboard()));
        this.watcher.setCycleCount(Timeline.INDEFINITE);
    }

    public void start() {
        Platform.runLater(() -> {
            lastObservedMacText = safeReadMacClipboard();
            watcher.play();
        });
    }

    public void stop() {
        Platform.runLater(watcher::stop);
    }

    public void setAutoPushToAndroid(boolean enabled) {
        this.autoPushToAndroid = enabled;
    }

    public boolean isAutoPushToAndroid() {
        return autoPushToAndroid;
    }

    /** 写入 Mac 系统剪贴板（用于短信验证码自动复制 / 点击历史条目复制），抑制下一次轮询回声。 */
    public void writeToMacClipboard(String text, String sourceLabel, boolean recordHistory) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Runnable task = () -> {
            lastObservedMacText = text;
            try {
                Clipboard cb = Clipboard.getSystemClipboard();
                if (cb != null) {
                    ClipboardContent cc = new ClipboardContent();
                    cc.putString(text);
                    cb.setContent(cc);
                }
            } catch (Exception ignored) {
            }
            if (recordHistory) {
                onHistoryAdded.accept(new ClipboardItem(text, sourceLabel, LocalTime.now().format(TIME_FMT)));
            }
        };
        if (Platform.isFxApplicationThread()) {
            task.run();
        } else {
            Platform.runLater(task);
        }
    }

    /** 收到来自手机同步的剪贴板文本（避免回传给手机造成死循环）。 */
    public void onDeviceClipboardReceived(String deviceLabel, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Platform.runLater(() -> {
            if (text.equals(lastObservedMacText)) {
                return;
            }
            lastObservedMacText = text;
            onHistoryAdded.accept(new ClipboardItem(text, deviceLabel, LocalTime.now().format(TIME_FMT)));
        });
    }

    private void pollMacClipboard() {
        String current = safeReadMacClipboard();
        if (current.isEmpty() || current.equals(lastObservedMacText)) {
            return;
        }
        lastObservedMacText = current;
        onHistoryAdded.accept(new ClipboardItem(current, "Mac", LocalTime.now().format(TIME_FMT)));
        if (autoPushToAndroid) {
            onPushMacToDevices.accept(current);
        }
    }

    private static String safeReadMacClipboard() {
        try {
            Clipboard cb = Clipboard.getSystemClipboard();
            String s = cb == null ? null : cb.getString();
            return s == null ? "" : s;
        } catch (Exception e) {
            return "";
        }
    }
}
