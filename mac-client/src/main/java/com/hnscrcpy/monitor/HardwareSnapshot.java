package com.hnscrcpy.monitor;

import com.hnscrcpy.device.DevicePlatform;

import java.util.List;

/**
 * 单次实时硬件与专业性能采样快照（同时兼容 Android ADB 与 HarmonyOS HDC）。
 * 包含每核 CPU/降频、GPU/显存、多热区温度、电池功耗、逐帧 FrameTime/Jank/BigJank、
 * 前台应用进程 PSS/CPU/显存、实时网络吞吐与 Top 高负载进程榜。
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
        int refreshRateHz,
        double frameTimeAvgMs,
        double frameTimeMaxMs,
        List<Double> frameTimesMs,
        int jankCount,
        int bigJankCount,
        String foregroundPackage,
        double appCpuPercent,
        long appPssKb,
        long appNativeKb,
        long appGraphicsKb,
        double netRxKbps,
        double netTxKbps,
        boolean thermalThrottled,
        String thermalThrottleDetail,
        List<ProcessStat> topProcesses
) {
    /** 单个 CPU 核心的实时负载、当前频率、温控上限频率与硬件峰值频率。 */
    public record CoreStat(int index, double usagePercent, int curFreqKhz, int maxFreqKhz, int scalingMaxKhz) {

        public CoreStat(int index, double usagePercent, int curFreqKhz, int maxFreqKhz) {
            this(index, usagePercent, curFreqKhz, maxFreqKhz, maxFreqKhz);
        }

        /** 若系统温控将当前允许最高频率（scaling_max_freq）压低至硬件最大频率的 85% 以下，视为温控锁频。 */
        public boolean isThrottled() {
            return maxFreqKhz > 0 && scalingMaxKhz > 0 && scalingMaxKhz < (int) (maxFreqKhz * 0.85);
        }

        public String freqText() {
            if (curFreqKhz <= 0) {
                return "—";
            }
            if (isThrottled()) {
                return String.format("%.2f / %.2f GHz (限%.2f)",
                        curFreqKhz / 1_000_000.0, maxFreqKhz / 1_000_000.0, scalingMaxKhz / 1_000_000.0);
            }
            if (maxFreqKhz > 0) {
                return String.format("%.2f / %.2f GHz", curFreqKhz / 1_000_000.0, maxFreqKhz / 1_000_000.0);
            }
            return String.format("%.2f GHz", curFreqKhz / 1_000_000.0);
        }
    }

    /** 实时高负载进程条目（Top 进程榜）。 */
    public record ProcessStat(int pid, String name, double cpuPercent, long rssKb) {
        public String rssText() {
            if (rssKb <= 0) {
                return "—";
            }
            if (rssKb >= 1024 * 1024) {
                return String.format("%.2f GB", rssKb / (1024.0 * 1024.0));
            }
            return String.format("%.0f MB", rssKb / 1024.0);
        }
    }

    public HardwareSnapshot {
        cores = cores == null ? List.of() : List.copyOf(cores);
        frameTimesMs = frameTimesMs == null ? List.of() : List.copyOf(frameTimesMs);
        foregroundPackage = foregroundPackage == null ? "" : foregroundPackage;
        thermalThrottleDetail = thermalThrottleDetail == null ? "" : thermalThrottleDetail;
        topProcesses = topProcesses == null ? List.of() : List.copyOf(topProcesses);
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

    public double appPssMb() {
        return appPssKb > 0 ? appPssKb / 1024.0 : -1.0;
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

    public int littleClusterFreqMhz() {
        int sum = 0;
        int cnt = 0;
        int n = cores.size();
        int split = Math.max(1, n / 2);
        for (int i = 0; i < Math.min(split, n); i++) {
            if (cores.get(i).curFreqKhz() > 0) {
                sum += cores.get(i).curFreqKhz() / 1000;
                cnt++;
            }
        }
        return cnt > 0 ? sum / cnt : 0;
    }

    public int bigClusterFreqMhz() {
        int sum = 0;
        int cnt = 0;
        int n = cores.size();
        int split = Math.max(1, n / 2);
        for (int i = split; i < n; i++) {
            if (cores.get(i).curFreqKhz() > 0) {
                sum += cores.get(i).curFreqKhz() / 1000;
                cnt++;
            }
        }
        return cnt > 0 ? sum / cnt : peakCoreFreqMhz();
    }
}
