package com.hnscrcpy.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 用户配置持久化：~/.hnscrcpy/config.properties。
 */
public final class AppConfig {

    public static final String DEFAULT_AUDIO_BUNDLE = "com.harmonyremote.audiocapture";

    private static final Logger log = LoggerFactory.getLogger(AppConfig.class);

    private final Path file;
    private String lastSerial = "";
    private String lastWirelessAddr = "";
    private String lastAndroidWirelessAddr = "";
    private int bitRateMbps = 30;
    private int fps = 60;
    private boolean noControl;
    private boolean audioEnabled = true;
    private boolean autoReconnect = true;
    private boolean notificationSync = true;
    private boolean autoCopyOtp = true;
    private boolean desktopNotifyPopup = true;
    private boolean autoClipboardSync = true;
    private String audioBundleName = DEFAULT_AUDIO_BUNDLE;
    private String audioHapPath = "";
    private int restoreVolume = 5;
    private int macAudioGainPercent = 100;
    private boolean darkMode = false;

    private AppConfig(Path file) {
        this.file = file;
    }

    public static AppConfig load() {
        return load(Platform.userHomeDir().resolve("config.properties"));
    }

    /** 路径可注入，便于测试。 */
    public static AppConfig load(Path file) {
        AppConfig cfg = new AppConfig(file);
        if (!Files.isRegularFile(file)) {
            return cfg;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
            cfg.lastSerial = p.getProperty("lastSerial", "");
            cfg.lastWirelessAddr = p.getProperty("lastWirelessAddr", "");
            cfg.lastAndroidWirelessAddr = p.getProperty("lastAndroidWirelessAddr", "");
            cfg.bitRateMbps = parseInt(p.getProperty("bitRateMbps"), 30);
            cfg.fps = parseInt(p.getProperty("fps"), 60);
            cfg.noControl = Boolean.parseBoolean(p.getProperty("noControl", "false"));
            cfg.audioEnabled = Boolean.parseBoolean(p.getProperty("audioEnabled", "true"));
            cfg.autoReconnect = Boolean.parseBoolean(p.getProperty("autoReconnect", "true"));
            cfg.notificationSync = Boolean.parseBoolean(p.getProperty("notificationSync", "true"));
            cfg.autoCopyOtp = Boolean.parseBoolean(p.getProperty("autoCopyOtp", "true"));
            cfg.desktopNotifyPopup = Boolean.parseBoolean(p.getProperty("desktopNotifyPopup", "true"));
            cfg.autoClipboardSync = Boolean.parseBoolean(p.getProperty("autoClipboardSync", "true"));
            cfg.audioBundleName = p.getProperty("audioBundleName", DEFAULT_AUDIO_BUNDLE).trim();
            if (cfg.audioBundleName.isEmpty()) {
                cfg.audioBundleName = DEFAULT_AUDIO_BUNDLE;
            }
            cfg.audioHapPath = p.getProperty("audioHapPath", "").trim();
            cfg.restoreVolume = clamp(parseInt(p.getProperty("restoreVolume"), 5), 0, 15);
            cfg.macAudioGainPercent = clamp(parseInt(p.getProperty("macAudioGainPercent"), 100), 0, 200);
            cfg.darkMode = Boolean.parseBoolean(p.getProperty("darkMode", "false"));
        } catch (IOException e) {
            log.warn("load config failed, using defaults: {}", e.toString());
        }
        return cfg;
    }

