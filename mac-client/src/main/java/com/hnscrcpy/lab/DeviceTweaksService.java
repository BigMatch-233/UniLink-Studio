package com.hnscrcpy.lab;

import com.hnscrcpy.android.AndroidAppCatalog;
import com.hnscrcpy.android.AndroidAppMetadataCache;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 玩机与超级应用管家核心执行引擎（ADB 完整支持 + HDC 尽力适配）：
 * - 应用管家：安装 APK/HAP、列出应用（含停用态识别）、提取 APK 备份、appops 后台管控、安全卸载；
 * - 1–2 级安全微调：无级动画缩放、状态栏图标净化、黑白水墨屏、ADB 7 天永不过期、强制分屏/小窗、安全分辨率/DPI；
 * - 3 级高危实验室：受 {@link SystemPackageShield} 硬编码保护盾约束的可逆冻结/解冻、操作审计与一键回滚。
 */
public final class DeviceTweaksService {

    private static final Logger log = LoggerFactory.getLogger(DeviceTweaksService.class);
    private static final Pattern SIZE_PAT = Pattern.compile("(\\d+)x(\\d+)");
    private static final Pattern DENSITY_PAT = Pattern.compile("(\\d+)");

    public record ManagedApp(String packageName, String label, boolean systemApp, boolean disabled) {
        public String shortInitial() {
            if (label != null && !label.isBlank()) {
                return label.substring(0, 1).toUpperCase();
            }
            return packageName.isEmpty() ? "A" : packageName.substring(0, 1).toUpperCase();
        }
    }

    public record DisplayMetrics(int physicalW, int physicalH, int overrideW, int overrideH,
                                 int physicalDpi, int overrideDpi) {
        public int activeW() {
            return overrideW > 0 ? overrideW : physicalW;
        }

        public int activeH() {
            return overrideH > 0 ? overrideH : physicalH;
        }

        public int activeDpi() {
            return overrideDpi > 0 ? overrideDpi : physicalDpi;
        }

        public String summary() {
            String res = physicalW > 0 ? activeW() + "×" + activeH()
                    + (overrideW > 0 ? "（原 " + physicalW + "×" + physicalH + "）" : "（物理默认）")
                    : "未知";
            String dpi = physicalDpi > 0 ? activeDpi() + " DPI"
                    + (overrideDpi > 0 ? "（原 " + physicalDpi + "）" : "")
                    : "";
            return res + (dpi.isEmpty() ? "" : " · " + dpi);
        }
    }

    public record ActionResult(boolean ok, String message) {
    }

    public enum RebootMode {
        REBOOT("重启设备"),
        POWEROFF("关机"),
        RECOVERY("重启至 Recovery"),
        BOOTLOADER("重启至 Fastboot"),
        FASTBOOTD("重启至 Fastbootd"),
        EDL("重启至 EDL (9008)");

        public final String label;

        RebootMode(String label) {
            this.label = label;
        }
    }

    public record DeviceProfile(
            String brand, String model, String codename, String osVersion,
            String boardId, String cpuAbi, String storageInfo, String displayInfo,
            String uptime, String batteryInfo, String kernelVersion, String fingerprint) {
        public static DeviceProfile empty() {
            return new DeviceProfile("—", "—", "—", "—", "—", "—", "—", "—", "—", "—", "—", "—");
        }
    }

    public record FocusedApp(String packageName, String activity) {
        public boolean valid() {
            return packageName != null && !packageName.isBlank();
        }
    }

    public record GmsEntry(String name, String packageName) {
    }

    public static final List<GmsEntry> GMS_PACKAGES = List.of(
            new GmsEntry("Google Play 商店", "com.android.vending"),
            new GmsEntry("Google Play 服务", "com.google.android.gms"),
            new GmsEntry("Google 服务框架 (GSF)", "com.google.android.gsf"),
            new GmsEntry("Google 服务框架登录", "com.google.android.gsf.login"),
            new GmsEntry("Google 合作伙伴设置", "com.google.android.partnersetup"),
            new GmsEntry("Google 配置更新程序", "com.google.android.configupdater"),
            new GmsEntry("Google 备份传输", "com.google.android.backuptransport"),
            new GmsEntry("Google 应用搜索", "com.google.android.googlequicksearchbox"),
            new GmsEntry("Android System WebView", "com.google.android.webview"),
            new GmsEntry("Google 语音服务", "com.google.android.tts")
    );

    public record BatteryDetails(
            int level, double voltageV, double tempC, double currentMa, double powerW,
            String statusText, String healthText, String pluggedText, String rawText) {
        public static BatteryDetails empty(String msg) {
            return new BatteryDetails(-1, 0, 0, 0, 0, "—", "—", "—", msg);
        }

        public String summaryLine() {
            String lvl = level >= 0 ? level + "%" : "—";
            String v = voltageV > 0 ? String.format(Locale.US, "%.2fV", voltageV) : "—";
            String t = tempC != 0 ? String.format(Locale.US, "%.1f℃", tempC) : "—";
            String p = Math.abs(powerW) > 0.05 ? String.format(Locale.US, " · %.2fW", Math.abs(powerW)) : "";
            return "电量 " + lvl + " · 电压 " + v + " · 温度 " + t + p;
        }
    }

    public record TuningState(
            double fontScale, double windowScale, double transitionScale,
            double animatorScale, int screenTimeoutSec) {
        public static TuningState defaults() {
            return new TuningState(1.0, 1.0, 1.0, 1.0, 60);
        }
    }

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final LabOperationLog opLog;

    public DeviceTweaksService(LabOperationLog opLog) {
        this.opLog = opLog;
    }

    public LabOperationLog operationLog() {
        return opLog;
    }

    // ==================== 超级应用管家 ====================

    /** 安装 .apk（Android）或 .hap（HarmonyOS）。 */
    public ActionResult installPackage(DeviceInfo device, AdbClient adb, HdcClient hdc, Path pkgFile) {
        if (device == null || pkgFile == null || !Files.isRegularFile(pkgFile)) {
            return new ActionResult(false, "安装包文件不存在");
        }
        String fileName = pkgFile.getFileName().toString();
        if (device.isAndroid()) {
            if (adb == null) return new ActionResult(false, "ADB 不可用");
            if (!fileName.toLowerCase().endsWith(".apk")) {
                return new ActionResult(false, "安卓设备请拖入 .apk 安装包（当前为 " + fileName + "）");
            }
            String remote = "/data/local/tmp/unilink_install_" + System.currentTimeMillis() + ".apk";
            AdbClient.AdbResult push = adb.push(device.serial(), pkgFile, remote, 90);
            if (!push.ok()) {
                return new ActionResult(false, "推送 APK 失败: " + push.message());
            }
            String out = adb.shell(device.serial(), "pm install -r -t " + shellQuote(remote)
                    + "; rm -f " + shellQuote(remote), 90);
            boolean ok = out.contains("Success");
            return new ActionResult(ok, ok ? "✅ 已安装 " + fileName : "安装失败: " + out);
        } else {
            if (hdc == null) return new ActionResult(false, "HDC 不可用");
            if (!fileName.toLowerCase().endsWith(".hap")) {
                return new ActionResult(false, "鸿蒙设备请拖入已签名的 .hap 安装包（当前为 " + fileName + "）");
            }
            HdcClient.TconnResult res = hdc.installHap(device.serial(), pkgFile);
            return new ActionResult(res.ok(), res.ok() ? "✅ 已安装 " + fileName : "安装失败: " + res.message());
        }
    }

