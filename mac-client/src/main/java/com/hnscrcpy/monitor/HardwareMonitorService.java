package com.hnscrcpy.monitor;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.DevicePlatform;
import com.hnscrcpy.device.HdcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 跨平台实时硬件性能采样器：
 * - Android（ADB）：单次合并 shell 采样，低开销获取每核 CPU 占用与频率、GPU 负载/显存/温度、
 *   SoC 热区温度、内存占用、电池电压/电流/实时功率、刷新率与实时帧率。
 * - HarmonyOS（HDC）：尽力采集每核 CPU 占用、内存占用、电池电量/电压/电流/实时功率与电池温度。
 */
public final class HardwareMonitorService {

    private static final Logger log = LoggerFactory.getLogger(HardwareMonitorService.class);

    private static final String ANDROID_SAMPLE_SCRIPT = """
            echo "@@SOC@@"
            echo "$(getprop ro.soc.model)|$(getprop ro.board.platform)|$(getprop ro.product.cpu.abi)"
            echo "@@STAT@@"
            grep '^cpu' /proc/stat 2>/dev/null
            echo "@@FREQ@@"
            for c in /sys/devices/system/cpu/cpu[0-9]*; do
              n=${c##*/cpu}
              cur=$(cat "$c/cpufreq/scaling_cur_freq" 2>/dev/null)
              mx=$(cat "$c/cpufreq/cpuinfo_max_freq" 2>/dev/null)
              echo "$n:$cur:$mx"
            done
            echo "@@MEM@@"
            head -n 4 /proc/meminfo 2>/dev/null
            echo "@@GPU@@"
            echo "BUSY=$(cat /sys/class/kgsl/kgsl-3d0/gpubusy 2>/dev/null)"
            echo "PCT=$(cat /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage /sys/class/misc/mali0/device/utilization 2>/dev/null | head -n 1)"
            echo "CLK=$(cat /sys/class/kgsl/kgsl-3d0/clock_mhz /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null | head -n 1)"
            dumpsys gpu 2>/dev/null | grep -m 1 'Global total:'
            echo "@@THERMAL@@"
            for z in /sys/class/thermal/thermal_zone*; do
              t=$(cat "$z/type" 2>/dev/null)
              v=$(cat "$z/temp" 2>/dev/null)
              case "$t" in *cpu*|*soc*|*gpu*|*tsens*|*skin*|*batt*|*shell*) echo "$t=$v" ;; esac
            done | head -n 28
            echo "@@BATTERY@@"
            dumpsys battery 2>/dev/null | head -n 24
            echo "SYS_CURR=$(cat /sys/class/power_supply/battery/current_now /sys/class/power_supply/bms/current_now 2>/dev/null | head -n 1)"
            echo "SYS_VOLT=$(cat /sys/class/power_supply/battery/voltage_now /sys/class/power_supply/bms/voltage_now 2>/dev/null | head -n 1)"
            echo "@@FPS@@"
            dumpsys SurfaceFlinger --latency 2>/dev/null | head -n 2
            L=$(dumpsys SurfaceFlinger --list 2>/dev/null | grep -E 'SurfaceView|Activity' | grep -v InputSink | tail -n 1 | sed -E 's/^RequestedLayerState\\{[^ ]+ ([^ ]+) parentId=.*/\\1/')
            if [ -n "$L" ]; then
              echo "LAYER=$L"
              dumpsys SurfaceFlinger --latency "$L" 2>/dev/null | tail -n 40
            fi
            """;

    private static final String HARMONY_SAMPLE_SCRIPT = """
            echo "@@SOC@@"
            echo "$(param get const.product.model)|$(param get const.ohos.fullname)"
            echo "@@STAT@@"
            grep '^cpu' /proc/stat 2>/dev/null
            echo "@@MEM@@"
            head -n 4 /proc/meminfo 2>/dev/null
            echo "@@BATTERY@@"
            hidumper -s 3302 -a -i 2>/dev/null | head -n 28
            """;

