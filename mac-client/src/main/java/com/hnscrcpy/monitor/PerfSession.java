package com.hnscrcpy.monitor;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 一次完整的专业性能评测录制会话：包含设备元信息、时间序列采样点、原始逐帧耗时数组、
 * 时间轴标签与卡顿抓拍缩略图，支持本地 JSON 持久化、HTML/PNG/CSV 导出及 A/B 对比。
 */
public record PerfSession(
        String id,
        String title,
        String deviceName,
        String serial,
        String platform,
        String socInfo,
        String targetPackage,
        long startEpochMs,
        long endEpochMs,
        double powerMultiplier,
        double sampleHz,
        int startBatteryLevel,
        int endBatteryLevel,
        List<SamplePoint> samples,
        List<Double> allFrameTimesMs,
        List<TimelineMarker> markers
) {

    public record SamplePoint(
            double offsetSec,
            double fps,
            double frameTimeAvgMs,
            double frameTimeMaxMs,
            double cpuPct,
            double gpuPct,
            int gpuFreqMhz,
            double cpuTempC,
            double battTempC,
            double powerWatts,
            double memUsedGb,
            double appCpuPct,
            double appPssMb,
            double netRxKbps,
            double netTxKbps,
            int peakCoreMhz,
            int bigClusterMhz,
            int littleClusterMhz,
            boolean throttled,
            int jankCount,
            int bigJankCount
    ) {
    }

    public record TimelineMarker(
            double offsetSec,
            String type, // MANUAL, APP_SWITCH, THROTTLE, BIG_JANK, SCREENSHOT
            String label,
            String detail,
            String screenshotBase64Jpg
    ) {
        public TimelineMarker {
            type = type == null ? "MANUAL" : type;
            label = label == null ? "" : label;
            detail = detail == null ? "" : detail;
            screenshotBase64Jpg = screenshotBase64Jpg == null ? "" : screenshotBase64Jpg;
        }
    }

    public PerfSession {
        samples = samples == null ? List.of() : List.copyOf(samples);
        allFrameTimesMs = allFrameTimesMs == null ? List.of() : List.copyOf(allFrameTimesMs);
        markers = markers == null ? List.of() : List.copyOf(markers);
        targetPackage = targetPackage == null ? "" : targetPackage;
        socInfo = socInfo == null ? "" : socInfo;
    }

    public double durationSec() {
        if (endEpochMs > startEpochMs) {
            return (endEpochMs - startEpochMs) / 1000.0;
        }
        if (!samples.isEmpty()) {
            return Math.max(0.1, samples.get(samples.size() - 1).offsetSec());
        }
        return 0.0;
    }

    public String formattedStartTime() {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(startEpochMs));
    }

    /** 实时录制器：持续接收 HardwareSnapshot，自动记录 App 切换、温控降频与 BigJank 节点。 */
    public static final class Recorder {
        private final String id = "perf_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 6);
        private final String deviceName;
        private final String serial;
        private final String platform;
        private final double sampleHz;
        private final long startEpochMs = System.currentTimeMillis();

        private volatile double powerMultiplier;
        private String socInfo = "";
        private String targetPackage = "";
        private int startBattery = -1;
        private int endBattery = -1;
        private boolean prevThrottled;
        private String lastFgPkg = "";

        private final List<SamplePoint> samples = new ArrayList<>();
        private final List<Double> allFrameTimesMs = new ArrayList<>();
        private final List<TimelineMarker> markers = new ArrayList<>();

        public Recorder(String deviceName, String serial, String platform, double sampleHz, double powerMultiplier) {
            this.deviceName = deviceName == null ? serial : deviceName;
            this.serial = serial == null ? "" : serial;
            this.platform = platform == null ? "ANDROID" : platform;
            this.sampleHz = sampleHz;
            this.powerMultiplier = powerMultiplier > 0 ? powerMultiplier : 1.0;
        }

        public void setPowerMultiplier(double multiplier) {
            if (multiplier > 0) {
                this.powerMultiplier = multiplier;
            }
        }

        public synchronized double elapsedSec() {
            return Math.max(0.0, (System.currentTimeMillis() - startEpochMs) / 1000.0);
        }

        public synchronized int sampleCount() {
            return samples.size();
        }

        public synchronized boolean record(HardwareSnapshot s) {
            if (s == null) return false;
            double offset = Math.max(0.0, (s.timestampMs() - startEpochMs) / 1000.0);
            if (socInfo.isEmpty() && !s.socInfo().isBlank()) {
                socInfo = s.socInfo();
            }
            if (startBattery < 0 && s.batteryLevel() >= 0) {
                startBattery = s.batteryLevel();
            }
            if (s.batteryLevel() >= 0) {
                endBattery = s.batteryLevel();
            }
            if (!s.foregroundPackage().isBlank()) {
                if (targetPackage.isEmpty()) {
                    targetPackage = s.foregroundPackage();
                }
                if (!lastFgPkg.isEmpty() && !lastFgPkg.equals(s.foregroundPackage())) {
                    markers.add(new TimelineMarker(offset, "APP_SWITCH",
                            "切换应用", s.foregroundPackage(), ""));
                }
                lastFgPkg = s.foregroundPackage();
            }

            if (s.thermalThrottled() && !prevThrottled) {
                markers.add(new TimelineMarker(offset, "THROTTLE",
                        "触发温控降频", s.thermalThrottleDetail(), ""));
            }
            prevThrottled = s.thermalThrottled();

            double watts = Double.isNaN(s.powerWatts()) ? Double.NaN : s.powerWatts() * powerMultiplier;
            samples.add(new SamplePoint(
                    Math.round(offset * 100.0) / 100.0,
                    s.fps(),
                    s.frameTimeAvgMs(),
                    s.frameTimeMaxMs(),
                    s.totalCpuPercent(),
                    s.gpuPercent(),
                    s.gpuFreqMhz(),
                    s.cpuTempC(),
                    s.batteryTempC(),
                    watts,
                    s.memUsedGb(),
                    s.appCpuPercent(),
                    s.appPssMb(),
                    s.netRxKbps(),
                    s.netTxKbps(),
                    s.peakCoreFreqMhz(),
                    s.bigClusterFreqMhz(),
                    s.littleClusterFreqMhz(),
                    s.thermalThrottled(),
                    s.jankCount(),
                    s.bigJankCount()
            ));

            if (!s.frameTimesMs().isEmpty()) {
                // 上限保护：保留最多 120,000 帧（约 30 分钟 60FPS），防止超长录制内存膨胀
                if (allFrameTimesMs.size() < 120_000) {
                    allFrameTimesMs.addAll(s.frameTimesMs());
                }
            }
            return s.bigJankCount() > 0;
        }

        public synchronized void addMarker(String type, String label, String detail, String screenshotBase64Jpg) {
            double offset = Math.round(elapsedSec() * 100.0) / 100.0;
            markers.add(new TimelineMarker(offset, type, label, detail, screenshotBase64Jpg));
        }

        public synchronized PerfSession finish(String customTitle) {
            long endMs = System.currentTimeMillis();
            String autoTitle;
            if (customTitle != null && !customTitle.isBlank()) {
                autoTitle = customTitle.trim();
            } else {
                String appShort = targetPackage.isEmpty() ? "整机遥测"
                        : targetPackage.substring(targetPackage.lastIndexOf('.') + 1);
                autoTitle = deviceName + " · " + appShort;
            }
            return new PerfSession(
                    id, autoTitle, deviceName, serial, platform, socInfo, targetPackage,
                    startEpochMs, endMs, powerMultiplier, sampleHz,
                    startBattery, endBattery, samples, allFrameTimesMs, markers);
        }
    }
}
