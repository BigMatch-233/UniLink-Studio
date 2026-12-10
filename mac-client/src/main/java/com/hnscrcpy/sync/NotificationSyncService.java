package com.hnscrcpy.sync;

import com.hnscrcpy.android.AndroidAppMetadataCache;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.DevicePlatform;
import com.hnscrcpy.device.HdcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 跨端通知同步与短信验证码自动提取服务（支持 Android 真实中文应用名+图标 + 鸿蒙轻量摘要）。
 * 严格过滤常驻前台服务通知（ONGOING_EVENT / FOREGROUND_SERVICE / GROUP_SUMMARY / 系统后台服务），
 * 只保留真正有价值的用户消息与验证码。
 */
public final class NotificationSyncService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(NotificationSyncService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static final Set<String> IGNORED_ANDROID_PKGS = Set.of(
            "android",
            "com.android.systemui",
            "com.android.shell",
            "com.android.providers.downloads",
            "com.android.vending",
            "com.google.android.gms",
            "com.huawei.android.launcher",
            "com.miui.securitycenter",
            "com.miui.cloudservice",
            "com.xiaomi.mi_connect_service",
            "com.xiaomi.mirror",
            "com.xiaomi.xmsf",
            "com.xiaomi.account",
            "com.miui.powerkeeper",
            "com.miui.aod"
    );

    private static final Pattern RECORD_HEADER = Pattern.compile(
            "NotificationRecord\\([^)]*pkg=([^\\s)]+).*?key=([^\\s)]+)");
    private static final Pattern FLAGS_LINE = Pattern.compile("flags=([^\\s\\r\\n)]+)");
    private static final Pattern POST_TIME = Pattern.compile("postTime=(\\d+)");
    private static final Pattern EXTRA_TITLE = Pattern.compile("android\\.title=String\\s*\\((.*)\\)");
    private static final Pattern EXTRA_TEXT = Pattern.compile("android\\.text=String\\s*\\((.*)\\)");
    private static final Pattern EXTRA_BIG_TEXT = Pattern.compile("android\\.bigText=String\\s*\\((.*)\\)");
    private static final Pattern EXTRA_SUB_TEXT = Pattern.compile("android\\.subText=String\\s*\\((.*)\\)");
    private static final Pattern HOS_TITLE = Pattern.compile("(?:title|Title)\\s*[:=]\\s*(.+)");
    private static final Pattern HOS_TEXT = Pattern.compile("(?:text|additionalText|content|Text)\\s*[:=]\\s*(.+)");
    private static final Pattern HOS_BUNDLE = Pattern.compile("(?:bundleName|creatorBundleName|bundle)\\s*[:=]\\s*(\\S+)");

    public record SyncedNotification(String id, String deviceSerial, String deviceName,
                                     DevicePlatform platform, String packageName, String appName,
                                     String title, String content, String otpCode,
                                     String timeStr) {
        public boolean hasOtp() {
            return otpCode != null && !otpCode.isBlank();
        }
    }

    private final HdcClient hdc;
    private final AdbClient adb;
    private final Supplier<List<DeviceInfo>> devicesSupplier;
    private final Consumer<SyncedNotification> onNewNotification;
    private final Consumer<SyncedNotification> onOtpDetected;

    private final Set<String> baselinedSerials = ConcurrentHashMap.newKeySet();
    private final Set<String> seenNotificationIds = ConcurrentHashMap.newKeySet();
    private volatile boolean enabled = true;
    private volatile boolean autoCopyOtp = true;
    private volatile boolean desktopPopup = true;
    private ScheduledExecutorService scheduler;

    public NotificationSyncService(HdcClient hdc, AdbClient adb,
                                   Supplier<List<DeviceInfo>> devicesSupplier,
                                   Consumer<SyncedNotification> onNewNotification,
                                   Consumer<SyncedNotification> onOtpDetected) {
        this.hdc = hdc;
        this.adb = adb;
        this.devicesSupplier = devicesSupplier;
        this.onNewNotification = onNewNotification != null ? onNewNotification : n -> { };
        this.onOtpDetected = onOtpDetected != null ? onOtpDetected : n -> { };
    }

    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "unilink-notify-sync");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::pollSafely, 2, 3, TimeUnit.SECONDS);
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setAutoCopyOtp(boolean autoCopyOtp) {
        this.autoCopyOtp = autoCopyOtp;
    }

    public boolean isAutoCopyOtp() {
        return autoCopyOtp;
    }

    public void setDesktopPopup(boolean desktopPopup) {
        this.desktopPopup = desktopPopup;
    }

    public boolean isDesktopPopup() {
        return desktopPopup;
    }

    private void pollSafely() {
        if (!enabled) {
            return;
        }
        try {
            List<DeviceInfo> devices = devicesSupplier.get();
            if (devices == null || devices.isEmpty()) {
                return;
            }
            for (DeviceInfo d : devices) {
                pollDevice(d);
            }
        } catch (Exception e) {
            log.debug("notification poll failed: {}", e.toString());
        }
    }

    private void pollDevice(DeviceInfo device) {
        List<SyncedNotification> list;
        if (device.isAndroid()) {
            if (adb == null) {
                return;
            }
            String out = adb.shell(device.serial(), "dumpsys notification --noredact", 8);
            list = parseAndroidNotifications(device, out);
            // 自动拉取真实中文应用名与高清图标并写回
            if (!list.isEmpty()) {
                List<String> pkgs = list.stream().map(SyncedNotification::packageName).distinct().toList();
                AndroidAppMetadataCache.ensureMetadata(adb, device.serial(), pkgs);
                list = list.stream().map(n -> {
                    String realName = AndroidAppMetadataCache.getCachedLabel(n.packageName());
                    if (realName != null && !realName.isBlank() && !realName.equals(n.appName())) {
                        return new SyncedNotification(n.id(), n.deviceSerial(), n.deviceName(),
                                n.platform(), n.packageName(), realName,
                                n.title(), n.content(), n.otpCode(), n.timeStr());
                    }
                    return n;
                }).toList();
            }
        } else {
            if (hdc == null) {
                return;
            }
            String out = hdc.shell(device.serial(), "hidumper -s 3203 -a '--active'", 6);
            list = parseHarmonyNotifications(device, out);
        }
        boolean isBaseline = baselinedSerials.add(device.serial());
        for (SyncedNotification n : list) {
            if (!seenNotificationIds.add(n.id())) {
                continue;
            }
            onNewNotification.accept(n);
            if (!isBaseline) {
                if (n.hasOtp() && autoCopyOtp) {
                    onOtpDetected.accept(n);
                    if (desktopPopup) {
                        MacNotifier.notifyDesktop(
                                "验证码 " + n.otpCode() + " 已自动复制",
                                device.displayName() + " · " + n.appName(),
                                "直接按 ⌘V 粘贴 · " + n.content());
                    }
                } else if (desktopPopup) {
                    MacNotifier.notifyDesktop(
                            n.title().isBlank() ? n.appName() : n.title(),
                            device.displayName() + " · " + n.appName(),
                            n.content());
                }
            }
        }
    }

    /** 解析 Android {@code dumpsys notification --noredact} 输出（包可见便于单测）。 */
    static List<SyncedNotification> parseAndroidNotifications(DeviceInfo device, String dump) {
        List<SyncedNotification> result = new ArrayList<>();
        if (dump == null || dump.isBlank()) {
            return result;
        }
        String now = LocalTime.now().format(TIME_FMT);
        String[] blocks = dump.split("(?=NotificationRecord\\()");
        Set<String> localDedup = new HashSet<>();

        for (String block : blocks) {
            if (!block.startsWith("NotificationRecord(")) {
                continue;
            }
            if (isSystemNoiseNotification(block)) {
                continue;
            }
            Matcher hm = RECORD_HEADER.matcher(block);
            if (!hm.find()) {
                continue;
            }
            String pkg = hm.group(1).trim();
            String key = hm.group(2).trim();
            if (IGNORED_ANDROID_PKGS.contains(pkg)) {
                continue;
            }
            String postTime = findGroup(POST_TIME, block);
            String title = cleanExtra(findGroup(EXTRA_TITLE, block));
            String bigText = cleanExtra(findGroup(EXTRA_BIG_TEXT, block));
            String text = cleanExtra(findGroup(EXTRA_TEXT, block));
            String body = !bigText.isBlank() ? bigText : text;
            if (body.isBlank()) {
                body = cleanExtra(findGroup(EXTRA_SUB_TEXT, block));
            }
            if (title.isBlank() && body.isBlank()) {
                continue;
            }
            String id = device.serial() + "|" + key + "|" + postTime + "|" + title.hashCode() + "|" + body.hashCode();
            if (!localDedup.add(id)) {
                continue;
            }
            String otp = OtpExtractor.extract(title + " " + body).orElse("");
            String cached = AndroidAppMetadataCache.getCachedLabel(pkg);
            String appLabel = (cached != null && !cached.isBlank()) ? cached : friendlyPkgName(pkg);
            result.add(new SyncedNotification(
                    id, device.serial(), device.displayName(), DevicePlatform.ANDROID,
                    pkg, appLabel, title, body, otp, now));
        }
        return result;
    }

    /** 过滤后台常驻服务通知、分组汇总外壳与不可清除的系统状态条。 */
    static boolean isSystemNoiseNotification(String block) {
        if (block.contains("isOngoing=true")) {
            return true;
        }
        Matcher fm = FLAGS_LINE.matcher(block);
        while (fm.find()) {
            String f = fm.group(1);
            if (f.contains("ONGOING_EVENT")
                    || f.contains("FOREGROUND_SERVICE")
                    || f.contains("NO_CLEAR")
                    || f.contains("GROUP_SUMMARY")
                    || f.contains("AUTOGROUP_SUMMARY")) {
                return true;
            }
        }
        return false;
    }

    /** 尽力解析鸿蒙 {@code hidumper -s 3203 -a '--active'} 活跃通知摘要。 */
    static List<SyncedNotification> parseHarmonyNotifications(DeviceInfo device, String dump) {
        List<SyncedNotification> result = new ArrayList<>();
        if (dump == null || dump.isBlank() || dump.contains("Permission denied")) {
            return result;
        }
        String now = LocalTime.now().format(TIME_FMT);
        String curPkg = "";
        String curBundle = "鸿蒙通知";
        String curTitle = "";
        String curText = "";

        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            Matcher bm = HOS_BUNDLE.matcher(line);
            if (bm.find()) {
                if (!curTitle.isBlank() || !curText.isBlank()) {
                    addHarmonyEntry(result, device, curPkg, curBundle, curTitle, curText, now);
                    curTitle = "";
                    curText = "";
                }
                curPkg = bm.group(1).trim();
                curBundle = friendlyPkgName(curPkg);
                continue;
            }
            Matcher tm = HOS_TITLE.matcher(line);
            if (tm.find() && curTitle.isBlank()) {
                curTitle = tm.group(1).trim();
                continue;
            }
            Matcher txm = HOS_TEXT.matcher(line);
            if (txm.find() && curText.isBlank()) {
                curText = txm.group(1).trim();
            }
        }
        if (!curTitle.isBlank() || !curText.isBlank()) {
            addHarmonyEntry(result, device, curPkg, curBundle, curTitle, curText, now);
        }
        return result;
    }

    private static void addHarmonyEntry(List<SyncedNotification> out, DeviceInfo device,
                                        String pkg, String bundle, String title, String text, String now) {
        if ("null".equalsIgnoreCase(title)) title = "";
        if ("null".equalsIgnoreCase(text)) text = "";
        if (title.isBlank() && text.isBlank()) {
            return;
        }
        String otp = OtpExtractor.extract(title + " " + text).orElse("");
        String id = device.serial() + "|hos|" + bundle + "|" + title.hashCode() + "|" + text.hashCode();
        out.add(new SyncedNotification(
                id, device.serial(), device.displayName(), DevicePlatform.HARMONY,
                pkg, bundle, title, text, otp, now));
    }

    private static String findGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1).trim() : "";
    }

    private static String cleanExtra(String raw) {
        if (raw == null || raw.isBlank() || "null".equalsIgnoreCase(raw)) {
            return "";
        }
        return raw.replaceAll("\\s+", " ").trim();
    }

    private static String friendlyPkgName(String pkg) {
        if (pkg == null || pkg.isBlank()) return "通知";
        return switch (pkg) {
            case "com.tencent.mm" -> "微信";
            case "com.tencent.mobileqq" -> "QQ";
            case "com.android.mms", "com.google.android.apps.messaging", "com.ohos.mms" -> "短信";
            case "com.eg.android.AlipayGphone" -> "支付宝";
            case "com.ss.android.lark" -> "飞书";
            case "com.alibaba.android.rimet" -> "钉钉";
            case "com.tencent.wework" -> "企业微信";
            case "com.sankuai.meituan" -> "美团";
            case "com.taobao.taobao" -> "淘宝";
            case "com.jingdong.app.mall" -> "京东";
            case "tv.danmaku.bili" -> "哔哩哔哩";
            case "com.xingin.xhs" -> "小红书";
            case "com.ss.android.ugc.aweme" -> "抖音";
            case "org.telegram.messenger" -> "Telegram";
            case "com.openai.chatgpt" -> "ChatGPT";
            case "com.google.android.gm" -> "Gmail";
            case "com.xiaomi.mirror" -> "跨屏协同服务";
            case "com.xiaomi.mi_connect_service" -> "小米互联通信";
            default -> {
                int dot = pkg.lastIndexOf('.');
                yield (dot >= 0 && dot < pkg.length() - 1) ? pkg.substring(dot + 1) : pkg;
            }
        };
    }

    @Override
    public synchronized void close() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }
}
