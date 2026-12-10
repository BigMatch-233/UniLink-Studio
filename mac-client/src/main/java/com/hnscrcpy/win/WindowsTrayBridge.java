package com.hnscrcpy.win;

import com.hnscrcpy.util.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.AWTException;
import java.awt.EventQueue;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Windows 原生系统托盘与通知中心桥接（基于 JDK 内置 java.awt.SystemTray，零外部依赖）。
 * <ul>
 *     <li>在非 Windows 平台或无头环境下全部安全空操作，不影响 macOS/Linux 行为。</li>
 *     <li>支持关闭主窗口最小化到右下角托盘（保持投屏/音频/文件窗口运行）、双击/单击托盘图标呼出主窗口、右键菜单退出。</li>
 *     <li>支持通过 {@link TrayIcon#displayMessage} 发送 Windows 10/11 原生系统通知。</li>
 * </ul>
 */
public final class WindowsTrayBridge {

    private static final Logger log = LoggerFactory.getLogger(WindowsTrayBridge.class);

    private static volatile Runnable onShowMain;
    private static volatile Runnable onQuit;
    private static volatile TrayIcon trayIcon;
    private static final AtomicBoolean initialized = new AtomicBoolean(false);
    private static final AtomicBoolean backgroundHintShown = new AtomicBoolean(false);

    private WindowsTrayBridge() {
    }

    /** 初始化 Windows 系统托盘图标（仅在 Windows 非无头桌面下生效）。 */
    public static void init(Runnable onShowMainWindow, Runnable onQuitApp) {
        if (!Platform.isWindows()) {
            return;
        }
        onShowMain = onShowMainWindow;
        onQuit = onQuitApp;
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        try {
            if (!SystemTray.isSupported()) {
                log.info("Windows SystemTray not supported in current environment");
                return;
            }
            EventQueue.invokeLater(WindowsTrayBridge::installTrayIconOnEdt);
        } catch (Throwable t) {
            log.warn("init WindowsTrayBridge failed: {}", t.toString());
        }
    }

    private static void installTrayIconOnEdt() {
        if (trayIcon != null) {
            return;
        }
        try {
            Image iconImage = loadTrayImage();
            if (iconImage == null) {
                log.warn("Windows tray icon resource /icon.png missing");
                return;
            }
            PopupMenu menu = new PopupMenu();
            MenuItem showItem = new MenuItem("打开 UniLink 主窗口");
            showItem.addActionListener(e -> triggerShowMain());
            MenuItem quitItem = new MenuItem("退出 UniLink");
            quitItem.addActionListener(e -> triggerQuit());
            menu.add(showItem);
            menu.addSeparator();
            menu.add(quitItem);

            TrayIcon icon = new TrayIcon(iconImage, "UniLink Studio", menu);
            icon.setImageAutoSize(true);
            icon.addActionListener(e -> triggerShowMain());
            icon.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() >= 1) {
                        triggerShowMain();
                    }
                }
            });

            SystemTray.getSystemTray().add(icon);
            trayIcon = icon;
            log.info("Windows system tray icon installed");
        } catch (AWTException | RuntimeException e) {
            log.warn("install Windows tray icon failed: {}", e.toString());
        }
    }

    private static Image loadTrayImage() {
        try (InputStream in = WindowsTrayBridge.class.getResourceAsStream("/icon.png")) {
            if (in == null) {
                return null;
            }
            return ImageIO.read(in);
        } catch (Exception e) {
            log.warn("read tray icon image failed: {}", e.toString());
            return null;
        }
    }

    /** 主窗口最小化到后台时给出一次托盘提示。 */
    public static void onMainWindowHidden() {
        if (!Platform.isWindows()) {
            return;
        }
        if (backgroundHintShown.compareAndSet(false, true)) {
            showNotification("UniLink 已转入后台", "", "投屏/控制窗口保持运行，点击右下角托盘图标可随时呼出主窗口。");
        }
    }

    /** 发送 Windows 原生托盘气泡/通知中心消息。 */
    public static void showNotification(String title, String subtitle, String message) {
        if (!Platform.isWindows()) {
            return;
        }
        String safeTitle = normalizeLine(title == null || title.isBlank() ? "UniLink" : title, 64);
        String safeSub = normalizeLine(subtitle, 64);
        String safeMsg = normalizeLine(message, 180);
        String body = safeSub.isEmpty() ? safeMsg : (safeSub + "\n" + safeMsg);
        if (body.isBlank()) {
            body = safeTitle;
        }
        final String finalTitle = safeTitle;
        final String finalBody = body;
        try {
            EventQueue.invokeLater(() -> {
                TrayIcon icon = trayIcon;
                if (icon != null) {
                    icon.displayMessage(finalTitle, finalBody, TrayIcon.MessageType.INFO);
                }
            });
        } catch (Throwable t) {
            log.debug("Windows desktop notification failed: {}", t.toString());
        }
    }

    /** 应用退出时移除系统托盘图标，避免任务栏残留幽灵图标。 */
    public static void shutdown() {
        if (!Platform.isWindows()) {
            return;
        }
        TrayIcon icon = trayIcon;
        trayIcon = null;
        initialized.set(false);
        if (icon == null) {
            return;
        }
        try {
            EventQueue.invokeLater(() -> {
                try {
                    SystemTray.getSystemTray().remove(icon);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    static String normalizeLine(String raw, int maxLen) {
        if (raw == null) {
            return "";
        }
        String s = raw.replace("\r", " ").replace("\n", " ").trim();
        if (s.length() > maxLen) {
            return s.substring(0, maxLen) + "…";
        }
        return s;
    }

    private static void triggerShowMain() {
        Runnable r = onShowMain;
        if (r != null) {
            r.run();
        }
    }

    private static void triggerQuit() {
        Runnable r = onQuit;
        if (r != null) {
            r.run();
        }
    }
}