    /** 列出 Android 手机已安装应用（含系统/第三方/已冻结状态）。 */
    public List<ManagedApp> listAndroidApps(AdbClient adb, String serial) {
        if (adb == null || serial == null || serial.isBlank()) {
            return List.of();
        }
        // 复用 scrcpy 目录获取精准中文名，再结合 pm list packages -d / -s / -3 补全所有含已冻结的系统包
        List<AndroidAppCatalog.AppItem> catalog = AndroidAppCatalog.listApps(adb, serial);
        java.util.Map<String, String> labels = new java.util.HashMap<>();
        for (AndroidAppCatalog.AppItem it : catalog) {
            labels.put(it.packageName(), it.label());
            AndroidAppMetadataCache.rememberLabel(it.packageName(), it.label());
        }
        String pmOut = adb.shell(serial,
                "echo '@@USER@@'; pm list packages -3 2>/dev/null; "
                        + "echo '@@SYS@@'; pm list packages -s 2>/dev/null; "
                        + "echo '@@DIS@@'; pm list packages -d 2>/dev/null", 12);
        return parseManagedPackages(pmOut, labels);
    }

    static List<ManagedApp> parseManagedPackages(String pmOut, java.util.Map<String, String> labels) {
        Set<String> userPkgs = extractPkgSet(section(pmOut, "USER"));
        Set<String> sysPkgs = extractPkgSet(section(pmOut, "SYS"));
        Set<String> disPkgs = extractPkgSet(section(pmOut, "DIS"));

        Set<String> all = new HashSet<>();
        all.addAll(userPkgs);
        all.addAll(sysPkgs);
        all.addAll(disPkgs);

        List<ManagedApp> list = new ArrayList<>(all.size());
        for (String pkg : all) {
            boolean sys = sysPkgs.contains(pkg) && !userPkgs.contains(pkg);
            boolean dis = disPkgs.contains(pkg);
            String label = labels != null ? labels.get(pkg) : null;
            if (label == null || label.isBlank()) {
                label = AndroidAppMetadataCache.getCachedLabel(pkg);
            }
            if (label == null || label.isBlank()) {
                label = fallbackPkgLabel(pkg);
            }
            list.add(new ManagedApp(pkg, label, sys, dis));
        }
        list.sort(Comparator.comparing(ManagedApp::disabled).reversed()
                .thenComparing(ManagedApp::systemApp)
                .thenComparing(ManagedApp::label, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    /** 一键提取已安装 App 的原始 APK 到 ~/Downloads/UniLink/APKBackup/。 */
    public ActionResult extractApkBackup(AdbClient adb, String serial, ManagedApp app) {
        if (adb == null || app == null) {
            return new ActionResult(false, "参数无效");
        }
        String out = adb.shell(serial, "pm path " + shellQuote(app.packageName()), 8);
        String apkPath = parseFirstApkPath(out);
        if (apkPath == null) {
            return new ActionResult(false, "未找到 " + app.packageName() + " 的 APK 路径");
        }
        try {
            Path dir = Path.of(System.getProperty("user.home"), "Downloads", "UniLink", "APKBackup");
            Files.createDirectories(dir);
            String safeLabel = app.label().replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
            Path dest = dir.resolve(safeLabel + "-" + app.packageName() + ".apk");
            AdbClient.AdbResult r = adb.pull(serial, apkPath, dest);
            return new ActionResult(r.ok(), r.ok()
                    ? "✅ 已提取备份至 " + dest
                    : "提取失败: " + r.message());
        } catch (IOException e) {
            return new ActionResult(false, "创建备份目录失败: " + e.getMessage());
        }
    }

    static String parseFirstApkPath(String pmPathOutput) {
        if (pmPathOutput == null || pmPathOutput.isBlank()) {
            return null;
        }
        String first = null;
        for (String line : pmPathOutput.split("\n")) {
            String t = line.trim();
            if (t.startsWith("package:")) {
                String p = t.substring("package:".length()).trim();
                if (p.endsWith("base.apk")) {
                    return p;
                }
                if (first == null && !p.isEmpty()) {
                    first = p;
                }
            }
        }
        return first;
    }

    /** 第三方 App 后台管控（appops 限制/恢复后台运行）。 */
    public ActionResult setAppBackgroundRestricted(AdbClient adb, String serial, String pkg, boolean restrict) {
        if (adb == null || pkg == null || pkg.isBlank()) {
            return new ActionResult(false, "ADB 不可用");
        }
        String mode = restrict ? "ignore" : "allow";
        String q = shellQuote(pkg);
        adb.shell(serial,
                "cmd appops set " + q + " RUN_IN_BACKGROUND " + mode + " 2>/dev/null; "
                        + "cmd appops set " + q + " RUN_ANY_IN_BACKGROUND " + mode + " 2>/dev/null"
                        + (restrict ? "; am force-stop " + q : ""), 8);
        opLog.record(serial, "1级", restrict ? "限制应用后台" : "恢复应用后台", pkg,
                "cmd appops set " + q + " RUN_IN_BACKGROUND " + (restrict ? "allow" : "ignore")
                        + "; cmd appops set " + q + " RUN_ANY_IN_BACKGROUND " + (restrict ? "allow" : "ignore"));
        return new ActionResult(true, restrict
                ? "✅ 已限制 " + pkg + " 后台常驻并强停"
                : "✅ 已恢复 " + pkg + " 正常后台运行");
    }

    public ActionResult forceStopApp(AdbClient adb, String serial, String pkg) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        adb.shell(serial, "am force-stop " + shellQuote(pkg), 6);
        return new ActionResult(true, "✅ 已强行停止 " + pkg);
    }

    public ActionResult uninstallUserApp(AdbClient adb, String serial, ManagedApp app) {
        if (adb == null || app == null) return new ActionResult(false, "参数无效");
        Optional<String> blocked = SystemPackageShield.checkBlocked(app.packageName());
        if (blocked.isPresent()) {
            return new ActionResult(false, blocked.get());
        }
        if (app.systemApp()) {
            return new ActionResult(false, "系统预装应用请前往「3 级高危实验室」执行可逆冻结，不建议直接卸载");
        }
        String out = adb.shell(serial, "pm uninstall " + shellQuote(app.packageName()), 20);
        boolean ok = out.contains("Success");
        return new ActionResult(ok, ok ? "✅ 已卸载 " + app.label() : "卸载失败: " + out);
    }

    // ==================== 1–2 级安全微调 ====================

    public ActionResult setAnimationScale(AdbClient adb, String serial, double scale) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        String v = String.format(java.util.Locale.US, "%.2f", Math.max(0.0, Math.min(3.0, scale)));
        adb.shell(serial,
                "settings put global window_animation_scale " + v
                        + " && settings put global transition_animation_scale " + v
                        + " && settings put global animator_duration_scale " + v, 8);
        opLog.record(serial, "1级", "调整动画缩放为 " + v + "x", "animation_scale=" + v,
                "settings put global window_animation_scale 1.0 && settings put global transition_animation_scale 1.0 && settings put global animator_duration_scale 1.0");
        return new ActionResult(true, "✅ 系统动画速度已设为 " + v + "x（立即生效）");
    }

    public ActionResult setStatusBarBlacklist(AdbClient adb, String serial, List<String> hiddenIcons) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        if (hiddenIcons == null || hiddenIcons.isEmpty()) {
            adb.shell(serial, "settings delete secure icon_blacklist", 6);
            opLog.record(serial, "1级", "还原状态栏全部图标", "icon_blacklist", "");
            return new ActionResult(true, "✅ 已还原状态栏全部图标");
        }
        String csv = String.join(",", hiddenIcons);
        adb.shell(serial, "settings put secure icon_blacklist " + shellQuote(csv), 6);
        opLog.record(serial, "1级", "状态栏图标净化", csv, "settings delete secure icon_blacklist");
        return new ActionResult(true, "✅ 已隐藏状态栏图标: " + csv);
    }

