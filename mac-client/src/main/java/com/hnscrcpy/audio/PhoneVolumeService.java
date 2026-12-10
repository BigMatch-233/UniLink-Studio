package com.hnscrcpy.audio;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 跨平台手机实际媒体音量读取与「一键完全静音 (0)」服务（纯 Mac 端实现，无需改动手机端伴侣 App）。
 * <ul>
 *   <li>Android：走 {@code adb shell cmd media_session volume --stream 3 --get / --set 0}（兜底 {@code dumpsys audio}）；</li>
 *   <li>HarmonyOS：走 {@code hdc shell hidumper -s 3009 -a '-v'} 解析媒体流实际音量，
 *       一键静音走单次片上批量 {@code uinput -K -d 17 -u 17}，绝不中断正在运行的传声服务。</li>
 * </ul>
 */
public final class PhoneVolumeService {

    private static final Logger log = LoggerFactory.getLogger(PhoneVolumeService.class);

    public record VolumeState(int current, int max, boolean muted) {
        public boolean isZero() {
            return muted || current <= 0;
        }

        public String badgeText() {
            if (isZero()) {
                return "🔇 手机静音 0/" + max;
            }
            return "📱 手机音量 " + current + "/" + max;
        }

        public String compactText() {
            if (isZero()) {
                return "🔇 0/" + max;
            }
            return "📱 " + current + "/" + max;
        }
    }