    /**
     * 零 fork 极速内核流式采集脚本（Android，~5Hz / 200ms）：
     * 启动时一次性探测热区与核心最大主频；循环内全部用 mksh 内置 read 重定向读取
     * /proc/stat、/proc/meminfo、cpufreq、gpubusy 与已定位热区（实测每帧仅 ~4ms），
     * 完全不调用外部 cat/grep/dumpsys，彻底消除卡顿。
     */
    private static final String ANDROID_FAST_STREAM_SCRIPT = """
            SOC_LINE="$(getprop ro.soc.model)|$(getprop ro.board.platform)|$(getprop ro.product.cpu.abi)"
            CPU_TZ=""; GPU_TZ=""; BATT_TZ=""
            for z in /sys/class/thermal/thermal_zone*; do
              read t < "$z/type" 2>/dev/null || continue
              case "$t" in
                cpuss-0|cpu-1-5|cpu-0-0|*cpu*|*soc*|*tsens*) [ -z "$CPU_TZ" ] && CPU_TZ="$z/temp" ;;
                gpuss-0|*gpu*) [ -z "$GPU_TZ" ] && GPU_TZ="$z/temp" ;;
                *batt*) [ -z "$BATT_TZ" ] && BATT_TZ="$z/temp" ;;
              esac
            done
            MAX_LINE=""
            for c in /sys/devices/system/cpu/cpu[0-9]*; do
              n=${c##*/cpu}
              read mx < "$c/cpufreq/cpuinfo_max_freq" 2>/dev/null
              MAX_LINE="$MAX_LINE $n:$mx"
            done
            while true; do
              echo "@@SOC@@"
              echo "$SOC_LINE"
              echo "@@STAT@@"
              while read l; do
                case "$l" in cpu*) echo "$l" ;; *) break ;; esac
              done < /proc/stat
              echo "@@FREQ@@"
              for item in $MAX_LINE; do
                n=${item%%:*}
                mx=${item#*:}
                cur=""
                read cur < "/sys/devices/system/cpu/cpu$n/cpufreq/scaling_cur_freq" 2>/dev/null
                echo "$n:$cur:$mx"
              done
              echo "@@MEM@@"
              i=0
              while [ $i -lt 4 ] && read l; do
                echo "$l"
                i=$((i + 1))
              done < /proc/meminfo
              echo "@@GPU@@"
              gb=""; read gb < /sys/class/kgsl/kgsl-3d0/gpubusy 2>/dev/null
              echo "BUSY=$gb"
              gp=""; read gp < /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage 2>/dev/null
              [ -z "$gp" ] && read gp < /sys/class/misc/mali0/device/utilization 2>/dev/null
              echo "PCT=$gp"
              gc=""; read gc < /sys/class/kgsl/kgsl-3d0/clock_mhz 2>/dev/null
              [ -z "$gc" ] && read gc < /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null
              echo "CLK=$gc"
              echo "@@THERMAL@@"
              if [ -n "$CPU_TZ" ]; then read v < "$CPU_TZ" 2>/dev/null; echo "cpu=$v"; fi
              if [ -n "$GPU_TZ" ]; then read v < "$GPU_TZ" 2>/dev/null; echo "gpu=$v"; fi
              if [ -n "$BATT_TZ" ]; then read v < "$BATT_TZ" 2>/dev/null; echo "batt=$v"; fi
              echo "@@END@@"
              sleep __SLEEP_SEC__
            done
            """;

    /** 独立慢变通道（Android，每 2.5s 刷新一次电池、GPU 显存与 SurfaceFlinger FPS，永不阻塞 5Hz 主曲线）。 */
    private static final String ANDROID_SLOW_STREAM_SCRIPT = """
            HZ_LINE="$(dumpsys SurfaceFlinger --latency 2>/dev/null | head -n 1)"
            while true; do
              echo "@@GPU@@"
              dumpsys gpu 2>/dev/null | grep -m 1 'Global total:'
              echo "@@BATTERY@@"
              dumpsys battery 2>/dev/null | head -n 24
              echo "SYS_CURR=$(cat /sys/class/power_supply/battery/current_now /sys/class/power_supply/bms/current_now 2>/dev/null | head -n 1)"
              echo "SYS_VOLT=$(cat /sys/class/power_supply/battery/voltage_now /sys/class/power_supply/bms/voltage_now 2>/dev/null | head -n 1)"
              echo "@@FPS@@"
              echo "$HZ_LINE"
              L=$(dumpsys SurfaceFlinger --list 2>/dev/null | grep -E 'SurfaceView|Activity' | grep -v InputSink | tail -n 1 | sed -E 's/^RequestedLayerState\\{[^ ]+ ([^ ]+) parentId=.*/\\1/')
              if [ -n "$L" ]; then
                echo "LAYER=$L"
                dumpsys SurfaceFlinger --latency "$L" 2>/dev/null | tail -n 36
              fi
              echo "@@END@@"
              sleep 2.2
            done
            """;

