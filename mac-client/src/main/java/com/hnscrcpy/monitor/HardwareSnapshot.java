package com.hnscrcpy.monitor;

import com.hnscrcpy.device.DevicePlatform;

import java.util.List;

/**
 * 单次实时硬件与性能采样快照（同时兼容 Android ADB 与 HarmonyOS HDC）。
 */
public record HardwareSnapshot(
        String serial,
        DevicePlatform platform,
        long timestampMs,
        String socInfo,
        double totalCpuPercent,
        List<CoreStat> cores,
        double gpuPercent,
        int gpuFreqMhz,
        long gpuMemBytes,
        double cpuTempC,
        double gpuTempC,
        long memTotalKb,
        long memUsedKb,
        int batteryLevel,
        double batteryTempC,
        double voltageV,
        double currentMa,
        double powerWatts,
        boolean charging,
        String chargeStateLabel,
        double fps,
        int refreshRateHz
) {
    /** 单个 CPU 核心的实时负载与频率。 */
    public record CoreStat(int index, double usagePercent, int curFreqKhz, int maxFreqKhz) {

        public String freqText() {
            if (curFreqKhz <= 0) {
                return "—";
            }
            if (maxFreqKhz > 0) {
                return String.format("%.2f / %.2f GHz", curFreqKhz / 1_000_000.0, maxFreqKhz / 1_000_000.0);
            }
            return String.format("%.2f GHz", curFreqKhz / 1_000_000.0);
        }
    }

    public double memUsedGb() {
        return memUsedKb / (1024.0 * 1024.0);
    }

    public double memTotalGb() {
        return memTotalKb / (1024.0 * 1024.0);
    }

    public double memUsagePercent() {
        return memTotalKb > 0 ? Math.min(100.0, Math.max(0.0, (memUsedKb * 100.0) / memTotalKb)) : 0.0;
    }

    public int peakCoreFreqMhz() {
        int max = 0;
        for (CoreStat c : cores) {
            if (c.curFreqKhz() > max) {
                max = c.curFreqKhz();
            }
        }
        return max / 1000;
    }
}
