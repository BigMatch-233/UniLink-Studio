package com.hnscrcpy.android;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.AdbLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Android 已安装应用目录获取器（用于独立虚拟屏「应用多开」）。
 * 优先调用内置 {@code scrcpy-server v3.1 list_apps=true} 获取带真实中文应用名的列表，
 * 失败时自动回退到 {@code pm list packages -3} + 常见应用中文名映射表。
 */
public final class AndroidAppCatalog {

    private static final Logger log = LoggerFactory.getLogger(AndroidAppCatalog.class);
    // scrcpy v3.1 list_apps 输出约定：'*' = 系统内置应用，'-' = 用户第三方安装应用
    // 示例：
    //  * 设置                               com.android.settings
    //  - 微信                               com.tencent.mm
    private static final Pattern SCRCPY_APP_LINE = Pattern.compile("^\\s*([*\\-])\\s+(.+?)\\s{2,}([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+)\\s*$");

    private static final Map<String, String> FRIENDLY_NAMES = Map.ofEntries(
            Map.entry("com.tencent.mm", "微信"),
            Map.entry("com.tencent.mobileqq", "QQ"),
            Map.entry("com.eg.android.AlipayGphone", "支付宝"),
            Map.entry("com.ss.android.ugc.aweme", "抖音"),
            Map.entry("tv.danmaku.bili", "哔哩哔哩"),
            Map.entry("com.xingin.xhs", "小红书"),
            Map.entry("com.taobao.taobao", "淘宝"),
            Map.entry("com.jingdong.app.mall", "京东"),
            Map.entry("com.xunmeng.pinduoduo", "拼多多"),
            Map.entry("com.netease.cloudmusic", "网易云音乐"),
            Map.entry("com.tencent.qqmusic", "QQ音乐"),
            Map.entry("com.autonavi.minimap", "高德地图"),
            Map.entry("com.sankuai.meituan", "美团"),
            Map.entry("com.ss.android.lark", "飞书"),
            Map.entry("com.alibaba.android.rimet", "钉钉"),
            Map.entry("com.tencent.wework", "企业微信"),
            Map.entry("com.zhihu.android", "知乎"),
            Map.entry("com.sina.weibo", "微博"),
            Map.entry("com.tencent.qqlive", "腾讯视频"),
            Map.entry("com.qiyi.video", "爱奇艺"),
            Map.entry("com.android.chrome", "Chrome"),
            Map.entry("com.kugou.android", "酷狗音乐"),
            Map.entry("com.dragon.read", "番茄免费小说")
    );

    public record AppItem(String label, String packageName, boolean systemApp) {
        public String shortInitial() {
            if (label != null && !label.isBlank()) {
                return label.substring(0, 1).toUpperCase();
            }
            return "A";
        }
    }

    private AndroidAppCatalog() {
    }

    /** 拉取 Android 设备上的可启动应用列表（用户应用优先排序）。 */
    public static List<AppItem> listApps(AdbClient adb, String serial) {
        if (adb == null || serial == null || serial.isBlank()) {
            return List.of();
        }
        try {
            Path jar = AdbLocator.locateScrcpyServer();
            adb.push(serial, jar, ScrcpyProtocol.REMOTE_SERVER_PATH, 20);
            String out = adb.shell(serial, ScrcpyProtocol.buildListAppsCommand(), 15);
            List<AppItem> parsed = parseScrcpyApps(out);
            if (!parsed.isEmpty()) {
                return parsed;
            }
        } catch (Exception e) {
            log.debug("scrcpy list_apps failed, falling back to pm list: {}", e.toString());
        }
        String pmOut = adb.shell(serial, "pm list packages -3", 12);
        return parsePmPackages(pmOut);
    }

    public static List<AppItem> parseScrcpyApps(String output) {
        if (output == null || output.isBlank()) {
            return List.of();
        }
        Map<String, AppItem> map = new LinkedHashMap<>();
        for (String raw : output.split("\n")) {
            Matcher m = SCRCPY_APP_LINE.matcher(raw);
            if (m.matches()) {
                boolean sys = "*".equals(m.group(1));
                String label = m.group(2).trim();
                String pkg = m.group(3).trim();
                if (label.isEmpty()) {
                    label = FRIENDLY_NAMES.getOrDefault(pkg, pkg);
                }
                AndroidAppMetadataCache.rememberLabel(pkg, label);
                map.putIfAbsent(pkg, new AppItem(label, pkg, sys));
            }
        }
        List<AppItem> list = new ArrayList<>(map.values());
        list.sort(Comparator.comparing(AppItem::systemApp)
                .thenComparing(a -> a.label().toLowerCase()));
        return list;
    }

    public static List<AppItem> parsePmPackages(String output) {
        if (output == null || output.isBlank()) {
            return List.of();
        }
        List<AppItem> list = new ArrayList<>();
        for (String raw : output.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("package:")) {
                String pkg = line.substring("package:".length()).trim();
                if (!pkg.isEmpty()) {
                    String label = FRIENDLY_NAMES.getOrDefault(pkg, simplifyPackageName(pkg));
                    list.add(new AppItem(label, pkg, false));
                }
            }
        }
        list.sort(Comparator.comparing(a -> a.label().toLowerCase()));
        return list;
    }

    private static String simplifyPackageName(String pkg) {
        int dot = pkg.lastIndexOf('.');
        return dot >= 0 && dot < pkg.length() - 1 ? pkg.substring(dot + 1) : pkg;
    }
}
