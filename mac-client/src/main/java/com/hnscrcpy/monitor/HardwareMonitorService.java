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
 * 跨平台专业实时硬件与性能采样器：
 * - Android（ADB）：双通道流式采集（零 fork 极速内核读取 + 1s 专业逐帧 SurfaceFlinger / 前台 App PSS / Top 进程），
 *   低开销获取每核 CPU 负载与温控锁频、GPU 负载/显存/温度、SoC 热区温度、内存占用、电池电压/电流/实时功率、
 *   实时上下行网速、逐帧 FrameTime / Jank / BigJank 与实时帧率。
 * - HarmonyOS（HDC）：尽力采集每核 CPU 占用、内存占用、实时网速、电池电量/电压/电流/实时功率与电池温度。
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
              smx=$(cat "$c/cpufreq/scaling_max_freq" 2>/dev/null)
              echo "$n:$cur:$mx:$smx"
            done
            echo "@@MEM@@"
            head -n 4 /proc/meminfo 2>/dev/null
            echo "@@NET@@"
            cat /proc/net/dev 2>/dev/null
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
              dumpsys SurfaceFlinger --latency "$L" 2>/dev/null | tail -n 127
            fi
            echo "@@FGAPP@@"
            FG=$(dumpsys window 2>/dev/null | grep -m 1 -E 'mCurrentFocus|mFocusedApp' | sed -E 's/.* ([a-zA-Z0-9._]+)\\/[^ }]+.*/\\1/')
            echo "PKG=$FG"
            if [ -n "$FG" ]; then
              dumpsys meminfo "$FG" 2>/dev/null | grep -E 'TOTAL PSS:|TOTAL:|Native Heap|Graphics:' | head -n 6
            fi
            echo "@@TOP@@"
            top -n 1 -b -m 8 -o PID,RES,%CPU,ARGS 2>/dev/null | tail -n 10
            """;

    private static final String HARMONY_SAMPLE_SCRIPT = """
            echo "@@SOC@@"
            echo "$(param get const.product.model)|$(param get const.ohos.fullname)"
            echo "@@STAT@@"
            grep '^cpu' /proc/stat 2>/dev/null
            echo "@@MEM@@"
            head -n 4 /proc/meminfo 2>/dev/null
            echo "@@NET@@"
            cat /proc/net/dev 2>/dev/null
            echo "@@BATTERY@@"
            hidumper -s 3302 -a -i 2>/dev/null | head -n 28
            """;

    /**
     * 零 fork 极速内核流式采集脚本（Android，0.5–20 Hz）：
     * 一次性探测热区与硬件最高主频；循环内纯 mksh 内置 read 重定向读取 /proc/stat、cpufreq(含 scaling_max_freq 降频检测)、
     * /proc/meminfo、/proc/net/dev、gpubusy 与热区（每帧 ~4ms），绝不阻塞高频曲线。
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
                smx=""
                read cur < "/sys/devices/system/cpu/cpu$n/cpufreq/scaling_cur_freq" 2>/dev/null
                read smx < "/sys/devices/system/cpu/cpu$n/cpufreq/scaling_max_freq" 2>/dev/null
                echo "$n:$cur:$mx:$smx"
              done
              echo "@@MEM@@"
              i=0
              while [ $i -lt 4 ] && read l; do
                echo "$l"
                i=$((i + 1))
              done < /proc/meminfo
              echo "@@NET@@"
              while read l; do
                case "$l" in *wlan*|*rmnet*|*eth*) echo "$l" ;; esac
              done < /proc/net/dev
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

    /**
     * 独立专业遥测慢通道（Android，每 ~1.0s 刷新逐帧 SurfaceFlinger 127 帧环形队列、电池、前台 App；
     * 每 3 秒执行一次较重的 meminfo/top/gpu 显存采样，控制 ADB 自身 CPU 开销 <2%）。
     */
    private static final String ANDROID_SLOW_STREAM_SCRIPT = """
            HZ_LINE="$(dumpsys SurfaceFlinger --latency 2>/dev/null | head -n 1)"
            TICK=0
            LAST_FG=""
            while true; do
              echo "@@BATTERY@@"
              dumpsys battery 2>/dev/null | head -n 24
              echo "SYS_CURR=$(cat /sys/class/power_supply/battery/current_now /sys/class/power_supply/bms/current_now 2>/dev/null | head -n 1)"
              echo "SYS_VOLT=$(cat /sys/class/power_supply/battery/voltage_now /sys/class/power_supply/bms/voltage_now 2>/dev/null | head -n 1)"
              echo "@@FPS@@"
              echo "$HZ_LINE"
              L=$(dumpsys SurfaceFlinger --list 2>/dev/null | grep -E 'SurfaceView|Activity' | grep -v InputSink | tail -n 1 | sed -E 's/^RequestedLayerState\\{[^ ]+ ([^ ]+) parentId=.*/\\1/')
              if [ -n "$L" ]; then
                echo "LAYER=$L"
                dumpsys SurfaceFlinger --latency "$L" 2>/dev/null | tail -n 127
              fi
              if [ $((TICK % 3)) -eq 0 ]; then
                echo "@@GPU@@"
                dumpsys gpu 2>/dev/null | grep -m 1 'Global total:'
                echo "@@FGAPP@@"
                FG=$(dumpsys window 2>/dev/null | grep -m 1 -E 'mCurrentFocus|mFocusedApp' | sed -E 's/.* ([a-zA-Z0-9._]+)\\/[^ }]+.*/\\1/')
                [ -n "$FG" ] && LAST_FG="$FG"
                echo "PKG=$LAST_FG"
                if [ -n "$LAST_FG" ]; then
                  dumpsys meminfo "$LAST_FG" 2>/dev/null | grep -E 'TOTAL PSS:|TOTAL:|Native Heap|Graphics:' | head -n 6
                fi
                echo "@@TOP@@"
                top -n 1 -b -m 8 -o PID,RES,%CPU,ARGS 2>/dev/null | tail -n 10
              fi
              echo "@@END@@"
              TICK=$((TICK + 1))
              sleep 1.0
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
              echo "@@NET@@"
              while read l; do
                case "$l" in *wlan*|*rmnet*|*eth*) echo "$l" ;; esac
              done < /proc/net/dev
              echo "@@END@@"
              sleep __SLEEP_SEC__
            done
            """;

    private static final String HARMONY_SLOW_STREAM_SCRIPT = """
            while true; do
              echo "@@BATTERY@@"
              hidumper -s 3302 -a -i 2>/dev/null | head -n 28
              echo "@@END@@"
              sleep 1.8
            done
            """;

    private static final Pattern KV_INT = Pattern.compile("(-?\\d+)");

    private final Map<String, Map<String, long[]>> prevCpuBySerial = new ConcurrentHashMap<>();
    private final Map<String, long[]> prevNetBySerial = new ConcurrentHashMap<>();
    private final Map<String, Long> lastFrameTsBySerial = new ConcurrentHashMap<>();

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
     * 启动双通道高频专业流式采集（支持自定义刷新率 0.5–20 Hz）：
     * - 快通道：零 fork 纯内核 read（CPU/每核降频/GPU/热区/内存/网速），每帧 ~4ms；
     * - 慢通道（~1.0s）：独立后台采集逐帧 SurfaceFlinger FrameTime/Jank/FPS、电池功率、前台 App PSS 与 Top 进程。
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
        AtomicBoolean slowHasFreshFrames = new AtomicBoolean(false);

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
                            new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8), 8192)) {
                        StringBuilder block = new StringBuilder(4096);
                        String line;
                        while (!stopped.get() && (line = br.readLine()) != null) {
                            if ("@@END@@".equals(line.trim())) {
                                String payload = block.toString();
                                block.setLength(0);
                                long lastWatermark = lastFrameTsBySerial.getOrDefault(device.serial(), 0L);
                                long[] nextWatermark = new long[]{lastWatermark};
                                HardwareSnapshot parsed = device.isAndroid()
                                        ? parseAndroidSnapshot(device.serial(), payload, null, null, lastWatermark, nextWatermark)
                                        : parseHarmonySnapshot(device.serial(), payload, null, null);
                                if (nextWatermark[0] > lastWatermark) {
                                    lastFrameTsBySerial.put(device.serial(), nextWatermark[0]);
                                }
                                latestSlow[0] = mergeSlowFields(parsed, latestSlow[0], true);
                                if (!parsed.frameTimesMs().isEmpty() || parsed.jankCount() > 0 || parsed.bigJankCount() > 0) {
                                    slowHasFreshFrames.set(true);
                                }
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
                        Thread.sleep(1200);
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
                                Map<String, long[]> prevCpu = prevCpuBySerial.get(device.serial());
                                Map<String, long[]> curCpu = parseProcStat(section(payload, "STAT"));
                                if (!curCpu.isEmpty()) {
                                    prevCpuBySerial.put(device.serial(), curCpu);
                                }
                                long nowMs = System.currentTimeMillis();
                                long[] prevNet = prevNetBySerial.get(device.serial());
                                long[] curNet = parseNetTotals(section(payload, "NET"), nowMs);
                                if (curNet != null) {
                                    prevNetBySerial.put(device.serial(), curNet);
                                }
                                HardwareSnapshot fast = device.isAndroid()
                                        ? parseAndroidSnapshot(device.serial(), payload, prevCpu, prevNet, 0L, null)
                                        : parseHarmonySnapshot(device.serial(), payload, prevCpu, prevNet);
                                HardwareSnapshot slow = latestSlow[0];
                                boolean consumeFrames = slowHasFreshFrames.getAndSet(false);
                                HardwareSnapshot merged = mergeSlowFields(fast, slow != null ? slow : lastMerged, consumeFrames);
                                lastMerged = merged;
                                if (prevCpu != null) {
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

    /** 将快采帧与慢通道指标无缝融合；逐帧 frameTimesMs 与 Jank 计数只在慢通道新帧到达时消费一次，避免重复累计。 */
    private static HardwareSnapshot mergeSlowFields(HardwareSnapshot cur, HardwareSnapshot prev,
                                                    boolean consumeFrameBatch) {
        if (prev == null) {
            return cur;
        }
        List<Double> frameBatch = !cur.frameTimesMs().isEmpty()
                ? cur.frameTimesMs()
                : (consumeFrameBatch ? prev.frameTimesMs() : List.of());
        int janks = cur.jankCount() > 0 ? cur.jankCount() : (consumeFrameBatch ? prev.jankCount() : 0);
        int bigJanks = cur.bigJankCount() > 0 ? cur.bigJankCount() : (consumeFrameBatch ? prev.bigJankCount() : 0);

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
                cur.refreshRateHz() > 0 ? cur.refreshRateHz() : prev.refreshRateHz(),
                cur.frameTimeAvgMs() > 0 ? cur.frameTimeAvgMs() : prev.frameTimeAvgMs(),
                cur.frameTimeMaxMs() > 0 ? cur.frameTimeMaxMs() : prev.frameTimeMaxMs(),
                frameBatch,
                janks,
                bigJanks,
                !cur.foregroundPackage().isBlank() ? cur.foregroundPackage() : prev.foregroundPackage(),
                cur.appCpuPercent() >= 0 ? cur.appCpuPercent() : prev.appCpuPercent(),
                cur.appPssKb() > 0 ? cur.appPssKb() : prev.appPssKb(),
                cur.appNativeKb() > 0 ? cur.appNativeKb() : prev.appNativeKb(),
                cur.appGraphicsKb() > 0 ? cur.appGraphicsKb() : prev.appGraphicsKb(),
                cur.netRxKbps() >= 0 ? cur.netRxKbps() : prev.netRxKbps(),
                cur.netTxKbps() >= 0 ? cur.netTxKbps() : prev.netTxKbps(),
                cur.cores().isEmpty() ? prev.thermalThrottled() : cur.thermalThrottled(),
                cur.cores().isEmpty() ? prev.thermalThrottleDetail() : cur.thermalThrottleDetail(),
                !cur.topProcesses().isEmpty() ? cur.topProcesses() : prev.topProcesses()
        );
    }

    public Optional<HardwareSnapshot> sample(DeviceInfo device, AdbClient adb, HdcClient hdc) {
        if (device == null) {
            return Optional.empty();
        }
        try {
            if (device.isAndroid()) {
                if (adb == null) return Optional.empty();
                String out = adb.shell(device.serial(), ANDROID_SAMPLE_SCRIPT, 6);
                if (out == null || out.isBlank()) return Optional.empty();
                Map<String, long[]> prev = prevCpuBySerial.get(device.serial());
                Map<String, long[]> cur = parseProcStat(section(out, "STAT"));
                if (!cur.isEmpty()) prevCpuBySerial.put(device.serial(), cur);
                long[] prevNet = prevNetBySerial.get(device.serial());
                long[] curNet = parseNetTotals(section(out, "NET"), System.currentTimeMillis());
                if (curNet != null) prevNetBySerial.put(device.serial(), curNet);
                return Optional.of(parseAndroidSnapshot(device.serial(), out, prev, prevNet, 0L, null));
            } else {
                if (hdc == null) return Optional.empty();
                String out = hdc.shell(device.serial(), HARMONY_SAMPLE_SCRIPT, 6);
                if (out == null || out.isBlank()) return Optional.empty();
                Map<String, long[]> prev = prevCpuBySerial.get(device.serial());
                Map<String, long[]> cur = parseProcStat(section(out, "STAT"));
                if (!cur.isEmpty()) prevCpuBySerial.put(device.serial(), cur);
                long[] prevNet = prevNetBySerial.get(device.serial());
                long[] curNet = parseNetTotals(section(out, "NET"), System.currentTimeMillis());
                if (curNet != null) prevNetBySerial.put(device.serial(), curNet);
                return Optional.of(parseHarmonySnapshot(device.serial(), out, prev, prevNet));
            }
        } catch (Exception e) {
            log.debug("hardware sample failed for {}: {}", device.serial(), e.toString());
            return Optional.empty();
        }
    }

    public void resetHistory(String serial) {
        if (serial != null) {
            prevCpuBySerial.remove(serial);
            prevNetBySerial.remove(serial);
            lastFrameTsBySerial.remove(serial);
        }
    }

    // ==================== 纯解析函数（全量单测覆盖） ====================

    public static HardwareSnapshot parseAndroidSnapshot(String serial, String output,
                                                        Map<String, long[]> prevCpu) {
        return parseAndroidSnapshot(serial, output, prevCpu, null, 0L, null);
    }

    public static HardwareSnapshot parseAndroidSnapshot(String serial, String output,
                                                        Map<String, long[]> prevCpu,
                                                        long[] prevNet,
                                                        long prevFrameWatermarkNs,
                                                        long[] nextWatermarkOut) {
        long nowMs = System.currentTimeMillis();
        String socRaw = section(output, "SOC").trim();
        String socInfo = formatSocInfo(socRaw, "Android");

        Map<String, long[]> curCpu = parseProcStat(section(output, "STAT"));
        double totalCpu = computeDelta(prevCpu, curCpu, "cpu");

        Map<Integer, int[]> freqMap = parseCpuFreqs(section(output, "FREQ"));
        List<HardwareSnapshot.CoreStat> cores = buildCoreStats(prevCpu, curCpu, freqMap);
        ThrottleInfo throttle = detectThrottling(cores);

        long[] mem = parseMemInfo(section(output, "MEM"));
        double[] netSpeed = computeNetSpeedKbps(prevNet, parseNetTotals(section(output, "NET"), nowMs));
        GpuInfo gpu = parseGpu(section(output, "GPU"));
        ThermalInfo thermal = parseThermal(section(output, "THERMAL"));
        BatteryInfo batt = parseAndroidBattery(section(output, "BATTERY"));
        FpsInfo fps = parseSurfaceFlingerFps(section(output, "FPS"), prevFrameWatermarkNs, nextWatermarkOut);
        FgAppInfo fgApp = parseForegroundApp(section(output, "FGAPP"));
        List<HardwareSnapshot.ProcessStat> topProcs = parseTopProcesses(section(output, "TOP"));

        double appCpu = -1.0;
        if (!fgApp.pkg().isBlank()) {
            for (HardwareSnapshot.ProcessStat ps : topProcs) {
                if (ps.name().contains(fgApp.pkg()) || fgApp.pkg().contains(ps.name())) {
                    appCpu = ps.cpuPercent();
                    break;
                }
            }
        }

        double battTemp = !Double.isNaN(batt.tempC()) ? batt.tempC() : thermal.battTempC();

        return new HardwareSnapshot(
                serial,
                DevicePlatform.ANDROID,
                nowMs,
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
                fps.refreshRateHz(),
                fps.frameTimeAvgMs(),
                fps.frameTimeMaxMs(),
                fps.frameTimesMs(),
                fps.jankCount(),
                fps.bigJankCount(),
                fgApp.pkg(),
                appCpu,
                fgApp.totalPssKb(),
                fgApp.nativeKb(),
                fgApp.graphicsKb(),
                netSpeed[0],
                netSpeed[1],
                throttle.throttled(),
                throttle.detail(),
                topProcs
        );
    }

    public static HardwareSnapshot parseHarmonySnapshot(String serial, String output,
                                                        Map<String, long[]> prevCpu) {
        return parseHarmonySnapshot(serial, output, prevCpu, null);
    }

    public static HardwareSnapshot parseHarmonySnapshot(String serial, String output,
                                                        Map<String, long[]> prevCpu,
                                                        long[] prevNet) {
        long nowMs = System.currentTimeMillis();
        String socRaw = section(output, "SOC").trim();
        String socInfo = formatSocInfo(socRaw, "HarmonyOS");

        Map<String, long[]> curCpu = parseProcStat(section(output, "STAT"));
        double totalCpu = computeDelta(prevCpu, curCpu, "cpu");
        List<HardwareSnapshot.CoreStat> cores = buildCoreStats(prevCpu, curCpu, Map.of());

        long[] mem = parseMemInfo(section(output, "MEM"));
        double[] netSpeed = computeNetSpeedKbps(prevNet, parseNetTotals(section(output, "NET"), nowMs));
        BatteryInfo batt = parseHarmonyBattery(section(output, "BATTERY"));

        return new HardwareSnapshot(
                serial,
                DevicePlatform.HARMONY,
                nowMs,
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
                -1,
                -1.0,
                -1.0,
                List.of(),
                0,
                0,
                "",
                -1.0,
                -1L,
                -1L,
                -1L,
                netSpeed[0],
                netSpeed[1],
                false,
                "",
                List.of()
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
                    int smx = p.length >= 4 ? (int) parseLongSafe(p[3], max) : max;
                    if (smx <= 0) smx = max;
                    map.put(idx, new int[]{cur, max, smx});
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
                if (idx >= 0) seen.put(idx, Boolean.TRUE);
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
            int[] f = freqMap.getOrDefault(idx, new int[]{0, 0, 0});
            list.add(new HardwareSnapshot.CoreStat(idx, pct, f[0], f[1], f[2]));
        }
        return list;
    }

    private record ThrottleInfo(boolean throttled, String detail) {
    }

    private static ThrottleInfo detectThrottling(List<HardwareSnapshot.CoreStat> cores) {
        List<String> parts = new ArrayList<>();
        for (HardwareSnapshot.CoreStat c : cores) {
            if (c.isThrottled()) {
                parts.add(String.format("Core %d 限频 %.2f/%.2fGHz",
                        c.index(), c.scalingMaxKhz() / 1_000_000.0, c.maxFreqKhz() / 1_000_000.0));
            }
        }
        if (parts.isEmpty()) {
            return new ThrottleInfo(false, "");
        }
        return new ThrottleInfo(true, String.join(" · ", parts.subList(0, Math.min(2, parts.size()))));
    }

    /** 解析 /proc/net/dev 中的 wlan/rmnet/eth 累计收发字节：[rxBytes, txBytes, timestampMs]。 */
    static long[] parseNetTotals(String text, long nowMs) {
        if (text == null || text.isBlank()) {
            return null;
        }
        long rx = 0;
        long tx = 0;
        boolean found = false;
        for (String line : text.split("\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String iface = line.substring(0, colon).trim().toLowerCase();
            if (!iface.startsWith("wlan") && !iface.startsWith("rmnet") && !iface.startsWith("eth")) {
                continue;
            }
            String[] cols = line.substring(colon + 1).trim().split("\\s+");
            if (cols.length >= 9) {
                rx += parseLongSafe(cols[0], 0);
                tx += parseLongSafe(cols[8], 0);
                found = true;
            }
        }
        return found ? new long[]{rx, tx, nowMs} : null;
    }

    static double[] computeNetSpeedKbps(long[] prev, long[] cur) {
        if (prev == null || cur == null) {
            return new double[]{-1.0, -1.0};
        }
        long dtMs = cur[2] - prev[2];
        if (dtMs <= 20) {
            return new double[]{-1.0, -1.0};
        }
        double sec = dtMs / 1000.0;
        double rxKbps = Math.max(0.0, (cur[0] - prev[0]) / 1024.0 / sec);
        double txKbps = Math.max(0.0, (cur[1] - prev[1]) / 1024.0 / sec);
        return new double[]{Math.round(rxKbps * 10.0) / 10.0, Math.round(txKbps * 10.0) / 10.0};
    }

    private static long[] parseMemInfo(String text) {
        long total = 0;
        long avail = 0;
        long free = 0;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("MemTotal:")) total = firstLong(t);
            else if (t.startsWith("MemAvailable:")) avail = firstLong(t);
            else if (t.startsWith("MemFree:")) free = firstLong(t);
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
                if (v >= 0 && v <= 100) pct = v;
            } else if (t.startsWith("CLK=")) {
                long raw = parseLongSafe(t.substring(4).trim(), -1);
                if (raw > 100_000) mhz = (int) (raw / 1_000_000L);
                else if (raw > 0) mhz = (int) raw;
            } else if (t.startsWith("Global total:")) {
                long b = firstLong(t);
                if (b > 0) memBytes = b;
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
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim().toLowerCase();
            double c = normalizeTempC(parseLongSafe(line.substring(eq + 1).trim(), Long.MIN_VALUE));
            if (Double.isNaN(c)) continue;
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
        if (raw == Long.MIN_VALUE || raw <= 0) return Double.NaN;
        double c;
        if (raw > 1000) c = raw / 1000.0;
        else if (raw > 150) c = raw / 10.0;
        else c = raw;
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
            if (t.startsWith("level:")) level = (int) firstLong(t);
            else if (t.startsWith("temperature:")) tempC = normalizeTempC(firstLong(t));
            else if (t.startsWith("voltage:")) {
                long mv = firstLong(t);
                if (mv > 100_000) voltageV = mv / 1_000_000.0;
                else if (mv > 1000) voltageV = mv / 1000.0;
            } else if (t.startsWith("status:")) status = (int) firstLong(t);
            else if (t.startsWith("AC powered:")) ac = t.endsWith("true");
            else if (t.startsWith("USB powered:")) usb = t.endsWith("true");
            else if (t.startsWith("Wireless powered:")) wireless = t.endsWith("true");
            else if (t.startsWith("Max charging current:")) maxChgCurrUa = firstLong(t);
            else if (t.startsWith("Max charging voltage:")) maxChgVoltUv = firstLong(t);
            else if (t.startsWith("SYS_CURR=")) {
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
        if (status == 5) label = "已充满";
        else if (wireless) label = "无线充电";
        else if (ac) label = !Double.isNaN(watts) && watts >= 18.0 ? "快充中" : "交流充电";
        else if (usb) label = "USB 充电";
        else if (charging) label = "充电中";
        else label = "电池供电";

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
            if (t.startsWith("capacity:")) level = (int) firstLong(t);
            else if (t.startsWith("temperature:")) tempC = normalizeTempC(firstLong(t));
            else if (t.startsWith("voltage:")) {
                long v = firstLong(t);
                if (v > 100_000) voltageV = v / 1_000_000.0;
                else if (v > 1000) voltageV = v / 1000.0;
            } else if (t.startsWith("nowCurrent:")) {
                long c = firstLong(t);
                currentMa = Math.abs(c) > 20_000 ? c / 1000.0 : c;
            } else if (t.startsWith("chargingStatus:")) chargingStatus = (int) firstLong(t);
            else if (t.startsWith("pluggedType:")) pluggedType = (int) firstLong(t);
        }
        boolean charging = chargingStatus == 1 || pluggedType > 0;
        double watts = (!Double.isNaN(voltageV) && !Double.isNaN(currentMa))
                ? Math.abs(voltageV * currentMa) / 1000.0 : Double.NaN;
        String label = chargingStatus == 3 ? "已充满"
                : (charging ? (!Double.isNaN(watts) && watts >= 18.0 ? "快充中" : "充电中") : "电池供电");
        return new BatteryInfo(level, tempC, voltageV, currentMa, watts, charging, label);
    }

    record FpsInfo(double fps, int refreshRateHz, double frameTimeAvgMs, double frameTimeMaxMs,
                   List<Double> frameTimesMs, int jankCount, int bigJankCount) {
    }

    static FpsInfo parseSurfaceFlingerFps(String text) {
        return parseSurfaceFlingerFps(text, 0L, null);
    }

    /**
     * 高精度 SurfaceFlinger 逐帧解析：
     * 通过 prevWatermarkNs 去重相邻采样窗口的帧时间戳，精准产出单帧耗时（ms）、平均/峰值帧耗时与 PerfDog 标准 Jank/BigJank。
     */
    static FpsInfo parseSurfaceFlingerFps(String text, long prevWatermarkNs, long[] nextWatermarkOut) {
        if (text == null || text.isBlank()) {
            return new FpsInfo(-1.0, -1, -1.0, -1.0, List.of(), 0, 0);
        }
        int hz = -1;
        List<Long> presentNs = new ArrayList<>();
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("LAYER=")) continue;
            String[] cols = t.split("\\s+");
            if (cols.length == 1) {
                long periodNs = parseLongSafe(cols[0], -1);
                if (periodNs >= 3_000_000L && periodNs <= 50_000_000L && hz < 0) {
                    hz = (int) Math.round(1_000_000_000.0 / periodNs);
                }
            } else if (cols.length >= 3) {
                long ts = parseLongSafe(cols[1], 0);
                if (ts > 1_000_000_000L && ts < Long.MAX_VALUE / 2) {
                    presentNs.add(ts);
                }
            }
        }
        if (presentNs.size() < 2) {
            return new FpsInfo(-1.0, hz, -1.0, -1.0, List.of(), 0, 0);
        }
        presentNs.sort(Comparator.naturalOrder());
        long latestTs = presentNs.get(presentNs.size() - 1);
        if (nextWatermarkOut != null && nextWatermarkOut.length > 0) {
            nextWatermarkOut[0] = latestTs;
        }

        // 计算最近 1 秒实时 FPS
        long windowStart = latestTs - 1_000_000_000L;
        int countInSec = 0;
        long firstInWindow = latestTs;
        for (int i = presentNs.size() - 1; i >= 0; i--) {
            long v = presentNs.get(i);
            if (v >= windowStart) {
                countInSec++;
                firstInWindow = v;
            } else {
                break;
            }
        }
        double fps = 0.0;
        double spanSec = (latestTs - firstInWindow) / 1_000_000_000.0;
        if (countInSec >= 2 && spanSec > 0.05) {
            fps = (countInSec - 1) / spanSec;
            if (hz > 0 && fps > hz + 2) fps = hz;
            fps = Math.round(fps * 10.0) / 10.0;
        }

        // 提取去重后的逐帧耗时（ms）
        List<Double> frameTimes = new ArrayList<>();
        double sumMs = 0.0;
        double maxMs = 0.0;
        for (int i = 1; i < presentNs.size(); i++) {
            long prevT = presentNs.get(i - 1);
            long curT = presentNs.get(i);
            if (prevWatermarkNs > 0 && curT <= prevWatermarkNs) {
                continue;
            }
            double dtMs = (curT - prevT) / 1_000_000.0;
            // 剔除 > 2000ms 的静止黑屏/切换间隔与 < 2ms 异常噪声
            if (dtMs >= 2.0 && dtMs <= 2000.0) {
                double rounded = Math.round(dtMs * 100.0) / 100.0;
                frameTimes.add(rounded);
                sumMs += rounded;
                if (rounded > maxMs) maxMs = rounded;
            }
        }

        // PerfDog 标准 Jank / BigJank 判定：
        // 单帧耗时 > 前 3 帧平均值的 2 倍 且 > 83.33ms（两帧电影帧）记 Jank；> 125ms 记 BigJank
        int janks = 0;
        int bigJanks = 0;
        for (int i = 0; i < frameTimes.size(); i++) {
            double ft = frameTimes.get(i);
            double prevAvg = 16.67;
            if (i >= 3) {
                prevAvg = (frameTimes.get(i - 1) + frameTimes.get(i - 2) + frameTimes.get(i - 3)) / 3.0;
            } else if (i > 0) {
                double s = 0;
                for (int k = 0; k < i; k++) s += frameTimes.get(k);
                prevAvg = s / i;
            }
            if (ft > prevAvg * 2.0) {
                if (ft > 125.0) {
                    bigJanks++;
                    janks++;
                } else if (ft > 83.33) {
                    janks++;
                }
            }
        }
        double avgMs = frameTimes.isEmpty() ? (fps > 0 ? Math.round((1000.0 / fps) * 100.0) / 100.0 : -1.0)
                : Math.round((sumMs / frameTimes.size()) * 100.0) / 100.0;
        return new FpsInfo(fps, hz, avgMs, maxMs > 0 ? maxMs : avgMs, frameTimes, janks, bigJanks);
    }

    private record FgAppInfo(String pkg, long totalPssKb, long nativeKb, long graphicsKb) {
    }

    static FgAppInfo parseForegroundApp(String text) {
        if (text == null || text.isBlank()) {
            return new FgAppInfo("", -1L, -1L, -1L);
        }
        String pkg = "";
        long pss = -1L;
        long nativeKb = -1L;
        long graphicsKb = -1L;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("PKG=")) {
                String candidate = t.substring(4).trim();
                if (candidate.matches("[a-zA-Z0-9._]+") && candidate.contains(".")) {
                    pkg = candidate;
                }
            } else if (t.startsWith("TOTAL PSS:") || t.startsWith("TOTAL:")) {
                long v = firstLong(t);
                if (v > 0 && pss < 0) pss = v;
            } else if (t.startsWith("Native Heap")) {
                long v = firstLong(t);
                if (v > 0 && nativeKb < 0) nativeKb = v;
            } else if (t.startsWith("Graphics:")) {
                long v = firstLong(t);
                if (v > 0 && graphicsKb < 0) graphicsKb = v;
            }
        }
        return new FgAppInfo(pkg, pss, nativeKb, graphicsKb);
    }

    static List<HardwareSnapshot.ProcessStat> parseTopProcesses(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<HardwareSnapshot.ProcessStat> list = new ArrayList<>();
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("PID") || t.startsWith("Tasks:") || t.startsWith("Mem:")) {
                continue;
            }
            String[] cols = t.split("\\s+", 4);
            if (cols.length < 4) continue;
            int pid = (int) parseLongSafe(cols[0], -1);
            if (pid <= 0) continue;
            long rssKb = parseSizeToKb(cols[1]);
            double cpu = parseDoubleSafe(cols[2].replace("%", ""), -1.0);
            if (cpu < 0) continue;
            String name = cols[3].trim();
            int sp = name.indexOf(' ');
            if (sp > 0) name = name.substring(0, sp);
            int slash = name.lastIndexOf('/');
            if (slash >= 0 && slash < name.length() - 1) name = name.substring(slash + 1);
            list.add(new HardwareSnapshot.ProcessStat(pid, name, Math.round(cpu * 10.0) / 10.0, rssKb));
        }
        list.sort(Comparator.comparingDouble(HardwareSnapshot.ProcessStat::cpuPercent).reversed());
        return list.size() > 10 ? list.subList(0, 10) : list;
    }

    private static long parseSizeToKb(String raw) {
        if (raw == null || raw.isBlank()) return 0;
        String s = raw.trim().toUpperCase();
        try {
            if (s.endsWith("G")) return (long) (Double.parseDouble(s.substring(0, s.length() - 1)) * 1024 * 1024);
            if (s.endsWith("M")) return (long) (Double.parseDouble(s.substring(0, s.length() - 1)) * 1024);
            if (s.endsWith("K")) return (long) Double.parseDouble(s.substring(0, s.length() - 1));
            return (long) Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String formatSocInfo(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        String[] parts = raw.split("\\|");
        List<String> clean = new ArrayList<>();
        for (String p : parts) {
            String s = p.trim();
            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) clean.add(s);
        }
        return clean.isEmpty() ? fallback : String.join(" · ", clean);
    }

    private static long firstLong(String s) {
        Matcher m = KV_INT.matcher(s);
        return m.find() ? parseLongSafe(m.group(1), 0) : 0;
    }

    private static long parseLongSafe(String s, long fallback) {
        if (s == null || s.isBlank()) return fallback;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseDoubleSafe(String s, double fallback) {
        if (s == null || s.isBlank()) return fallback;
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