    // Android: "volume is 7 in range [0..15]"
    private static final Pattern ANDROID_MEDIA_SESSION = Pattern.compile(
            "volume\\s+is\\s+(\\d+)\\s+in\\s+range\\s+\\[\\d+\\.\\.(\\d+)]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ANDROID_DUMPSYS_MAX = Pattern.compile("Max:\\s*(\\d+)");
    private static final Pattern ANDROID_DUMPSYS_MUTED = Pattern.compile("Muted:\\s*(true|false)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANDROID_DUMPSYS_CUR_SPEAKER = Pattern.compile(
            "\\((?:speaker|earpiece|2)\\):\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANDROID_DUMPSYS_CUR_ANY = Pattern.compile(
            "Current:.*?\\):\\s*(\\d+)", Pattern.CASE_INSENSITIVE);

    // HarmonyOS hidumper -s 3009: 兼容 OpenHarmony 4 / HarmonyOS 5 / HarmonyOS 6 多种格式
    private static final Pattern HOS_VOLUME_KV = Pattern.compile(
            "(?:cur(?:rent)?\\s*volume|volume\\s*level|volume\\s*index|volume|level)\\s*[:=]\\s*(\\d+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HOS_MAX_KV = Pattern.compile(
            "(?:max\\s*volume(?:\\s*index)?|max\\s*level|maxVolume)\\s*[:=]\\s*(\\d+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HOS_MUTE_KV = Pattern.compile(
            "(?:is\\s*mute|isMute|mute)\\s*[:=]\\s*(true|false|1|0)",
            Pattern.CASE_INSENSITIVE);

    private static final int DEFAULT_MAX_VOLUME = 15;

    private PhoneVolumeService() {
    }

    /** 查询设备当前实际媒体音量；读取失败或离线返回 empty。 */
    public static Optional<VolumeState> queryVolume(DeviceInfo device, HdcClient hdc, AdbClient adb) {
        if (device == null) {
            return Optional.empty();
        }
        try {
            if (device.isAndroid()) {
                return queryAndroidVolume(device.serial(), adb);
            }
            return queryHarmonyVolume(device.serial(), hdc);
        } catch (RuntimeException e) {
            log.debug("queryVolume failed for {}: {}", device.serial(), e.toString());
            return Optional.empty();
        }
    }

    /**
     * 一键将手机媒体音量设为 0（完全静音）。
     * @param knownCurrent 已知的当前音量（未知传 -1），用于鸿蒙端精准计算按键步数。
     * @return 执行后尽量返回的最新音量状态
     */
    public static Optional<VolumeState> muteToZero(DeviceInfo device, HdcClient hdc, AdbClient adb, int knownCurrent) {
        if (device == null) {
            return Optional.empty();
        }
        try {
            if (device.isAndroid()) {
                return muteAndroidToZero(device.serial(), adb);
            }
            return muteHarmonyToZero(device.serial(), hdc, knownCurrent);
        } catch (RuntimeException e) {
            log.warn("muteToZero failed for {}: {}", device.serial(), e.toString());
            return Optional.empty();
        }
    }

    private static Optional<VolumeState> queryAndroidVolume(String serial, AdbClient adb) {
        if (adb == null) {
            return Optional.empty();
        }
        String out = adb.shell(serial, "cmd media_session volume --stream 3 --get", 5);
        Optional<VolumeState> parsed = parseAndroidVolume(out);
        if (parsed.isPresent()) {
            return parsed;
        }
        String dump = adb.shell(serial, "dumpsys audio", 8);
        return parseAndroidDumpsys(dump);
    }

    private static Optional<VolumeState> muteAndroidToZero(String serial, AdbClient adb) {
        if (adb == null) {
            return Optional.empty();
        }
        var res = adb.shellResult(serial, "cmd media_session volume --stream 3 --set 0", 6);
        if (!res.ok() || res.output().toLowerCase().contains("error")) {
            // 兜底：单次 shell 循环快速按音量减至 0
            adb.shell(serial, "i=0; while [ $i -lt 16 ]; do input keyevent 25; i=$((i+1)); done", 10);
        }
        return queryAndroidVolume(serial, adb)
                .or(() -> Optional.of(new VolumeState(0, DEFAULT_MAX_VOLUME, true)));
    }

    private static Optional<VolumeState> queryHarmonyVolume(String serial, HdcClient hdc) {
        if (hdc == null) {
            return Optional.empty();
        }
        String out = hdc.shell(serial, "hidumper -s 3009 -a '-v'", 6);
        Optional<VolumeState> parsed = parseHarmonyVolume(out);
        if (parsed.isPresent()) {
            return parsed;
        }
        String full = hdc.shell(serial, "hidumper -s 3009 -a '-a'", 8);
        parsed = parseHarmonyVolume(full);
        if (parsed.isEmpty() && log.isDebugEnabled() && !full.isBlank()) {
            String preview = full.length() > 600 ? full.substring(0, 600) : full;
            log.debug("unrecognized HarmonyOS hidumper 3009 volume output preview: {}", preview);
        }
        return parsed;
    }

    private static Optional<VolumeState> muteHarmonyToZero(String serial, HdcClient hdc, int knownCurrent) {
        if (hdc == null) {
            return Optional.empty();
        }
        Optional<VolumeState> curOpt = knownCurrent >= 0
                ? Optional.of(new VolumeState(knownCurrent, DEFAULT_MAX_VOLUME, knownCurrent == 0))
                : queryHarmonyVolume(serial, hdc);
        int cur = curOpt.map(VolumeState::current).orElse(-1);
        int max = curOpt.map(VolumeState::max).orElse(DEFAULT_MAX_VOLUME);
        if (cur == 0) {
            return Optional.of(new VolumeState(0, max, true));
        }
        int steps = (cur > 0 && cur <= 30) ? (cur + 1) : Math.max(16, max + 1);
        // 单次片上 shell 循环连按 KEY_VOLUME_DOWN(17)，不触碰 EntryAbility，不中断正在运行的传声服务
        String cmd = "i=0; while [ $i -lt " + steps + " ]; do uinput -K -d 17 -u 17; i=$((i+1)); done";
        hdc.shell(serial, cmd, 10);
        return queryHarmonyVolume(serial, hdc)
                .or(() -> Optional.of(new VolumeState(0, max, true)));
    }

    // ---- 纯函数解析（包可见便于单测） ----

    static Optional<VolumeState> parseAndroidVolume(String output) {
        if (output == null || output.isBlank()) {
            return Optional.empty();
        }
        Matcher m = ANDROID_MEDIA_SESSION.matcher(output);
        if (m.find()) {
            int cur = Integer.parseInt(m.group(1));
            int max = Math.max(1, Integer.parseInt(m.group(2)));
            boolean muted = cur == 0 || output.toLowerCase().contains("muted");
            return Optional.of(new VolumeState(cur, max, muted));
        }
        return Optional.empty();
    }

    static Optional<VolumeState> parseAndroidDumpsys(String output) {
        if (output == null || output.isBlank()) {
            return Optional.empty();
        }
        int start = output.indexOf("- STREAM_MUSIC:");
        if (start < 0) {
            return Optional.empty();
        }
        int end = output.indexOf("\n- STREAM_", start + 15);
        String section = end > start ? output.substring(start, end)
                : output.substring(start, Math.min(output.length(), start + 1200));

        int max = DEFAULT_MAX_VOLUME;
        Matcher maxM = ANDROID_DUMPSYS_MAX.matcher(section);
        if (maxM.find()) {
            max = Math.max(1, Integer.parseInt(maxM.group(1)));
        }
        boolean muted = false;
        Matcher muteM = ANDROID_DUMPSYS_MUTED.matcher(section);
        if (muteM.find()) {
            muted = Boolean.parseBoolean(muteM.group(1));
        }
        Matcher spk = ANDROID_DUMPSYS_CUR_SPEAKER.matcher(section);
        if (spk.find()) {
            int cur = Integer.parseInt(spk.group(1));
            return Optional.of(new VolumeState(cur, max, muted || cur == 0));
        }
        Matcher any = ANDROID_DUMPSYS_CUR_ANY.matcher(section);
        if (any.find()) {
            int cur = Integer.parseInt(any.group(1));
            return Optional.of(new VolumeState(cur, max, muted || cur == 0));
        }
        return Optional.empty();
    }

    /**
     * 解析鸿蒙 {@code hidumper -s 3009} 输出中的媒体音量（STREAM_MUSIC / STREAM_MEDIA / MEDIA）。
     */
    static Optional<VolumeState> parseHarmonyVolume(String output) {
        if (output == null || output.isBlank()) {
            return Optional.empty();
        }
        String[] lines = output.split("\n");
        boolean inMusicBlock = false;
        int linesSinceMatch = 0;
        Integer foundVol = null;
        int foundMax = DEFAULT_MAX_VOLUME;
        Boolean foundMute = null;

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            String upper = line.toUpperCase();
            boolean mentionsMusic = upper.contains("STREAM_MUSIC")
                    || upper.contains("STREAM_MEDIA")
                    || upper.contains("AUDIO_STREAM_MUSIC")
                    || (upper.contains("MUSIC") && (upper.contains("STREAM") || upper.contains("VOLUME")));

            if (mentionsMusic) {
                inMusicBlock = true;
                linesSinceMatch = 0;
                // 单行里可能直接带 volume=7, mute=0
                Matcher vm = HOS_VOLUME_KV.matcher(line);
                if (vm.find()) {
                    foundVol = Integer.parseInt(vm.group(1));
                }
                Matcher mm = HOS_MAX_KV.matcher(line);
                if (mm.find()) {
                    foundMax = Math.max(1, Integer.parseInt(mm.group(1)));
                }
                Matcher mutM = HOS_MUTE_KV.matcher(line);
                if (mutM.find()) {
                    foundMute = parseBoolFlag(mutM.group(1));
                }
                if (foundVol != null && foundMute != null) {
                    return Optional.of(new VolumeState(foundVol, foundMax, foundMute || foundVol == 0));
                }
                continue;
            }

            if (inMusicBlock) {
                linesSinceMatch++;
                // 遇到另一个流类型块则结束当前块扫描
                if ((upper.contains("STREAM_") && !upper.contains("STREAM_MUSIC") && !upper.contains("STREAM_MEDIA"))
                        || linesSinceMatch > 14) {
                    if (foundVol != null) {
                        boolean m = Boolean.TRUE.equals(foundMute) || foundVol == 0;
                        return Optional.of(new VolumeState(foundVol, foundMax, m));
                    }
                    inMusicBlock = false;
                    foundMax = DEFAULT_MAX_VOLUME;
                    foundMute = null;
                    continue;
                }
                if (foundVol == null) {
                    Matcher vm = HOS_VOLUME_KV.matcher(line);
                    if (vm.find()) {
                        foundVol = Integer.parseInt(vm.group(1));
                    }
                }
                Matcher mm = HOS_MAX_KV.matcher(line);
                if (mm.find()) {
                    foundMax = Math.max(1, Integer.parseInt(mm.group(1)));
                }
                if (foundMute == null) {
                    Matcher mutM = HOS_MUTE_KV.matcher(line);
                    if (mutM.find()) {
                        foundMute = parseBoolFlag(mutM.group(1));
                    }
                }
                // 某些版本同时列出 "0: -96dB" 曲线前已经给出音量，拿到音量+静音即可提前返回
                if (foundVol != null && foundMute != null && linesSinceMatch >= 3) {
                    return Optional.of(new VolumeState(foundVol, foundMax, foundMute || foundVol == 0));
                }
            }
        }
        if (foundVol != null) {
            boolean m = Boolean.TRUE.equals(foundMute) || foundVol == 0;
            return Optional.of(new VolumeState(foundVol, foundMax, m));
        }
        return Optional.empty();
    }

    private static boolean parseBoolFlag(String raw) {
        String s = raw.trim().toLowerCase();
        return "true".equals(s) || "1".equals(s);
    }
}