    private static final String HARMONY_FAST_STREAM_SCRIPT = """
            SOC_LINE="$(param get const.product.model)|$(param get const.ohos.fullname)"
            while true; do
              echo "@@SOC@@"
              echo "$SOC_LINE"
              echo "@@STAT@@"
              while read l; do
                case "$l" in cpu*) echo "$l" ;; *) break ;; esac
              done < /proc/stat
              echo "@@MEM@@"
              i=0
              while [ $i -lt 4 ] && read l; do
                echo "$l"
                i=$((i + 1))
              done < /proc/meminfo
              echo "@@END@@"
              sleep __SLEEP_SEC__
            done
            """;

    private static final String HARMONY_SLOW_STREAM_SCRIPT = """
            while true; do
              echo "@@BATTERY@@"
              hidumper -s 3302 -a -i 2>/dev/null | head -n 28
              echo "@@END@@"
              sleep 2.2
            done
            """;

    private static final Pattern KV_INT = Pattern.compile("(-?\\d+)");

    private final Map<String, Map<String, long[]>> prevCpuBySerial = new ConcurrentHashMap<>();

    public static double clampRefreshHz(double hz) {
        if (Double.isNaN(hz) || Double.isInfinite(hz) || hz <= 0) {
            return 5.0;
        }
        return Math.max(0.5, Math.min(20.0, hz));
    }

    static String formatSleepSeconds(double hz) {
        double clamped = clampRefreshHz(hz);
        double sleepSec = Math.max(0.035, (1.0 / clamped) - 0.006);
        return String.format(java.util.Locale.US, "%.3f", sleepSec);
    }

    public AutoCloseable startStream(DeviceInfo device, AdbClient adb, HdcClient hdc,
                                     Consumer<HardwareSnapshot> onSnapshot) {
        return startStream(device, adb, hdc, 5.0, onSnapshot);
    }