    private static int parseInt(String v, int fallback) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    public void save() {
        Properties p = new Properties();
        p.setProperty("lastSerial", lastSerial);
        p.setProperty("lastWirelessAddr", lastWirelessAddr);
        p.setProperty("lastAndroidWirelessAddr", lastAndroidWirelessAddr);
        p.setProperty("bitRateMbps", String.valueOf(bitRateMbps));
        p.setProperty("fps", String.valueOf(fps));
        p.setProperty("noControl", String.valueOf(noControl));
        p.setProperty("audioEnabled", String.valueOf(audioEnabled));
        p.setProperty("autoReconnect", String.valueOf(autoReconnect));
        p.setProperty("notificationSync", String.valueOf(notificationSync));
        p.setProperty("autoCopyOtp", String.valueOf(autoCopyOtp));
        p.setProperty("desktopNotifyPopup", String.valueOf(desktopNotifyPopup));
        p.setProperty("autoClipboardSync", String.valueOf(autoClipboardSync));
        p.setProperty("audioBundleName", audioBundleName);
        p.setProperty("audioHapPath", audioHapPath);
        p.setProperty("restoreVolume", String.valueOf(restoreVolume));
        p.setProperty("macAudioGainPercent", String.valueOf(macAudioGainPercent));
        p.setProperty("darkMode", String.valueOf(darkMode));
        try {
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file)) {
                p.store(out, "hnscrcpy config");
            }
        } catch (IOException e) {
            log.warn("save config failed: {}", e.toString());
        }
    }

    public String lastSerial() {
        return lastSerial;
    }

    public void setLastSerial(String sn) {
        this.lastSerial = sn == null ? "" : sn;
    }

    public String lastWirelessAddr() {
        return lastWirelessAddr;
    }

    public void setLastWirelessAddr(String addr) {
        this.lastWirelessAddr = addr == null ? "" : addr;
    }

    public String lastAndroidWirelessAddr() {
        return lastAndroidWirelessAddr;
    }

    public void setLastAndroidWirelessAddr(String addr) {
        this.lastAndroidWirelessAddr = addr == null ? "" : addr;
    }

    public int bitRateMbps() {
        return bitRateMbps;
    }

    public void setBitRateMbps(int v) {
        this.bitRateMbps = v;
    }

    public int fps() {
        return fps;
    }

    public void setFps(int v) {
        this.fps = v;
    }

    public boolean noControl() {
        return noControl;
    }

    public void setNoControl(boolean v) {
        this.noControl = v;
    }

    public boolean audioEnabled() {
        return audioEnabled;
    }

    public void setAudioEnabled(boolean enabled) {
        this.audioEnabled = enabled;
    }

    public boolean autoReconnect() {
        return autoReconnect;
    }

    public void setAutoReconnect(boolean autoReconnect) {
        this.autoReconnect = autoReconnect;
    }

    public boolean notificationSync() {
        return notificationSync;
    }

    public void setNotificationSync(boolean v) {
        this.notificationSync = v;
    }

    public boolean autoCopyOtp() {
        return autoCopyOtp;
    }

    public void setAutoCopyOtp(boolean v) {
        this.autoCopyOtp = v;
    }

    public boolean desktopNotifyPopup() {
        return desktopNotifyPopup;
    }

    public void setDesktopNotifyPopup(boolean v) {
        this.desktopNotifyPopup = v;
    }

    public boolean autoClipboardSync() {
        return autoClipboardSync;
    }

    public void setAutoClipboardSync(boolean v) {
        this.autoClipboardSync = v;
    }

    public String audioBundleName() {
        return audioBundleName;
    }

    public void setAudioBundleName(String bundleName) {
        this.audioBundleName = (bundleName == null || bundleName.isBlank())
                ? DEFAULT_AUDIO_BUNDLE : bundleName.trim();
    }

    public String audioHapPath() {
        return audioHapPath;
    }

    public void setAudioHapPath(String path) {
        this.audioHapPath = path == null ? "" : path.trim();
    }

    public int restoreVolume() {
        return restoreVolume;
    }

    public void setRestoreVolume(int v) {
        this.restoreVolume = clamp(v, 0, 15);
    }

    public int macAudioGainPercent() {
        return macAudioGainPercent;
    }

    public void setMacAudioGainPercent(int v) {
        this.macAudioGainPercent = clamp(v, 0, 200);
    }

    public boolean darkMode() {
        return darkMode;
    }

    public void setDarkMode(boolean darkMode) {
        this.darkMode = darkMode;
    }
}