    public ActionResult setMonochromeMode(AdbClient adb, String serial, boolean enable) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        if (enable) {
            adb.shell(serial,
                    "settings put secure accessibility_display_daltonizer_enabled 1"
                            + " && settings put secure accessibility_display_daltonizer 0", 6);
            opLog.record(serial, "1级", "开启黑白水墨屏模式", "daltonizer=0",
                    "settings put secure accessibility_display_daltonizer_enabled 0");
            return new ActionResult(true, "✅ 已开启黑白水墨屏阅读模式");
        } else {
            adb.shell(serial, "settings put secure accessibility_display_daltonizer_enabled 0", 6);
            opLog.record(serial, "1级", "关闭黑白水墨屏模式", "daltonizer=off", "");
            return new ActionResult(true, "✅ 已恢复全彩显示");
        }
    }

    public ActionResult setDisableAdb7DayRevoke(AdbClient adb, String serial, boolean neverExpire) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        String val = neverExpire ? "0" : "604800000";
        adb.shell(serial, "settings put global adb_allowed_connection_time " + val, 6);
        opLog.record(serial, "1级", neverExpire ? "解除 7 天 ADB 过期" : "恢复 7 天 ADB 过期",
                "adb_allowed_connection_time=" + val,
                "settings put global adb_allowed_connection_time 604800000");
        return new ActionResult(true, neverExpire
                ? "✅ 已解除 7 天无线调试授权自动过期"
                : "✅ 已恢复默认 7 天授权过期");
    }

    public ActionResult setForceMultiWindow(AdbClient adb, String serial, boolean enable) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        String v = enable ? "1" : "0";
        adb.shell(serial,
                "settings put global force_resizable_activities " + v
                        + " && settings put global enable_freeform_support " + v, 6);
        opLog.record(serial, "1级", enable ? "强制全局分屏与小窗" : "恢复默认分屏策略",
                "force_resizable=" + v,
                "settings put global force_resizable_activities 0 && settings put global enable_freeform_support 0");
        return new ActionResult(true, enable
                ? "✅ 已强制开启全局分屏与自由小窗支持"
                : "✅ 已恢复系统默认分屏策略");
    }

    public ActionResult setHideAdbNotify(AdbClient adb, String serial, boolean hide) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        String v = hide ? "0" : "1";
        adb.shell(serial, "settings put global adb_notify " + v + " 2>/dev/null; "
                + "settings put secure adb_notify " + v + " 2>/dev/null", 6);
        opLog.record(serial, "1级", hide ? "尝试隐藏调试常驻通知" : "恢复调试通知",
                "adb_notify=" + v,
                "settings put global adb_notify 1; settings put secure adb_notify 1");
        return new ActionResult(true, hide
                ? "✅ 已写入隐藏 ADB 调试提醒（部分定制 ROM 需在通知管理关闭对应通道）"
                : "✅ 已恢复 ADB 调试状态栏提醒");
    }

    public ActionResult resetAllSafeTweaks(AdbClient adb, String serial) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        adb.shell(serial,
                "settings put global window_animation_scale 1.0;"
                        + "settings put global transition_animation_scale 1.0;"
                        + "settings put global animator_duration_scale 1.0;"
                        + "settings delete secure icon_blacklist;"
                        + "settings put secure accessibility_display_daltonizer_enabled 0;"
                        + "settings put global force_resizable_activities 0;"
                        + "settings put global enable_freeform_support 0;"
                        + "wm size reset; wm density reset", 10);
        opLog.record(serial, "1级", "一键还原全部微调为出厂默认", "all_tweaks", "");
        return new ActionResult(true, "✅ 已全部还原为系统出厂默认显示与动画参数");
    }

    // ---- 2 级安全分辨率与 DPI（配合 UI 10 秒自动回滚防黑屏） ----

    public DisplayMetrics queryDisplayMetrics(AdbClient adb, String serial) {
        if (adb == null) {
            return new DisplayMetrics(0, 0, 0, 0, 0, 0);
        }
        String out = adb.shell(serial, "wm size; wm density", 6);
        return parseDisplayMetrics(out);
    }

    static DisplayMetrics parseDisplayMetrics(String out) {
        int pw = 0, ph = 0, ow = 0, oh = 0, pd = 0, od = 0;
        if (out == null) {
            return new DisplayMetrics(0, 0, 0, 0, 0, 0);
        }
        for (String raw : out.split("\n")) {
            String l = raw.trim();
            if (l.startsWith("Physical size:")) {
                Matcher m = SIZE_PAT.matcher(l);
                if (m.find()) {
                    pw = Integer.parseInt(m.group(1));
                    ph = Integer.parseInt(m.group(2));
                }
            } else if (l.startsWith("Override size:")) {
                Matcher m = SIZE_PAT.matcher(l);
                if (m.find()) {
                    ow = Integer.parseInt(m.group(1));
                    oh = Integer.parseInt(m.group(2));
                }
            } else if (l.startsWith("Physical density:")) {
                Matcher m = DENSITY_PAT.matcher(l);
                if (m.find()) {
                    pd = Integer.parseInt(m.group(1));
                }
            } else if (l.startsWith("Override density:")) {
                Matcher m = DENSITY_PAT.matcher(l);
                if (m.find()) {
                    od = Integer.parseInt(m.group(1));
                }
            }
        }
        return new DisplayMetrics(pw, ph, ow, oh, pd, od);
    }

    public ActionResult applyDisplayOverride(AdbClient adb, String serial, int width, int height, int dpi) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        if ((width > 0 && (width < 480 || width > 2560)) || (height > 0 && (height < 800 || height > 4400))) {
            return new ActionResult(false, "分辨率超出安全范围（宽 480~2560，高 800~4400）");
        }
        if (dpi > 0 && (dpi < 240 || dpi > 720)) {
            return new ActionResult(false, "DPI 超出安全范围（240~720）");
        }
        StringBuilder cmd = new StringBuilder();
        if (width > 0 && height > 0) {
            cmd.append("wm size ").append(width).append('x').append(height).append("; ");
        }
        if (dpi > 0) {
            cmd.append("wm density ").append(dpi);
        }
        if (cmd.isEmpty()) {
            return new ActionResult(false, "未指定有效的分辨率或 DPI");
        }
        adb.shell(serial, cmd.toString(), 6);
        opLog.record(serial, "2级", "修改分辨率/DPI",
                (width > 0 ? width + "x" + height : "默认尺寸") + " / " + (dpi > 0 ? dpi + " DPI" : "默认DPI"),
                "wm size reset; wm density reset");
        return new ActionResult(true, "✅ 已应用显示参数（10 秒内未确认将自动回滚）");
    }

    public ActionResult resetDisplayOverride(AdbClient adb, String serial) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        adb.shell(serial, "wm size reset; wm density reset", 6);
        opLog.record(serial, "2级", "恢复物理分辨率与 DPI", "wm reset", "");
        return new ActionResult(true, "✅ 已恢复手机物理默认分辨率与 DPI");
    }

    // ==================== 3 级高危实验室（硬编码保护盾 + 可逆冻结 + 一键回滚） ====================

    public ActionResult freezePackage(AdbClient adb, String serial, String packageName) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        Optional<String> blocked = SystemPackageShield.checkBlocked(packageName);
        if (blocked.isPresent()) {
            log.warn("SystemPackageShield blocked freeze attempt on {}", packageName);
            return new ActionResult(false, blocked.get());
        }
        String pkg = packageName.trim();
        String out = adb.shell(serial, "pm disable-user --user 0 " + shellQuote(pkg), 12);
        boolean ok = out.toLowerCase().contains("disabled") || out.contains("new state");
        if (ok) {
            opLog.record(serial, "3级高危", "冻结系统/预装应用", pkg, "pm enable " + shellQuote(pkg));
        }
        return new ActionResult(ok, ok
                ? "✅ 已安全冻结「" + pkg + "」（可随时在下方审计日志一键解冻恢复）"
                : "冻结失败: " + out);
    }

    public ActionResult unfreezePackage(AdbClient adb, String serial, String packageName) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        String pkg = packageName.trim();
        String out = adb.shell(serial, "pm enable " + shellQuote(pkg), 12);
        boolean ok = out.toLowerCase().contains("enabled") || out.contains("new state");
        if (ok) {
            opLog.record(serial, "3级恢复", "解冻恢复应用", pkg, "");
        }
        return new ActionResult(ok, ok ? "✅ 已解冻恢复「" + pkg + "」" : "解冻失败: " + out);
    }

    /** 执行某条审计日志对应的撤销/回滚命令。 */
    public ActionResult runUndoCommand(AdbClient adb, String serial, LabOperationLog.Entry entry) {
        if (adb == null || entry == null || !entry.hasUndo()) {
            return new ActionResult(false, "该记录没有可自动执行的撤销命令");
        }
        String out = adb.shell(serial, entry.undoCommand(), 15);
        opLog.record(serial, "回滚", "已撤销：" + entry.title(), entry.target(), "");
        return new ActionResult(true, "✅ 已执行还原（" + entry.target() + "）"
                + (out.isBlank() ? "" : " · " + out.lines().findFirst().orElse("")));
    }

    /** 一键解冻当前设备在审计日志中记录的全部 3 级冻结包。 */
    public ActionResult unfreezeAllRecorded(AdbClient adb, String serial) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        List<LabOperationLog.Entry> entries = opLog.loadRecent(200);
        Set<String> toEnable = new java.util.LinkedHashSet<>();
        for (var e : entries) {
            if (serial.equals(e.serial()) && "3级高危".equals(e.riskLevel())
                    && e.undoCommand().startsWith("pm enable ")) {
                toEnable.add(e.target());
            }
        }
        if (toEnable.isEmpty()) {
            return new ActionResult(true, "当前设备没有通过 UniLink 冻结的待恢复应用");
        }
        int ok = 0;
        for (String pkg : toEnable) {
            String out = adb.shell(serial, "pm enable " + shellQuote(pkg), 10);
            if (out.toLowerCase().contains("enabled") || out.contains("new state")) {
                ok++;
            }
        }
        opLog.record(serial, "3级恢复", "一键解冻全部已记录冻结包", ok + "/" + toEnable.size(), "");
        return new ActionResult(true, "✅ 已一键解冻恢复 " + ok + "/" + toEnable.size() + " 个应用");
    }

    private static Set<String> extractPkgSet(String text) {
        Set<String> set = new HashSet<>();
        if (text == null) return set;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("package:")) {
                String p = t.substring("package:".length()).trim();
                if (!p.isEmpty()) {
                    set.add(p);
                }
            }
        }
        return set;
    }

    private static String section(String output, String tag) {
        if (output == null) return "";
        String marker = "@@" + tag + "@@";
        int start = output.indexOf(marker);
        if (start < 0) return "";
        int bodyStart = output.indexOf('\n', start);
        if (bodyStart < 0) return "";
        int next = output.indexOf("\n@@", bodyStart);
        return next < 0 ? output.substring(bodyStart + 1) : output.substring(bodyStart + 1, next);
    }

    private static String fallbackPkgLabel(String pkg) {
        if (pkg == null || pkg.isBlank()) return "";
        int dot = pkg.lastIndexOf('.');
        return dot >= 0 && dot < pkg.length() - 1 ? pkg.substring(dot + 1) : pkg;
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    // ==================== 设备概览与快捷电源 ====================

    public DeviceProfile queryDeviceProfile(DeviceInfo device, AdbClient adb, HdcClient hdc) {
        if (device == null) return DeviceProfile.empty();
        if (device.isAndroid()) {
            if (adb == null) return DeviceProfile.empty();
            String script = "echo \"brand=$(getprop ro.product.brand)\";"
                    + "echo \"market=$(getprop ro.product.marketname)\";"
                    + "echo \"model=$(getprop ro.product.model)\";"
                    + "echo \"device=$(getprop ro.product.device)\";"
                    + "echo \"rel=$(getprop ro.build.version.release)\";"
                    + "echo \"sdk=$(getprop ro.build.version.sdk)\";"
                    + "echo \"board=$(getprop ro.serialno)\";"
                    + "echo \"abi=$(getprop ro.product.cpu.abi)\";"
                    + "echo \"fp=$(getprop ro.build.fingerprint)\";"
                    + "echo \"kernel=$(uname -r)\";"
                    + "echo \"uptime=$(cat /proc/uptime 2>/dev/null | cut -d' ' -f1)\";"
                    + "echo \"storage=$(df -h /data 2>/dev/null | tail -n 1)\";"
                    + "echo \"wm=$(wm size 2>/dev/null | tail -n 1) | $(wm density 2>/dev/null | tail -n 1)\";"
                    + "echo \"bat=$(dumpsys battery 2>/dev/null | grep -E 'level:|temperature:' | tr '\\n' ' ')\"";
            return parseAndroidProfile(adb.shell(device.serial(), script, 10));
        } else {
            if (hdc == null) return DeviceProfile.empty();
            String script = "echo \"brand=$(param get const.product.brand)\";"
                    + "echo \"market=$(param get const.product.name)\";"
                    + "echo \"model=$(param get const.product.model)\";"
                    + "echo \"os=$(param get const.product.software.version)\";"
                    + "echo \"api=$(param get const.ohos.apiversion)\";"
                    + "echo \"board=$(param get const.product.hardwareversion)\";"
                    + "echo \"abi=$(uname -m)\";"
                    + "echo \"kernel=$(uname -r)\";"
                    + "echo \"uptime=$(cat /proc/uptime 2>/dev/null | cut -d' ' -f1)\";"
                    + "echo \"storage=$(df -h /data 2>/dev/null | tail -n 1)\"";
            String base = hdc.shell(device.serial(), script, 10);
            String screen = hdc.shell(device.serial(), "hidumper -s RenderService -a screen", 8);
            String bat = hdc.shell(device.serial(), "hidumper -s 3302 -a -i", 8);
            return parseHarmonyProfile(base, screen, bat);
        }
    }

    static DeviceProfile parseAndroidProfile(String out) {
        Map<String, String> kv = parseKeyValues(out);
        String brand = cleanOrDash(kv.get("brand"));
        String market = kv.getOrDefault("market", "").trim();
        String modelRaw = kv.getOrDefault("model", "").trim();
        String model = !market.isEmpty() && !market.equals(modelRaw)
                ? market + " (" + modelRaw + ")"
                : cleanOrDash(modelRaw);
        String codename = cleanOrDash(kv.get("device"));
        String rel = kv.getOrDefault("rel", "").trim();
        String sdk = kv.getOrDefault("sdk", "").trim();
        String os = rel.isEmpty() ? "Android" : "Android " + rel + (sdk.isEmpty() ? "" : " (API " + sdk + ")");
        String board = cleanOrDash(kv.get("board"));
        String abi = cleanOrDash(kv.get("abi"));
        String storage = parseDfSummary(kv.get("storage"));
        String display = parseWmInline(kv.get("wm"));
        String uptime = formatUptimeSeconds(kv.get("uptime"));
        String bat = parseBatInline(kv.get("bat"));
        String kernel = cleanOrDash(kv.get("kernel"));
        String fp = cleanOrDash(kv.get("fp"));
        return new DeviceProfile(brand, model, codename, os, board, abi, storage, display, uptime, bat, kernel, fp);
    }

    static DeviceProfile parseHarmonyProfile(String baseOut, String screenOut, String batOut) {
        Map<String, String> kv = parseKeyValues(baseOut);
        String brand = cleanOrDash(kv.get("brand"));
        if ("—".equals(brand) || brand.contains("fail!")) brand = "HUAWEI";
        String market = cleanParam(kv.get("market"));
        String modelRaw = cleanParam(kv.get("model"));
        String model = !market.isEmpty() && !market.equals(modelRaw)
                ? market + " (" + modelRaw + ")"
                : cleanOrDash(modelRaw.isEmpty() ? market : modelRaw);
        String osRaw = cleanParam(kv.get("os"));
        String api = cleanParam(kv.get("api"));
        String os = (osRaw.isEmpty() ? "HarmonyOS" : osRaw) + (api.isEmpty() ? "" : " · API " + api);
        String board = cleanOrDash(cleanParam(kv.get("board")));
        String abi = cleanOrDash(kv.get("abi"));
        String storage = parseDfSummary(kv.get("storage"));
        String display = "—";
        if (screenOut != null) {
            Matcher m = Pattern.compile("activeMode:\\s*(\\d+x\\d+),\\s*refreshRate=(\\d+)").matcher(screenOut);
            if (m.find()) {
                display = m.group(1) + " @ " + m.group(2) + "Hz";
            }
        }
        String uptime = formatUptimeSeconds(kv.get("uptime"));
        BatteryDetails bd = parseHarmonyBattery(batOut);
        String bat = bd.level() >= 0 ? bd.level() + "% · " + String.format(Locale.US, "%.1f℃", bd.tempC()) : "—";
        String kernel = cleanOrDash(kv.get("kernel"));
        return new DeviceProfile(brand, model, cleanOrDash(modelRaw), os, board, abi, storage, display, uptime, bat, kernel, osRaw.isEmpty() ? "—" : osRaw);
    }

    public ActionResult rebootDevice(DeviceInfo device, AdbClient adb, HdcClient hdc, RebootMode mode) {
        if (device == null || mode == null) return new ActionResult(false, "请先选择在线设备");
        if (device.isAndroid()) {
            if (adb == null) return new ActionResult(false, "ADB 不可用");
            if (mode == RebootMode.POWEROFF) {
                adb.shell(device.serial(), "reboot -p", 8);
                return new ActionResult(true, "✅ 已向设备发送关机指令");
            }
            String arg = switch (mode) {
                case REBOOT -> "";
                case RECOVERY -> "recovery";
                case BOOTLOADER -> "bootloader";
                case FASTBOOTD -> "fastboot";
                case EDL -> "edl";
                case POWEROFF -> "";
            };
            AdbClient.AdbResult r = adb.reboot(device.serial(), arg);
            return new ActionResult(r.ok(), r.ok() ? "✅ 已发送「" + mode.label + "」指令" : "执行失败: " + r.message());
        } else {
            if (hdc == null) return new ActionResult(false, "HDC 不可用");
            return switch (mode) {
                case REBOOT -> {
                    hdc.shell(device.serial(), "reboot", 8);
                    yield new ActionResult(true, "✅ 已向鸿蒙设备发送重启指令");
                }
                case POWEROFF -> {
                    hdc.shell(device.serial(), "reboot shutdown", 8);
                    yield new ActionResult(true, "✅ 已向鸿蒙设备发送关机指令");
                }
                default -> new ActionResult(false, "鸿蒙 HDC 无线调试暂不支持 " + mode.label);
            };
        }
    }

    // ==================== 应用管家扩展（前台读取 / 拆分APK / GMS / 清除 / 恢复） ====================

    public FocusedApp queryFocusedApp(DeviceInfo device, AdbClient adb, HdcClient hdc) {
        if (device == null) return new FocusedApp("", "");
        if (device.isAndroid()) {
            if (adb == null) return new FocusedApp("", "");
            String out = adb.shell(device.serial(),
                    "dumpsys window displays 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | head -n 4; "
                            + "dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | head -n 2", 6);
            return parseFocusedApp(out);
        } else {
            if (hdc == null) return new FocusedApp("", "");
            String out = hdc.shell(device.serial(), "aa dump -a 2>/dev/null | grep -E 'bundle name|main name' | head -n 6", 6);
            String pkg = "";
            String act = "";
            for (String line : out.split("\n")) {
                String t = line.trim();
                if (pkg.isEmpty() && t.contains("bundle name")) {
                    pkg = t.replaceAll(".*\\[([^\\]]+)\\].*", "$1").trim();
                } else if (act.isEmpty() && t.contains("main name")) {
                    act = t.replaceAll(".*\\[([^\\]]+)\\].*", "$1").trim();
                }
            }
            return new FocusedApp(pkg, act);
        }
    }

    static FocusedApp parseFocusedApp(String out) {
        if (out == null || out.isBlank()) return new FocusedApp("", "");
        Pattern p = Pattern.compile("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/([a-zA-Z0-9_.$/]+)");
        for (String line : out.split("\n")) {
            if (line.contains("StatusBar") || line.contains("NotificationShade") || line.contains("null")) continue;
            Matcher m = p.matcher(line);
            if (m.find()) {
                return new FocusedApp(m.group(1), m.group(2));
            }
        }
        return new FocusedApp("", "");
    }

    public List<ManagedApp> listHarmonyApps(HdcClient hdc, String serial) {
        if (hdc == null || serial == null || serial.isBlank()) return List.of();
        String out = hdc.shell(serial, "bm dump -a", 12);
        List<ManagedApp> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : out.split("\n")) {
            String t = raw.trim();
            if (t.isEmpty() || t.startsWith("ID:") || !t.contains(".")) continue;
            if (seen.add(t)) {
                boolean sys = t.startsWith("com.ohos.") || t.startsWith("com.huawei.hmos.");
                list.add(new ManagedApp(t, fallbackPkgLabel(t), sys, false));
            }
        }
        list.sort(Comparator.comparing(ManagedApp::systemApp)
                .thenComparing(ManagedApp::packageName, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    /** 拆分 APK（多 APK 组合会话安装：pm install-create / write / commit）。 */
    public ActionResult installSplitApks(DeviceInfo device, AdbClient adb, List<Path> apkFiles) {
        if (device == null || !device.isAndroid() || adb == null) {
            return new ActionResult(false, "拆分 APK 安装仅支持 Android 设备");
        }
        if (apkFiles == null || apkFiles.isEmpty()) {
            return new ActionResult(false, "未选择任何 APK 文件");
        }
        if (apkFiles.size() == 1) {
            return installPackage(device, adb, null, apkFiles.get(0));
        }
        long totalBytes = 0;
        for (Path p : apkFiles) {
            try {
                totalBytes += Files.size(p);
            } catch (IOException e) {
                return new ActionResult(false, "读取文件失败: " + p.getFileName());
            }
        }
        String createOut = adb.shell(device.serial(), "pm install-create -r -t -S " + totalBytes, 15);
        Matcher m = Pattern.compile("\\[(\\d+)\\]").matcher(createOut);
        if (!m.find()) {
            return new ActionResult(false, "创建安装会话失败: " + createOut);
        }
        String sessionId = m.group(1);
        List<String> remotes = new ArrayList<>();
        try {
            int idx = 0;
            for (Path p : apkFiles) {
                String remote = "/data/local/tmp/unilink_split_" + sessionId + "_" + (idx++) + ".apk";
                AdbClient.AdbResult push = adb.push(device.serial(), p, remote, 90);
                if (!push.ok()) {
                    adb.shell(device.serial(), "pm install-abandon " + sessionId, 8);
                    return new ActionResult(false, "推送分包失败: " + p.getFileName());
                }
                remotes.add(remote);
                long sz = Files.size(p);
                String wOut = adb.shell(device.serial(),
                        "pm install-write -S " + sz + " " + sessionId + " split_" + idx + ".apk " + shellQuote(remote), 60);
                if (!wOut.toLowerCase().contains("success")) {
                    adb.shell(device.serial(), "pm install-abandon " + sessionId, 8);
                    return new ActionResult(false, "写入分包失败: " + wOut);
                }
            }
            String commitOut = adb.shell(device.serial(), "pm install-commit " + sessionId, 90);
            boolean ok = commitOut.contains("Success");
            return new ActionResult(ok, ok
                    ? "✅ 已完成拆分包组合安装（共 " + apkFiles.size() + " 个 APK）"
                    : "提交安装失败: " + commitOut);
        } catch (IOException e) {
            return new ActionResult(false, "安装异常: " + e.getMessage());
        } finally {
            if (!remotes.isEmpty()) {
                StringBuilder rm = new StringBuilder("rm -f");
                for (String r : remotes) rm.append(' ').append(shellQuote(r));
                adb.shell(device.serial(), rm.toString(), 8);
            }
        }
    }

    public ActionResult launchApp(DeviceInfo device, AdbClient adb, HdcClient hdc, String pkg) {
        if (device == null || pkg == null || pkg.isBlank()) return new ActionResult(false, "包名无效");
        if (device.isAndroid()) {
            if (adb == null) return new ActionResult(false, "ADB 不可用");
            String out = adb.shell(device.serial(),
                    "monkey -p " + shellQuote(pkg.trim()) + " -c android.intent.category.LAUNCHER 1 2>&1", 8);
            boolean ok = !out.toLowerCase().contains("no activities found");
            return new ActionResult(ok, ok ? "✅ 已尝试启动 " + pkg : "无法启动（该包可能没有桌面入口）");
        } else {
            if (hdc == null) return new ActionResult(false, "HDC 不可用");
            String out = hdc.shell(device.serial(),
                    "aa start -a EntryAbility -b " + shellQuote(pkg.trim()), 8);
            boolean ok = out.toLowerCase().contains("successfully") || !out.toLowerCase().contains("error");
            return new ActionResult(ok, ok ? "✅ 已发送启动指令: " + pkg : "启动失败: " + out);
        }
    }

    public ActionResult clearAppData(AdbClient adb, String serial, String pkg) {
        if (adb == null || pkg == null || pkg.isBlank()) return new ActionResult(false, "参数无效");
        Optional<String> blocked = SystemPackageShield.checkBlocked(pkg);
        if (blocked.isPresent()) return new ActionResult(false, blocked.get());
        String out = adb.shell(serial, "pm clear " + shellQuote(pkg.trim()), 15);
        boolean ok = out.contains("Success");
        return new ActionResult(ok, ok ? "✅ 已清除 " + pkg + " 的全部缓存与数据" : "清除失败: " + out);
    }

    public ActionResult uninstallKeepData(AdbClient adb, String serial, String pkg) {
        if (adb == null || pkg == null || pkg.isBlank()) return new ActionResult(false, "参数无效");
        Optional<String> blocked = SystemPackageShield.checkBlocked(pkg);
        if (blocked.isPresent()) return new ActionResult(false, blocked.get());
        String p = pkg.trim();
        String out = adb.shell(serial, "pm uninstall -k --user 0 " + shellQuote(p), 20);
        boolean ok = out.contains("Success");
        if (ok) {
            opLog.record(serial, "卸载", "保留数据卸载", p, "cmd package install-existing " + shellQuote(p));
        }
        return new ActionResult(ok, ok
                ? "✅ 已为当前用户保留数据卸载「" + p + "」（可用「恢复系统应用」还原）"
                : "卸载失败: " + out);
    }

    public ActionResult restoreSystemApp(AdbClient adb, String serial, String pkg) {
        if (adb == null || pkg == null || pkg.isBlank()) return new ActionResult(false, "参数无效");
        String p = pkg.trim();
        String out = adb.shell(serial,
                "cmd package install-existing " + shellQuote(p) + " 2>&1; pm enable " + shellQuote(p) + " 2>&1", 15);
        boolean ok = out.toLowerCase().contains("installed") || out.toLowerCase().contains("enabled") || out.contains("new state");
        if (ok) {
            opLog.record(serial, "恢复", "恢复系统应用", p, "");
        }
        return new ActionResult(ok, ok ? "✅ 已恢复系统应用「" + p + "」" : "恢复结果: " + out);
    }

    public String queryAppInfo(DeviceInfo device, AdbClient adb, HdcClient hdc, String pkg) {
        if (device == null || pkg == null || pkg.isBlank()) return "未选择设备或包名";
        if (device.isAndroid()) {
            if (adb == null) return "ADB 不可用";
            return adb.shell(device.serial(),
                    "dumpsys package " + shellQuote(pkg.trim())
                            + " | grep -E 'versionName|versionCode|firstInstallTime|lastUpdateTime|codePath|userId=|enabled=' | head -n 20", 8);
        } else {
            if (hdc == null) return "HDC 不可用";
            return hdc.shell(device.serial(), "bm dump -n " + shellQuote(pkg.trim()) + " | head -n 40", 8);
        }
    }

    public ActionResult batchSetPackagesEnabled(AdbClient adb, String serial, List<String> packages, boolean enable) {
        if (adb == null || packages == null || packages.isEmpty()) {
            return new ActionResult(false, "请至少勾选一个套件包名");
        }
        int ok = 0;
        for (String pkg : packages) {
            if (!enable && SystemPackageShield.checkBlocked(pkg).isPresent()) {
                continue;
            }
            String cmd = enable
                    ? "pm enable " + shellQuote(pkg)
                    : "pm disable-user --user 0 " + shellQuote(pkg);
            String out = adb.shell(serial, cmd, 10);
            if (out.toLowerCase().contains(enable ? "enabled" : "disabled") || out.contains("new state")) {
                ok++;
                if (!enable) {
                    opLog.record(serial, "套件", "禁用 Google 套件", pkg, "pm enable " + shellQuote(pkg));
                }
            }
        }
        return new ActionResult(ok > 0, (enable ? "✅ 已启用 " : "✅ 已禁用 ") + ok + "/" + packages.size() + " 个 Google 套件");
    }

    // ==================== 显示控制扩展（dp 换算 / 8 键模拟 / 截屏直存 Mac） ====================

    public static int computeDpiForDp(int activeW, int activeH, int minWidthDp) {
        int shortEdge = Math.min(activeW, activeH);
        if (shortEdge <= 0 || minWidthDp <= 0) return 0;
        return (int) Math.round(shortEdge * 160.0 / minWidthDp);
    }

    public ActionResult applyDisplayDp(AdbClient adb, String serial, int minWidthDp, DisplayMetrics current) {
        if (current == null || current.activeW() <= 0 || current.activeH() <= 0) {
            return new ActionResult(false, "请先读取当前物理分辨率后再按 dp 调整");
        }
        if (minWidthDp < 280 || minWidthDp > 900) {
            return new ActionResult(false, "最小宽度 dp 超出安全范围（280~900）");
        }
        int dpi = computeDpiForDp(current.activeW(), current.activeH(), minWidthDp);
        return applyDisplayOverride(adb, serial, 0, 0, dpi);
    }

    public ActionResult sendKeyEvent(DeviceInfo device, AdbClient adb, HdcClient hdc,
                                     int androidKeyCode, int harmonyKeyCode, boolean longPress) {
        if (device == null) return new ActionResult(false, "请先选择在线设备");
        if (device.isAndroid()) {
            if (adb == null) return new ActionResult(false, "ADB 不可用");
            String cmd = "input keyevent " + (longPress ? "--longpress " : "") + androidKeyCode;
            adb.shell(device.serial(), cmd, 6);
            return new ActionResult(true, "✅ 已发送按键事件 (" + androidKeyCode + ")");
        } else {
            if (hdc == null) return new ActionResult(false, "HDC 不可用");
            if (harmonyKeyCode <= 0) return new ActionResult(false, "鸿蒙设备暂不支持该物理按键映射");
            String cmd = longPress
                    ? "uinput -K -d " + harmonyKeyCode + " -i 1200 -u " + harmonyKeyCode
                    : "uinput -K -d " + harmonyKeyCode + " -u " + harmonyKeyCode;
            hdc.shell(device.serial(), cmd, 6);
            return new ActionResult(true, "✅ 已向鸿蒙设备发送按键 (" + harmonyKeyCode + ")");
        }
    }

    public ActionResult captureScreenshotToMac(DeviceInfo device, AdbClient adb, HdcClient hdc) {
        if (device == null) return new ActionResult(false, "请先选择在线设备");
        try {
            Path dir = Path.of(System.getProperty("user.home"), "Downloads", "UniLink", "Screenshots");
            Files.createDirectories(dir);
            String stamp = LocalDateTime.now().format(TS_FMT);
            String safeName = device.displayName().replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
            if (device.isAndroid()) {
                if (adb == null) return new ActionResult(false, "ADB 不可用");
                String remote = "/data/local/tmp/unilink_cap_" + stamp + ".png";
                Path local = dir.resolve(safeName + "_" + stamp + ".png");
                adb.shell(device.serial(), "screencap -p " + shellQuote(remote), 12);
                AdbClient.AdbResult r = adb.pull(device.serial(), remote, local, 20);
                adb.shell(device.serial(), "rm -f " + shellQuote(remote), 5);
                return new ActionResult(r.ok(), r.ok() ? "✅ 截屏已保存至 " + local : "截屏拉取失败: " + r.message());
            } else {
                if (hdc == null) return new ActionResult(false, "HDC 不可用");
                String remote = "/data/local/tmp/unilink_cap_" + stamp + ".jpeg";
                Path local = dir.resolve(safeName + "_" + stamp + ".jpeg");
                hdc.shell(device.serial(), "snapshot_display -f " + shellQuote(remote), 12);
                boolean ok = hdc.fileRecv(device.serial(), remote, local);
                hdc.shell(device.serial(), "rm -f " + shellQuote(remote), 5);
                return new ActionResult(ok, ok ? "✅ 鸿蒙截屏已保存至 " + local : "鸿蒙截屏拉取失败");
            }
        } catch (IOException e) {
            return new ActionResult(false, "保存截屏目录创建失败: " + e.getMessage());
        }
    }

    // ==================== 系统界面扩展（双栏沉浸 / 快捷磁贴 / Wi-Fi 去叹号） ====================

    public ActionResult setImmersiveMode(AdbClient adb, String serial, String mode, String scope) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        if ("reset".equals(mode)) {
            adb.shell(serial, "settings put global policy_control null*", 6);
            opLog.record(serial, "界面", "恢复默认状态栏/导航栏显示", "policy_control=null*", "");
            return new ActionResult(true, "✅ 已恢复状态栏与导航栏默认显示");
        }
        String target = (scope == null || scope.isBlank()) ? "*" : scope.trim();
        String val = "immersive." + mode + "=" + target;
        adb.shell(serial, "settings put global policy_control " + shellQuote(val), 6);
        opLog.record(serial, "界面", "双栏沉浸模式", val, "settings put global policy_control null*");
        return new ActionResult(true, "✅ 已应用沉浸策略: " + val);
    }

    public ActionResult setQuickTileAndPadding(AdbClient adb, String serial, Integer tileCount, Integer padding) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        StringBuilder sb = new StringBuilder();
        if (tileCount != null && tileCount > 0) {
            sb.append("settings put secure sysui_qqs_count ").append(tileCount).append("; ");
        }
        if (padding != null && padding >= 0) {
            sb.append("settings put secure sysui_rounded_content_padding ").append(padding).append("; ");
        }
        if (sb.isEmpty()) return new ActionResult(false, "未选择要修改的状态栏参数");
        adb.shell(serial, sb.toString(), 6);
        return new ActionResult(true, "✅ 已写入状态栏排版参数（部分 ROM 需重新下拉或锁屏生效）");
    }

    public ActionResult fixWifiCaptivePortal(AdbClient adb, String serial) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        adb.shell(serial,
                "settings put global captive_portal_mode 1; "
                        + "settings put global captive_portal_https_url https://connect.rom.miui.com/generate_204; "
                        + "settings put global captive_portal_http_url http://connect.rom.miui.com/generate_204; "
                        + "settings put global captive_portal_use_https 1", 8);
        opLog.record(serial, "网络", "切换国内 Captive Portal 检测地址（去除 Wi-Fi ×/!）", "captive_portal",
                "settings delete global captive_portal_https_url; settings delete global captive_portal_http_url");
        return new ActionResult(true, "✅ 已替换国内 Wi-Fi 连通性检测地址（开关一次飞行模式或重连 Wi-Fi 即可消除 ×/!）");
    }

    // ==================== 电池诊断与模拟 ====================

    public BatteryDetails queryBatteryDetails(DeviceInfo device, AdbClient adb, HdcClient hdc) {
        if (device == null) return BatteryDetails.empty("请先选择在线设备");
        if (device.isAndroid()) {
            if (adb == null) return BatteryDetails.empty("ADB 不可用");
            String raw = adb.shell(device.serial(),
                    "dumpsys battery 2>/dev/null; "
                            + "echo '@@CUR@@'; cat /sys/class/power_supply/battery/current_now 2>/dev/null", 6);
            return parseAndroidBattery(raw);
        } else {
            if (hdc == null) return BatteryDetails.empty("HDC 不可用");
            String raw = hdc.shell(device.serial(), "hidumper -s 3302 -a -i", 6);
            return parseHarmonyBattery(raw);
        }
    }

    static BatteryDetails parseAndroidBattery(String raw) {
        if (raw == null || raw.isBlank()) return BatteryDetails.empty("读取失败");
        int level = -1;
        double voltV = 0;
        double tempC = 0;
        double curMa = 0;
        String status = "—";
        String health = "—";
        List<String> plugged = new ArrayList<>();
        String body = raw;
        int curIdx = raw.indexOf("@@CUR@@");
        if (curIdx >= 0) {
            body = raw.substring(0, curIdx).trim();
            String curRaw = raw.substring(curIdx + "@@CUR@@".length()).trim().lines().findFirst().orElse("").trim();
            try {
                long v = Long.parseLong(curRaw);
                curMa = Math.abs(v) > 20_000 ? v / 1000.0 : v;
            } catch (NumberFormatException ignored) {
            }
        }
        for (String line : body.split("\n")) {
            String t = line.trim();
            int colon = t.indexOf(':');
            if (colon <= 0) continue;
            String k = t.substring(0, colon).trim().toLowerCase();
            String v = t.substring(colon + 1).trim();
            try {
                switch (k) {
                    case "level" -> level = Integer.parseInt(v);
                    case "voltage" -> {
                        double mv = Double.parseDouble(v);
                        voltV = mv > 100_000 ? mv / 1_000_000.0 : (mv > 100 ? mv / 1000.0 : mv);
                    }
                    case "temperature" -> tempC = Double.parseDouble(v) / 10.0;
                    case "ac powered" -> { if ("true".equalsIgnoreCase(v)) plugged.add("AC 直流"); }
                    case "usb powered" -> { if ("true".equalsIgnoreCase(v)) plugged.add("USB"); }
                    case "wireless powered" -> { if ("true".equalsIgnoreCase(v)) plugged.add("无线充"); }
                    case "status" -> status = switch (v) {
                        case "2" -> "充电中";
                        case "3" -> "放电中";
                        case "4" -> "未充电";
                        case "5" -> "已充满";
                        default -> "状态 " + v;
                    };
                    case "health" -> health = switch (v) {
                        case "2" -> "良好";
                        case "3" -> "过热";
                        case "4" -> "损坏";
                        case "5" -> "过压";
                        case "7" -> "过冷";
                        default -> "健康 " + v;
                    };
                    default -> { }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        double powerW = voltV > 0 && curMa != 0 ? voltV * (curMa / 1000.0) : 0;
        String plugStr = plugged.isEmpty() ? "未插电" : String.join(" + ", plugged);
        return new BatteryDetails(level, voltV, tempC, curMa, powerW, status, health, plugStr, body);
    }

    static BatteryDetails parseHarmonyBattery(String raw) {
        if (raw == null || raw.isBlank()) return BatteryDetails.empty("读取失败");
        int level = -1;
        double voltV = 0;
        double tempC = 0;
        double curMa = 0;
        String status = "—";
        String health = "—";
        String plugged = "未插电";
        for (String line : raw.split("\n")) {
            String t = line.trim();
            int colon = t.indexOf(':');
            if (colon <= 0) continue;
            String k = t.substring(0, colon).trim().toLowerCase();
            String v = t.substring(colon + 1).trim();
            try {
                switch (k) {
                    case "capacity" -> level = Integer.parseInt(v);
                    case "voltage" -> {
                        double uv = Double.parseDouble(v);
                        voltV = uv > 100_000 ? uv / 1_000_000.0 : (uv > 100 ? uv / 1000.0 : uv);
                    }
                    case "temperature" -> tempC = Double.parseDouble(v) / 10.0;
                    case "nowcurrent" -> curMa = Double.parseDouble(v);
                    case "chargingstatus" -> status = switch (v) {
                        case "1" -> "充电中";
                        case "2" -> "未充电";
                        case "3" -> "已充满";
                        default -> "放电中";
                    };
                    case "healthstate" -> health = "1".equals(v) ? "良好" : ("状态 " + v);
                    case "pluggedtype" -> plugged = switch (v) {
                        case "1" -> "AC 直流";
                        case "2" -> "USB";
                        case "3" -> "无线充";
                        default -> "未插电";
                    };
                    default -> { }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        double powerW = voltV > 0 && curMa != 0 ? voltV * (curMa / 1000.0) : 0;
        return new BatteryDetails(level, voltV, tempC, curMa, powerW, status, health, plugged, raw.trim());
    }

    public ActionResult simulateBatteryTemp(AdbClient adb, String serial, double tempC) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        if (tempC < -50 || tempC > 150) return new ActionResult(false, "温度范围需在 -50℃ ~ 150℃ 之间");
        int tenths = (int) Math.round(tempC * 10);
        adb.shell(serial, "dumpsys battery set temp " + tenths, 6);
        return new ActionResult(true, String.format(Locale.US, "✅ 已模拟电池温度为 %.1f℃", tempC));
    }

    public ActionResult simulateBatteryLevel(AdbClient adb, String serial, int level) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        if (level < 0 || level > 100) return new ActionResult(false, "电量需在 0 ~ 100 之间");
        adb.shell(serial, "dumpsys battery set level " + level, 6);
        return new ActionResult(true, "✅ 已模拟电池电量为 " + level + "%");
    }

    public ActionResult simulateBatteryPlugged(AdbClient adb, String serial, String mode) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        String cmd = switch (mode) {
            case "unplugged" -> "dumpsys battery unplug";
            case "usb" -> "dumpsys battery set ac 0; dumpsys battery set wireless 0; dumpsys battery set usb 1; dumpsys battery set status 2";
            case "ac" -> "dumpsys battery set usb 0; dumpsys battery set wireless 0; dumpsys battery set ac 1; dumpsys battery set status 2";
            case "wireless" -> "dumpsys battery set ac 0; dumpsys battery set usb 0; dumpsys battery set wireless 1; dumpsys battery set status 2";
            default -> "dumpsys battery reset";
        };
        adb.shell(serial, cmd, 6);
        return new ActionResult(true, "✅ 已切换模拟供电状态：" + mode);
    }

    public ActionResult resetBatterySimulation(AdbClient adb, String serial) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        adb.shell(serial, "dumpsys battery reset", 6);
        return new ActionResult(true, "✅ 已恢复真实电池硬件读数");
    }

    // ==================== 无级调节（字体倍率 / 三路动画 / 锁屏时间） ====================

    public TuningState queryTuningState(AdbClient adb, String serial) {
        if (adb == null) return TuningState.defaults();
        String out = adb.shell(serial,
                "echo \"font=$(settings get system font_scale)\";"
                        + "echo \"win=$(settings get global window_animation_scale)\";"
                        + "echo \"trans=$(settings get global transition_animation_scale)\";"
                        + "echo \"anim=$(settings get global animator_duration_scale)\";"
                        + "echo \"timeout=$(settings get system screen_off_timeout)\"", 6);
        return parseTuningState(out);
    }

    static TuningState parseTuningState(String out) {
        Map<String, String> kv = parseKeyValues(out);
        double font = parseDoubleOr(kv.get("font"), 1.0);
        double win = parseDoubleOr(kv.get("win"), 1.0);
        double trans = parseDoubleOr(kv.get("trans"), 1.0);
        double anim = parseDoubleOr(kv.get("anim"), 1.0);
        int timeoutMs = (int) parseDoubleOr(kv.get("timeout"), 60_000);
        return new TuningState(font, win, trans, anim, Math.max(1, timeoutMs / 1000));
    }

    public ActionResult setFontScale(AdbClient adb, String serial, double scale) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        double clamped = Math.max(0.2, Math.min(4.0, scale));
        String v = String.format(Locale.US, "%.2f", clamped);
        adb.shell(serial, "settings put system font_scale " + v, 6);
        return new ActionResult(true, "✅ 系统字体倍率已设为 " + v + "x");
    }

    public ActionResult setSingleAnimationScale(AdbClient adb, String serial, String key, double scale) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        double clamped = Math.max(0.0, Math.min(4.0, scale));
        String v = String.format(Locale.US, "%.2f", clamped);
        adb.shell(serial, "settings put global " + key + " " + v, 6);
        return new ActionResult(true, "✅ " + key + " 已设为 " + v + "x");
    }

    public ActionResult setScreenTimeoutSeconds(AdbClient adb, String serial, int seconds) {
        if (adb == null) return new ActionResult(false, "ADB 不可用");
        if (seconds < 5 || seconds > 2_147_483) {
            return new ActionResult(false, "锁屏时长需在 5 秒 ~ 2147483 秒之间");
        }
        long ms = seconds * 1000L;
        adb.shell(serial, "settings put system screen_off_timeout " + ms, 6);
        return new ActionResult(true, "✅ 自动锁屏时间已设为 " + seconds + " 秒");
    }

    // ---- 内部解析工具 ----

    private static Map<String, String> parseKeyValues(String out) {
        Map<String, String> map = new LinkedHashMap<>();
        if (out == null) return map;
        for (String line : out.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                map.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        }
        return map;
    }

    private static String cleanOrDash(String s) {
        return (s == null || s.isBlank() || "null".equalsIgnoreCase(s.trim())) ? "—" : s.trim();
    }

    private static String cleanParam(String s) {
        if (s == null) return "";
        String t = s.trim();
        return (t.contains("fail!") || "null".equalsIgnoreCase(t)) ? "" : t;
    }

    private static String parseDfSummary(String dfLine) {
        if (dfLine == null || dfLine.isBlank()) return "—";
        String[] parts = dfLine.trim().split("\\s+");
        if (parts.length >= 5) {
            return parts[2] + " / " + parts[1] + " (" + parts[4] + ")";
        }
        return dfLine.trim();
    }

    private static String parseWmInline(String wm) {
        if (wm == null || wm.isBlank()) return "—";
        Matcher sm = SIZE_PAT.matcher(wm);
        String size = sm.find() ? sm.group(1) + "×" + sm.group(2) : "";
        Matcher dm = Pattern.compile("density:\\s*(\\d+)").matcher(wm);
        String dpi = dm.find() ? dm.group(1) + " DPI" : "";
        if (size.isEmpty() && dpi.isEmpty()) return "—";
        return size + (dpi.isEmpty() ? "" : " · " + dpi);
    }

    private static String parseBatInline(String bat) {
        if (bat == null || bat.isBlank()) return "—";
        Matcher lm = Pattern.compile("level:\\s*(\\d+)").matcher(bat);
        Matcher tm = Pattern.compile("temperature:\\s*(\\d+)").matcher(bat);
        String l = lm.find() ? lm.group(1) + "%" : "";
        String t = tm.find() ? String.format(Locale.US, "%.1f℃", Integer.parseInt(tm.group(1)) / 10.0) : "";
        if (l.isEmpty() && t.isEmpty()) return "—";
        return l + (t.isEmpty() ? "" : " · " + t);
    }

    private static String formatUptimeSeconds(String raw) {
        if (raw == null || raw.isBlank()) return "—";
        try {
            long sec = (long) Double.parseDouble(raw.trim());
            long days = sec / 86400;
            long hrs = (sec % 86400) / 3600;
            long mins = (sec % 3600) / 60;
            if (days > 0) return days + " 天 " + hrs + " 小时 " + mins + " 分";
            if (hrs > 0) return hrs + " 小时 " + mins + " 分";
            return mins + " 分钟";
        } catch (NumberFormatException e) {
            return "—";
        }
    }

    private static double parseDoubleOr(String s, double fallback) {
        if (s == null || s.isBlank() || "null".equalsIgnoreCase(s.trim())) return fallback;
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
