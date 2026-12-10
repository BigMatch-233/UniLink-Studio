package com.hnscrcpy.sync;

import com.hnscrcpy.util.Platform;
import com.hnscrcpy.win.WindowsTrayBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 跨平台桌面通知发送器：
 * macOS 使用原生 osascript 通知中心；Windows 通过系统托盘发送原生 Toast 通知（后台守护线程绝不阻塞 UI）。
 */
public final class MacNotifier {

    private static final Logger log = LoggerFactory.getLogger(MacNotifier.class);

    private MacNotifier() {
    }

    public static void notifyDesktop(String title, String subtitle, String message) {
        if (Platform.isWindows()) {
            WindowsTrayBridge.showNotification(title, subtitle, message);
            return;
        }
        if (!Platform.isMac()) {
            return;
        }
        String safeTitle = escapeAppleScript(title == null ? "UniLink" : title);
        String safeSub = escapeAppleScript(subtitle == null ? "" : subtitle);
        String safeMsg = escapeAppleScript(message == null ? "" : message);
        String script = "display notification \"" + safeMsg + "\" with title \"" + safeTitle + "\""
                + (safeSub.isEmpty() ? "" : (" subtitle \"" + safeSub + "\""));
        Thread t = new Thread(() -> {
            try {
                new ProcessBuilder("osascript", "-e", script).start();
            } catch (Exception e) {
                log.debug("macOS desktop notification failed: {}", e.toString());
            }
        }, "mac-desktop-notify");
        t.setDaemon(true);
        t.start();
    }

    static String escapeAppleScript(String raw) {
        if (raw == null) {
            return "";
        }
        String singleLine = raw.replace("\r", " ").replace("\n", " ").trim();
        if (singleLine.length() > 160) {
            singleLine = singleLine.substring(0, 160) + "…";
        }
        return singleLine.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
