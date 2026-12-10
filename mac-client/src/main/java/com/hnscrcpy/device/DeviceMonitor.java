package com.hnscrcpy.device;

import com.hnscrcpy.util.AppConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 双平台设备轮询监视器：每 2 秒同步探测鸿蒙 (HDC) 与安卓 (ADB) 设备，仅在列表变化时回调。
 * 支持两套无线调试「离开回来自动重连」（含动态随机端口自动扫描匹配）。
 */
public final class DeviceMonitor {

    private static final Logger log = LoggerFactory.getLogger(DeviceMonitor.class);
    private static final long POLL_INTERVAL_SEC = 2;

    public interface Listener {
        void onDevicesChanged(List<DeviceInfo> devices);
    }

    private final HdcClient hdc;
    private final AdbClient adb;
    private final Listener listener;
    private final AppConfig config;
    private final BiConsumer<DevicePlatform, String> onWirelessEndpointUpdated;
    private final Map<String, DeviceInfo> detailCache = new LinkedHashMap<>();
    private final long[] lastHarmonyScanAtMs = new long[1];
    private final long[] lastAndroidScanAtMs = new long[1];
    private ScheduledExecutorService scheduler;
    private List<String> lastKeys = List.of();
    private int harmonyIdleTick;
    private int androidIdleTick;
    private volatile boolean manualDisconnectPaused;

    public DeviceMonitor(HdcClient hdc, Listener listener) {
        this(hdc, null, listener, null, null);
    }

    public DeviceMonitor(HdcClient hdc, Listener listener, AppConfig config,
                         Consumer<String> onWirelessEndpointUpdated) {
        this(hdc, null, listener, config,
                onWirelessEndpointUpdated == null ? null : (p, addr) -> onWirelessEndpointUpdated.accept(addr));
    }

    public DeviceMonitor(HdcClient hdc, AdbClient adb, Listener listener, AppConfig config,
                         BiConsumer<DevicePlatform, String> onWirelessEndpointUpdated) {
        this.hdc = hdc;
        this.adb = adb;
        this.listener = listener;
        this.config = config;
        this.onWirelessEndpointUpdated = onWirelessEndpointUpdated != null
                ? onWirelessEndpointUpdated : (p, s) -> { };
    }

    /** 用户主动点「断开」时暂停后台自动拉回；再次点「连接」时解除。 */
    public void setManualDisconnectPaused(boolean paused) {
        this.manualDisconnectPaused = paused;
    }

    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "device-monitor");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::pollSafely, 0, POLL_INTERVAL_SEC, TimeUnit.SECONDS);
    }

    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    /** 立即触发一轮轮询（无线连接/断开后马上刷新列表，不等下个 2s 周期）。 */
    public synchronized void refreshNow() {
        if (scheduler != null) {
            scheduler.schedule(this::pollSafely, 0, TimeUnit.MILLISECONDS);
        }
    }

    private void pollSafely() {
        try {
            poll();
        } catch (Exception e) {
            log.warn("device poll failed: {}", e.toString());
        }
    }

    /** 一轮轮询；列表无变化时不回调。包可见便于测试。 */
    void poll() {
        List<String> harmonySerials = hdc != null ? hdc.listTargets() : List.of();
        if (harmonySerials.isEmpty() && shouldTryHarmonyAutoReconnect()) {
            harmonyIdleTick++;
            if (harmonyIdleTick >= 3) {
                harmonyIdleTick = 0;
                String lastAddr = config.lastWirelessAddr();
                var reconnected = LanScanner.tryReconnectWireless(lastAddr, hdc, lastHarmonyScanAtMs, null);
                if (reconnected.isPresent()) {
                    String newAddr = reconnected.get();
                    if (!newAddr.equals(lastAddr)) {
                        config.setLastWirelessAddr(newAddr);
                        config.save();
                        onWirelessEndpointUpdated.accept(DevicePlatform.HARMONY, newAddr);
                    }
                    harmonySerials = hdc.listTargets();
                }
            }
        } else {
            harmonyIdleTick = 0;
        }

        List<String> androidSerials = adb != null ? adb.listTargets() : List.of();
        if (androidSerials.isEmpty() && shouldTryAndroidAutoReconnect()) {
            androidIdleTick++;
            if (androidIdleTick >= 3) {
                androidIdleTick = 0;
                String lastAddr = config.lastAndroidWirelessAddr();
                var reconnected = LanScanner.tryReconnectAndroidWireless(
                        lastAddr, adb, lastAndroidScanAtMs, null);
                if (reconnected.isPresent()) {
                    String newAddr = reconnected.get();
                    if (!newAddr.equals(lastAddr)) {
                        config.setLastAndroidWirelessAddr(newAddr);
                        config.save();
                        onWirelessEndpointUpdated.accept(DevicePlatform.ANDROID, newAddr);
                    }
                    androidSerials = adb.listTargets();
                }
            }
        } else {
            androidIdleTick = 0;
        }

        List<String> keys = new ArrayList<>(harmonySerials.size() + androidSerials.size());
        for (String sn : harmonySerials) {
            keys.add("H:" + sn);
        }
        for (String sn : androidSerials) {
            keys.add("A:" + sn);
        }
        if (keys.equals(lastKeys)) {
            return;
        }

        for (String key : lastKeys) {
            if (!keys.contains(key)) {
                com.hnscrcpy.diag.DiagnosticRegistry.deviceOffline(key.substring(2));
            }
        }
        List<DeviceInfo> devices = new ArrayList<>(keys.size());
        for (String key : keys) {
            DeviceInfo info = describeCached(key);
            if (!lastKeys.contains(key)) {
                com.hnscrcpy.diag.DiagnosticRegistry.deviceOnline(info.serial(), info.model());
            }
            devices.add(info);
        }
        lastKeys = keys;
        listener.onDevicesChanged(devices);
    }

    private boolean shouldTryHarmonyAutoReconnect() {
        return hdc != null
                && config != null
                && config.autoReconnect()
                && !manualDisconnectPaused
                && config.lastWirelessAddr() != null
                && !config.lastWirelessAddr().isBlank();
    }

    private boolean shouldTryAndroidAutoReconnect() {
        return adb != null
                && config != null
                && config.autoReconnect()
                && !manualDisconnectPaused
                && config.lastAndroidWirelessAddr() != null
                && !config.lastAndroidWirelessAddr().isBlank();
    }

    private DeviceInfo describeCached(String key) {
        return detailCache.computeIfAbsent(key, k -> {
            String sn = k.substring(2);
            return k.startsWith("A:") ? adb.describe(sn) : hdc.describe(sn);
        });
    }
}
