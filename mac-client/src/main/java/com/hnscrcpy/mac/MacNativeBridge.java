package com.hnscrcpy.mac;

import com.hnscrcpy.util.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * macOS 原生能力桥接（AppKit + MediaPlayer + AVFoundation）：
 * <ul>
 *   <li>动态隐藏/恢复底部程序坞（Dock）图标，同时保持 JavaFX 投屏窗口置前与输入法焦点</li>
 *   <li>屏幕右上角状态栏（菜单栏）小图标与快捷菜单</li>
 *   <li>接管系统媒体中心（Now Playing / 控制中心 / 键盘 F7·F8·F9·Fn+媒体键 / AirPods）控制手机播放暂停与切歌</li>
 * </ul>
 */
public final class MacNativeBridge {

    private static final Logger log = LoggerFactory.getLogger(MacNativeBridge.class);

    public static final int ACTION_MEDIA_TOGGLE_PLAY_PAUSE = 1;
    public static final int ACTION_MEDIA_PLAY              = 2;
    public static final int ACTION_MEDIA_PAUSE             = 3;
    public static final int ACTION_MEDIA_NEXT              = 4;
    public static final int ACTION_MEDIA_PREVIOUS          = 5;
    public static final int ACTION_SHOW_MAIN_WINDOW        = 10;
    public static final int ACTION_QUIT_APP                = 11;
    public static final int ACTION_RESTORE_MIRROR_FOCUS    = 12;

    private static final String RESOURCE_PATH = "/native/macos/libharmony_mac.dylib";
    private static final AtomicBoolean LOADED = new AtomicBoolean(false);
    private static final AtomicBoolean LOAD_ATTEMPTED = new AtomicBoolean(false);
    private static final ExecutorService CALLBACK_DISPATCHER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mac-native-dispatch");
        t.setDaemon(true);
        return t;
    });

    public interface Listener {
        void onMediaAction(int actionCode);
        void onShowMainWindow();
        void onQuitApp();
        void onRestoreMirrorFocus();
    }

    private static volatile Listener listener;

    private MacNativeBridge() {
    }

    public static boolean init(Listener actionListener) {
        listener = actionListener;
        if (!Platform.isMac()) {
            return false;
        }
        if (LOADED.get()) {
            return true;
        }
        if (!LOAD_ATTEMPTED.compareAndSet(false, true)) {
            return LOADED.get();
        }
        try {
            Path dylib = extractDylib();
            if (dylib == null) {
                return false;
            }
            System.load(dylib.toAbsolutePath().toString());
            nativeInit();
            LOADED.set(true);
            log.info("loaded macOS native bridge: {}", dylib);
            return true;
        } catch (IOException | UnsatisfiedLinkError e) {
            log.warn("failed to load macOS native bridge: {}", e.toString());
            return false;
        }
    }

    private static Path extractDylib() throws IOException {
        Path targetDir = Platform.userHomeDir().resolve("tools").resolve("native");
        try {
            Files.createDirectories(targetDir);
        } catch (IOException e) {
            targetDir = Path.of(System.getProperty("java.io.tmpdir"), "harmonyremote-native");
            Files.createDirectories(targetDir);
        }
        Path dylib = targetDir.resolve("libharmony_mac.dylib");
        try (InputStream in = MacNativeBridge.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                log.warn("mac native bridge resource missing: {}", RESOURCE_PATH);
                return null;
            }
            Path tmp = Files.createTempFile(targetDir, "libharmony_mac-", ".tmp");
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(tmp, dylib, StandardCopyOption.REPLACE_EXISTING);
        }
        return dylib;
    }

    public static boolean isAvailable() {
        return LOADED.get();
    }

    public static void setDockIconVisible(boolean visible) {
        if (LOADED.get()) {
            nativeSetDockIconVisible(visible);
        }
    }

    public static void setStatusItemVisible(boolean visible) {
        if (LOADED.get()) {
            nativeSetStatusItemVisible(visible);
        }
    }

    public static void updateNowPlaying(String title, String subtitle, boolean playing) {
        if (LOADED.get()) {
            nativeUpdateNowPlaying(title, subtitle, playing);
        }
    }

    public static void deactivateNowPlaying() {
        if (LOADED.get()) {
            nativeDeactivateNowPlaying();
        }
    }

    public static void shutdown() {
        listener = null;
        if (LOADED.get()) {
            nativeShutdown();
        }
    }

    /** JNI 回调入口（由 Cocoa 主线程调用，立即异步分发绝不阻塞 Cocoa 事件循环）。 */
    @SuppressWarnings("unused")
    private static void onNativeAction(int actionCode) {
        Listener l = listener;
        if (l == null) {
            return;
        }
        CALLBACK_DISPATCHER.execute(() -> {
            try {
                switch (actionCode) {
                    case ACTION_MEDIA_TOGGLE_PLAY_PAUSE,
                         ACTION_MEDIA_PLAY,
                         ACTION_MEDIA_PAUSE,
                         ACTION_MEDIA_NEXT,
                         ACTION_MEDIA_PREVIOUS -> l.onMediaAction(actionCode);
                    case ACTION_SHOW_MAIN_WINDOW -> l.onShowMainWindow();
                    case ACTION_QUIT_APP -> l.onQuitApp();
                    case ACTION_RESTORE_MIRROR_FOCUS -> l.onRestoreMirrorFocus();
                    default -> log.debug("unknown native action code: {}", actionCode);
                }
            } catch (RuntimeException e) {
                log.warn("native action {} handler failed: {}", actionCode, e.toString());
            }
        });
    }

    private static native void nativeInit();
    private static native void nativeSetDockIconVisible(boolean visible);
    private static native void nativeSetStatusItemVisible(boolean visible);
    private static native void nativeUpdateNowPlaying(String title, String subtitle, boolean playing);
    private static native void nativeDeactivateNowPlaying();
    private static native void nativeShutdown();
}