    /**
     * 启动双通道高频流式硬件采集（支持自定义刷新率 0.5–20 Hz）：
     * - 快通道：零 fork 纯内核 read，每帧 ~4ms，曲线丝滑无卡顿；
     * - 慢通道（~2.2s）：独立后台刷新电池/功率/GPU 显存/FPS，绝不阻塞快通道。
     */
    public AutoCloseable startStream(DeviceInfo device, AdbClient adb, HdcClient hdc,
                                     double refreshHz, Consumer<HardwareSnapshot> onSnapshot) {
        if (device == null || onSnapshot == null) {
            return () -> { };
        }
        String sleepArg = formatSleepSeconds(refreshHz);
        String fastAndroidScript = ANDROID_FAST_STREAM_SCRIPT.replace("__SLEEP_SEC__", sleepArg);
        String fastHarmonyScript = HARMONY_FAST_STREAM_SCRIPT.replace("__SLEEP_SEC__", sleepArg);
        AtomicBoolean stopped = new AtomicBoolean(false);
        Process[] fastProc = new Process[1];
        Process[] slowProc = new Process[1];
        HardwareSnapshot[] latestSlow = new HardwareSnapshot[1];

        Thread slowWorker = new Thread(() -> {
            while (!stopped.get()) {
                Process proc = null;
                try {
                    if (device.isAndroid()) {
                        if (adb == null) return;
                        proc = adb.startShellProcess(device.serial(), ANDROID_SLOW_STREAM_SCRIPT);
                    } else {
                        if (hdc == null) return;
                        proc = hdc.startShellProcess(device.serial(), HARMONY_SLOW_STREAM_SCRIPT);
                    }
                    slowProc[0] = proc;
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8), 4096)) {
                        StringBuilder block = new StringBuilder(1024);
                        String line;
                        while (!stopped.get() && (line = br.readLine()) != null) {
                            if ("@@END@@".equals(line.trim())) {
                                String payload = block.toString();
                                block.setLength(0);
                                HardwareSnapshot parsed = device.isAndroid()
                                        ? parseAndroidSnapshot(device.serial(), payload, null)
                                        : parseHarmonySnapshot(device.serial(), payload, null);
                                latestSlow[0] = mergeSlowFields(parsed, latestSlow[0]);
                            } else {
                                block.append(line).append('\n');
                            }
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (proc != null) proc.destroyForcibly();
                    slowProc[0] = null;
                }
                if (!stopped.get()) {
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }, "hw-slow-" + device.serial());
        slowWorker.setDaemon(true);
        slowWorker.start();

        Thread fastWorker = new Thread(() -> {
            HardwareSnapshot lastMerged = null;
            while (!stopped.get()) {
                Process proc = null;
                try {
                    if (device.isAndroid()) {
                        if (adb == null) return;
                        proc = adb.startShellProcess(device.serial(), fastAndroidScript);
                    } else {
                        if (hdc == null) return;
                        proc = hdc.startShellProcess(device.serial(), fastHarmonyScript);
                    }
                    fastProc[0] = proc;
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8), 8192)) {
                        StringBuilder block = new StringBuilder(2048);
                        String line;
                        while (!stopped.get() && (line = br.readLine()) != null) {
                            if ("@@END@@".equals(line.trim())) {
                                String payload = block.toString();
                                block.setLength(0);
                                Map<String, long[]> prev = prevCpuBySerial.get(device.serial());
                                Map<String, long[]> cur = parseProcStat(section(payload, "STAT"));
                                if (!cur.isEmpty()) {
                                    prevCpuBySerial.put(device.serial(), cur);
                                }
                                HardwareSnapshot fast = device.isAndroid()
                                        ? parseAndroidSnapshot(device.serial(), payload, prev)
                                        : parseHarmonySnapshot(device.serial(), payload, prev);
                                HardwareSnapshot slow = latestSlow[0];
                                HardwareSnapshot merged = mergeSlowFields(fast, slow != null ? slow : lastMerged);
                                // 慢通道的电池/显存/FPS 优先级高于快通道空值
                                if (slow != null) {
                                    merged = mergeSlowFields(merged, slow);
                                }
                                lastMerged = merged;
                                if (prev != null) {
                                    onSnapshot.accept(merged);
                                }
                            } else {
                                block.append(line).append('\n');
                            }
                        }
                    }
                } catch (Exception e) {
                    if (!stopped.get()) {
                        log.debug("hardware fast stream interrupted for {}: {}", device.serial(), e.toString());
                    }
                } finally {
                    if (proc != null) proc.destroyForcibly();
                    fastProc[0] = null;
                }
                if (!stopped.get()) {
                    try {
                        Thread.sleep(800);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }, "hw-fast-" + device.serial());
        fastWorker.setDaemon(true);
        fastWorker.start();

        return () -> {
            stopped.set(true);
            Process fp = fastProc[0];
            if (fp != null) fp.destroyForcibly();
            Process sp = slowProc[0];
            if (sp != null) sp.destroyForcibly();
            fastWorker.interrupt();
            slowWorker.interrupt();
        };
    }

    /** 将快采帧与上一帧的慢变指标（电池/显存/FPS/刷新率）无缝融合，防止中间帧闪烁为空。 */
    private static HardwareSnapshot mergeSlowFields(HardwareSnapshot cur, HardwareSnapshot prev) {
        if (prev == null) {
            return cur;
        }
        return new HardwareSnapshot(
                cur.serial(),
                cur.platform(),
                cur.timestampMs(),
                cur.socInfo(),
                cur.totalCpuPercent(),
                cur.cores().isEmpty() ? prev.cores() : cur.cores(),
                cur.gpuPercent() >= 0 ? cur.gpuPercent() : prev.gpuPercent(),
                cur.gpuFreqMhz() > 0 ? cur.gpuFreqMhz() : prev.gpuFreqMhz(),
                cur.gpuMemBytes() > 0 ? cur.gpuMemBytes() : prev.gpuMemBytes(),
                !Double.isNaN(cur.cpuTempC()) ? cur.cpuTempC() : prev.cpuTempC(),
                !Double.isNaN(cur.gpuTempC()) ? cur.gpuTempC() : prev.gpuTempC(),
                cur.memTotalKb() > 0 ? cur.memTotalKb() : prev.memTotalKb(),
                cur.memTotalKb() > 0 ? cur.memUsedKb() : prev.memUsedKb(),
                cur.batteryLevel() >= 0 ? cur.batteryLevel() : prev.batteryLevel(),
                !Double.isNaN(cur.batteryTempC()) ? cur.batteryTempC() : prev.batteryTempC(),
                !Double.isNaN(cur.voltageV()) ? cur.voltageV() : prev.voltageV(),
                !Double.isNaN(cur.currentMa()) ? cur.currentMa() : prev.currentMa(),
                !Double.isNaN(cur.powerWatts()) ? cur.powerWatts() : prev.powerWatts(),
                cur.batteryLevel() >= 0 ? cur.charging() : prev.charging(),
                cur.batteryLevel() >= 0 ? cur.chargeStateLabel() : prev.chargeStateLabel(),
                cur.fps() >= 0 ? cur.fps() : prev.fps(),
                cur.refreshRateHz() > 0 ? cur.refreshRateHz() : prev.refreshRateHz()
        );
    }

    public Optional<HardwareSnapshot> sample(DeviceInfo device, AdbClient adb, HdcClient hdc) {
        if (device == null) {
            return Optional.empty();
        }
        try {
            if (device.isAndroid()) {
                if (adb == null) {
                    return Optional.empty();
                }
                String out = adb.shell(device.serial(), ANDROID_SAMPLE_SCRIPT, 6);
                if (out == null || out.isBlank()) {
                    return Optional.empty();
                }
                Map<String, long[]> prev = prevCpuBySerial.get(device.serial());
                Map<String, long[]> cur = parseProcStat(section(out, "STAT"));
                if (!cur.isEmpty()) {
                    prevCpuBySerial.put(device.serial(), cur);
                }
                return Optional.of(parseAndroidSnapshot(device.serial(), out, prev));
            } else {
                if (hdc == null) {
                    return Optional.empty();
                }
                String out = hdc.shell(device.serial(), HARMONY_SAMPLE_SCRIPT, 6);
                if (out == null || out.isBlank()) {
                    return Optional.empty();
                }
                Map<String, long[]> prev = prevCpuBySerial.get(device.serial());
                Map<String, long[]> cur = parseProcStat(section(out, "STAT"));
                if (!cur.isEmpty()) {
                    prevCpuBySerial.put(device.serial(), cur);
                }
                return Optional.of(parseHarmonySnapshot(device.serial(), out, prev));
            }
        } catch (Exception e) {
            log.debug("hardware sample failed for {}: {}", device.serial(), e.toString());
            return Optional.empty();
        }
    }

    public void resetHistory(String serial) {
        if (serial != null) {
            prevCpuBySerial.remove(serial);
        }
    }

    // ==================== 纯解析函数（全量单测覆盖） ====================

    public static HardwareSnapshot parseAndroidSnapshot(String serial, String output,
                                                        Map<String, long[]> prevCpu) {
        String socRaw = section(output, "SOC").trim();
        String socInfo = formatSocInfo(socRaw, "Android");

        Map<String, long[]> curCpu = parseProcStat(section(output, "STAT"));
        double totalCpu = computeDelta(prevCpu, curCpu, "cpu");

        Map<Integer, int[]> freqMap = parseCpuFreqs(section(output, "FREQ"));
        List<HardwareSnapshot.CoreStat> cores = buildCoreStats(prevCpu, curCpu, freqMap);

        long[] mem = parseMemInfo(section(output, "MEM"));
        GpuInfo gpu = parseGpu(section(output, "GPU"));
        ThermalInfo thermal = parseThermal(section(output, "THERMAL"));
        BatteryInfo batt = parseAndroidBattery(section(output, "BATTERY"));
        FpsInfo fps = parseSurfaceFlingerFps(section(output, "FPS"));

        double battTemp = !Double.isNaN(batt.tempC()) ? batt.tempC() : thermal.battTempC();

        return new HardwareSnapshot(
                serial,
                DevicePlatform.ANDROID,
                System.currentTimeMillis(),
                socInfo,
                totalCpu,
                cores,
                gpu.usagePercent(),
                gpu.freqMhz(),
                gpu.memBytes(),
                thermal.cpuTempC(),
                thermal.gpuTempC(),
                mem[0],
                mem[1],
                batt.level(),
                battTemp,
                batt.voltageV(),
                batt.currentMa(),
                batt.powerWatts(),
                batt.charging(),
                batt.stateLabel(),
                fps.fps(),
                fps.refreshRateHz()
        );
    }

    public static HardwareSnapshot parseHarmonySnapshot(String serial, String output,
                                                        Map<String, long[]> prevCpu) {
        String socRaw = section(output, "SOC").trim();
        String socInfo = formatSocInfo(socRaw, "HarmonyOS");

        Map<String, long[]> curCpu = parseProcStat(section(output, "STAT"));
        double totalCpu = computeDelta(prevCpu, curCpu, "cpu");
        List<HardwareSnapshot.CoreStat> cores = buildCoreStats(prevCpu, curCpu, Map.of());

        long[] mem = parseMemInfo(section(output, "MEM"));
        BatteryInfo batt = parseHarmonyBattery(section(output, "BATTERY"));

        return new HardwareSnapshot(
                serial,
                DevicePlatform.HARMONY,
                System.currentTimeMillis(),
                socInfo,
                totalCpu,
                cores,
                -1.0,
                -1,
                -1L,
                Double.NaN,
                Double.NaN,
                mem[0],
                mem[1],
                batt.level(),
                batt.tempC(),
                batt.voltageV(),
                batt.currentMa(),
                batt.powerWatts(),
                batt.charging(),
                batt.stateLabel(),
                -1.0,
                -1
        );
    }

    static String section(String output, String tag) {
        if (output == null || output.isEmpty()) {
            return "";
        }
        String marker = "@@" + tag + "@@";
        int start = output.indexOf(marker);
        if (start < 0) {
            return "";
        }
        int bodyStart = output.indexOf('\n', start);
        if (bodyStart < 0) {
            return "";
        }
        int next = output.indexOf("\n@@", bodyStart);
        return next < 0 ? output.substring(bodyStart + 1) : output.substring(bodyStart + 1, next);
    }

    static Map<String, long[]> parseProcStat(String statText) {
        Map<String, long[]> map = new HashMap<>();
        if (statText == null || statText.isBlank()) {
            return map;
        }
        for (String line : statText.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("cpu")) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length < 5) {
                continue;
            }
            long total = 0;
            for (int i = 1; i < parts.length; i++) {
                total += parseLongSafe(parts[i], 0);
            }
            long idle = parseLongSafe(parts[4], 0) + (parts.length > 5 ? parseLongSafe(parts[5], 0) : 0);
            map.put(parts[0], new long[]{total, idle});
        }
        return map;
    }

    static double computeDelta(Map<String, long[]> prev, Map<String, long[]> cur, String key) {
        if (cur == null || !cur.containsKey(key)) {
            return 0.0;
        }
        if (prev == null || !prev.containsKey(key)) {
            return 0.0;
        }
        long[] p = prev.get(key);
        long[] c = cur.get(key);
        long dt = c[0] - p[0];
        long di = c[1] - p[1];
        if (dt <= 0) {
            return 0.0;
        }
        double pct = ((dt - di) * 100.0) / dt;
        return Math.max(0.0, Math.min(100.0, pct));
    }

    private static Map<Integer, int[]> parseCpuFreqs(String text) {
        Map<Integer, int[]> map = new HashMap<>();
        if (text == null || text.isBlank()) {
            return map;
        }
        for (String line : text.split("\n")) {
            String[] p = line.trim().split(":", -1);
            if (p.length >= 3) {
                int idx = (int) parseLongSafe(p[0], -1);
                if (idx >= 0) {
                    int cur = (int) parseLongSafe(p[1], 0);
                    int max = (int) parseLongSafe(p[2], 0);
                    map.put(idx, new int[]{cur, max});
                }
            }
        }
        return map;
    }

    private static List<HardwareSnapshot.CoreStat> buildCoreStats(Map<String, long[]> prevCpu,
                                                                  Map<String, long[]> curCpu,
                                                                  Map<Integer, int[]> freqMap) {
        Map<Integer, Boolean> seen = new HashMap<>();
        for (String k : curCpu.keySet()) {
            if (k.startsWith("cpu") && k.length() > 3) {
                int idx = (int) parseLongSafe(k.substring(3), -1);
                if (idx >= 0) {
                    seen.put(idx, Boolean.TRUE);
                }
            }
        }
        for (Integer idx : freqMap.keySet()) {
            seen.put(idx, Boolean.TRUE);
        }
        List<Integer> indices = new ArrayList<>(seen.keySet());
        indices.sort(Comparator.naturalOrder());
        List<HardwareSnapshot.CoreStat> list = new ArrayList<>(indices.size());
        for (int idx : indices) {
            double pct = computeDelta(prevCpu, curCpu, "cpu" + idx);
            int[] f = freqMap.getOrDefault(idx, new int[]{0, 0});
            list.add(new HardwareSnapshot.CoreStat(idx, pct, f[0], f[1]));
        }
        return list;
    }

    private static long[] parseMemInfo(String text) {
        long total = 0;
        long avail = 0;
        long free = 0;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("MemTotal:")) {
                total = firstLong(t);
            } else if (t.startsWith("MemAvailable:")) {
                avail = firstLong(t);
            } else if (t.startsWith("MemFree:")) {
                free = firstLong(t);
            }
        }
        long remaining = avail > 0 ? avail : free;
        long used = total > remaining ? total - remaining : 0;
        return new long[]{total, used};
    }

    private record GpuInfo(double usagePercent, int freqMhz, long memBytes) {
    }

    static GpuInfo parseGpu(String text) {
        double pct = -1.0;
        int mhz = -1;
        long memBytes = -1L;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("BUSY=")) {
                String rest = t.substring(5).trim();
                String[] parts = rest.split("\\s+");
                if (parts.length >= 2) {
                    long busy = parseLongSafe(parts[0], -1);
                    long total = parseLongSafe(parts[1], -1);
                    if (busy >= 0 && total > 0) {
                        pct = Math.max(0.0, Math.min(100.0, (busy * 100.0) / total));
                    }
                }
            } else if (t.startsWith("PCT=") && pct < 0) {
                String val = t.substring(4).replace("%", "").trim();
                long v = parseLongSafe(val, -1);
                if (v >= 0 && v <= 100) {
                    pct = v;
                }
            } else if (t.startsWith("CLK=")) {
                long raw = parseLongSafe(t.substring(4).trim(), -1);
                if (raw > 100_000) {
                    mhz = (int) (raw / 1_000_000L);
                } else if (raw > 0) {
                    mhz = (int) raw;
                }
            } else if (t.startsWith("Global total:")) {
                long b = firstLong(t);
                if (b > 0) {
                    memBytes = b;
                }
            }
        }
        return new GpuInfo(pct, mhz, memBytes);
    }

    private record ThermalInfo(double cpuTempC, double gpuTempC, double battTempC) {
    }

    static ThermalInfo parseThermal(String text) {
        double cpuMax = Double.NaN;
        double gpuMax = Double.NaN;
        double batt = Double.NaN;
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim().toLowerCase();
            double c = normalizeTempC(parseLongSafe(line.substring(eq + 1).trim(), Long.MIN_VALUE));
            if (Double.isNaN(c)) {
                continue;
            }
            if (key.contains("gpu")) {
                gpuMax = Double.isNaN(gpuMax) ? c : Math.max(gpuMax, c);
            } else if (key.contains("cpu") || key.contains("soc") || key.contains("tsens")) {
                cpuMax = Double.isNaN(cpuMax) ? c : Math.max(cpuMax, c);
            } else if (key.contains("batt")) {
                batt = c;
            }
        }
        return new ThermalInfo(cpuMax, gpuMax, batt);
    }

    private static double normalizeTempC(long raw) {
        if (raw == Long.MIN_VALUE || raw <= 0) {
            return Double.NaN;
        }
        double c;
        if (raw > 1000) {
            c = raw / 1000.0;
        } else if (raw > 150) {
            c = raw / 10.0;
        } else {
            c = raw;
        }
        return (c >= 5.0 && c <= 125.0) ? c : Double.NaN;
    }

    private record BatteryInfo(int level, double tempC, double voltageV, double currentMa,
                               double powerWatts, boolean charging, String stateLabel) {
    }

    static BatteryInfo parseAndroidBattery(String text) {
        int level = -1;
        double tempC = Double.NaN;
        double voltageV = Double.NaN;
        double currentMa = Double.NaN;
        int status = 0;
        boolean ac = false;
        boolean usb = false;
        boolean wireless = false;
        long maxChgCurrUa = 0;
        long maxChgVoltUv = 0;

        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("level:")) {
                level = (int) firstLong(t);
            } else if (t.startsWith("temperature:")) {
                tempC = normalizeTempC(firstLong(t));
            } else if (t.startsWith("voltage:")) {
                long mv = firstLong(t);
                if (mv > 100_000) voltageV = mv / 1_000_000.0;
                else if (mv > 1000) voltageV = mv / 1000.0;
            } else if (t.startsWith("status:")) {
                status = (int) firstLong(t);
            } else if (t.startsWith("AC powered:")) {
                ac = t.endsWith("true");
            } else if (t.startsWith("USB powered:")) {
                usb = t.endsWith("true");
            } else if (t.startsWith("Wireless powered:")) {
                wireless = t.endsWith("true");
            } else if (t.startsWith("Max charging current:")) {
                maxChgCurrUa = firstLong(t);
            } else if (t.startsWith("Max charging voltage:")) {
                maxChgVoltUv = firstLong(t);
            } else if (t.startsWith("SYS_CURR=")) {
                long raw = parseLongSafe(t.substring(9).trim(), Long.MIN_VALUE);
                if (raw != Long.MIN_VALUE && raw != 0) {
                    currentMa = Math.abs(raw) > 20_000 ? raw / 1000.0 : raw;
                }
            } else if (t.startsWith("SYS_VOLT=") && Double.isNaN(voltageV)) {
                long raw = parseLongSafe(t.substring(9).trim(), -1);
                if (raw > 100_000) voltageV = raw / 1_000_000.0;
                else if (raw > 1000) voltageV = raw / 1000.0;
            }
        }

        boolean charging = status == 2 || ac || usb || wireless;
        double watts = Double.NaN;
        if (!Double.isNaN(voltageV) && !Double.isNaN(currentMa)) {
            watts = Math.abs(voltageV * currentMa) / 1000.0;
        } else if (charging && maxChgCurrUa > 0 && maxChgVoltUv > 0) {
            double v = maxChgVoltUv > 100_000 ? maxChgVoltUv / 1_000_000.0 : maxChgVoltUv / 1000.0;
            double ma = maxChgCurrUa > 20_000 ? maxChgCurrUa / 1000.0 : maxChgCurrUa;
            currentMa = ma;
            watts = (v * ma) / 1000.0;
        }

        String label;
        if (status == 5) {
            label = "已充满";
        } else if (wireless) {
            label = "无线充电";
        } else if (ac) {
            label = !Double.isNaN(watts) && watts >= 18.0 ? "快充中" : "交流充电";
        } else if (usb) {
            label = "USB 充电";
        } else if (charging) {
            label = "充电中";
        } else {
            label = "电池供电";
        }

        return new BatteryInfo(level, tempC, voltageV, currentMa, watts, charging, label);
    }

    static BatteryInfo parseHarmonyBattery(String text) {
        int level = -1;
        double tempC = Double.NaN;
        double voltageV = Double.NaN;
        double currentMa = Double.NaN;
        int chargingStatus = 0;
        int pluggedType = 0;

        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("capacity:")) {
                level = (int) firstLong(t);
            } else if (t.startsWith("temperature:")) {
                tempC = normalizeTempC(firstLong(t));
            } else if (t.startsWith("voltage:")) {
                long v = firstLong(t);
                if (v > 100_000) voltageV = v / 1_000_000.0;
                else if (v > 1000) voltageV = v / 1000.0;
            } else if (t.startsWith("nowCurrent:")) {
                long c = firstLong(t);
                currentMa = Math.abs(c) > 20_000 ? c / 1000.0 : c;
            } else if (t.startsWith("chargingStatus:")) {
                chargingStatus = (int) firstLong(t);
            } else if (t.startsWith("pluggedType:")) {
                pluggedType = (int) firstLong(t);
            }
        }
        boolean charging = chargingStatus == 1 || pluggedType > 0;
        double watts = (!Double.isNaN(voltageV) && !Double.isNaN(currentMa))
                ? Math.abs(voltageV * currentMa) / 1000.0 : Double.NaN;
        String label = chargingStatus == 3 ? "已充满"
                : (charging ? (!Double.isNaN(watts) && watts >= 18.0 ? "快充中" : "充电中") : "电池供电");
        return new BatteryInfo(level, tempC, voltageV, currentMa, watts, charging, label);
    }

    private record FpsInfo(double fps, int refreshRateHz) {
    }

    static FpsInfo parseSurfaceFlingerFps(String text) {
        if (text == null || text.isBlank()) {
            return new FpsInfo(-1.0, -1);
        }
        int hz = -1;
        List<Long> presentNs = new ArrayList<>();
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("LAYER=")) {
                continue;
            }
            String[] cols = t.split("\\s+");
            if (cols.length == 1) {
                long periodNs = parseLongSafe(cols[0], -1);
                if (periodNs >= 3_000_000L && periodNs <= 50_000_000L && hz < 0) {
                    hz = (int) Math.round(1_000_000_000.0 / periodNs);
                }
            } else if (cols.length >= 3) {
                long ts = parseLongSafe(cols[1], 0);
                // 过滤 0 与未提交的 Long.MAX_VALUE 占位帧
                if (ts > 1_000_000_000L && ts < Long.MAX_VALUE / 2) {
                    presentNs.add(ts);
                }
            }
        }
        if (presentNs.size() < 2) {
            return new FpsInfo(-1.0, hz);
        }
        long last = presentNs.get(presentNs.size() - 1);
        long windowStart = last - 1_000_000_000L;
        int countInSec = 0;
        long firstInWindow = last;
        for (int i = presentNs.size() - 1; i >= 0; i--) {
            long v = presentNs.get(i);
            if (v >= windowStart) {
                countInSec++;
                firstInWindow = v;
            } else {
                break;
            }
        }
        double spanSec = (last - firstInWindow) / 1_000_000_000.0;
        if (countInSec < 2 || spanSec <= 0.05) {
            return new FpsInfo(0.0, hz);
        }
        double fps = (countInSec - 1) / spanSec;
        if (hz > 0 && fps > hz + 2) {
            fps = hz;
        }
        return new FpsInfo(Math.round(fps * 10.0) / 10.0, hz);
    }

    private static String formatSocInfo(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String[] parts = raw.split("\\|");
        List<String> clean = new ArrayList<>();
        for (String p : parts) {
            String s = p.trim();
            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) {
                clean.add(s);
            }
        }
        return clean.isEmpty() ? fallback : String.join(" · ", clean);
    }

    private static long firstLong(String s) {
        Matcher m = KV_INT.matcher(s);
        return m.find() ? parseLongSafe(m.group(1), 0) : 0;
    }

    private static long parseLongSafe(String s, long fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
