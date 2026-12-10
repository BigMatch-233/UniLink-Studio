package com.hnscrcpy.agent;

import com.hnscrcpy.android.AndroidAppCatalog;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.AdbLocator;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.lab.DeviceTweaksService;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * UniLink 零安装手机 Agent 核心工具集（融合行业 SOTA 精准定位方案）：
 * 1. Set-of-Mark (SoM) 视觉编号标注 + {@code phone_tap_element(id)}：在发给 AI 的截屏上自动叠画 [1][2][3] 编号，
 *    点击时直接读取 Android 原生 uiautomator 几何中心（0 像素误差）。
 * 2. 文本直点 {@code phone_tap_text(text)}：按可见文字直接定位原生控件中心，绕开视觉估坐标。
 * 3. 统一 0~1000 千分比归一化坐标系 + 四边刻度标尺：彻底消除 720p/1080p/1440p 缩放错位。
 * 4. 零安装中文/Emoji 输入：通过 4.5KB 内存临时 DEX 写系统剪贴板 + KEYCODE_PASTE + 自动还原。
 */
public final class PhoneAgentToolkit {

    private static final String REMOTE_HELPER = "/data/local/tmp/unilink-icon-helper.jar";
    private static final Set<String> PUSHED_SERIALS = ConcurrentHashMap.newKeySet();

    private static final Pattern NODE_PAT = Pattern.compile("<node\\s+([^>]+?)/?>");
    private static final Pattern ATTR_PAT = Pattern.compile("([a-zA-Z0-9_-]+)=\"([^\"]*)\"");
    private static final Pattern BOUNDS_PAT = Pattern.compile("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]");

    private static final Color[] SOM_COLORS = {
            new Color(239, 68, 68),   // 鲜红
            new Color(37, 99, 235),   // 电光蓝
            new Color(5, 150, 105),   // 翡翠绿
            new Color(217, 119, 6),   // 琥珀橙
            new Color(147, 51, 234)   // 亮紫
    };

    public record ToolResult(boolean ok, String text, String imageBase64Jpeg,
                             int origW, int origH, int resolvedNormX, int resolvedNormY) {
        public ToolResult(boolean ok, String text, String imageBase64Jpeg, int origW, int origH) {
            this(ok, text, imageBase64Jpeg, origW, origH, -1, -1);
        }

        public static ToolResult ok(String text) {
            return new ToolResult(true, text, null, 0, 0, -1, -1);
        }

        public static ToolResult okTap(String text, int normX, int normY) {
            return new ToolResult(true, text, null, 0, 0, normX, normY);
        }

        public static ToolResult err(String text) {
            return new ToolResult(false, text, null, 0, 0, -1, -1);
        }

        public boolean hasImage() {
            return imageBase64Jpeg != null && !imageBase64Jpeg.isBlank();
        }

        public boolean hasResolvedTap() {
            return resolvedNormX >= 0 && resolvedNormY >= 0;
        }
    }

    public record UiElement(int index, String type, String text, String desc, String id,
                            boolean clickable, boolean editable, boolean scrollable,
                            int cx, int cy, int x1, int y1, int x2, int y2) {
        public Map<String, Object> toImagePixelMap(int physW, int physH, int sentW, int sentH) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", index);
            m.put("type", type);
            if (!text.isEmpty()) m.put("text", text);
            if (!desc.isEmpty()) m.put("desc", desc);
            if (!id.isEmpty()) m.put("res", id);
            if (clickable) m.put("click", true);
            if (editable) m.put("edit", true);
            if (scrollable) m.put("scroll", true);
            m.put("xy", List.of(physToImg(cx, physW, sentW), physToImg(cy, physH, sentH)));
            return m;
        }

        public Map<String, Object> toNormalizedMap(int physW, int physH) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", index);
            m.put("type", type);
            if (!text.isEmpty()) m.put("text", text);
            if (!desc.isEmpty()) m.put("desc", desc);
            if (!id.isEmpty()) m.put("res", id);
            if (clickable) m.put("click", true);
            if (editable) m.put("edit", true);
            if (scrollable) m.put("scroll", true);
            m.put("xy1000", List.of(physToNorm(cx, physW), physToNorm(cy, physH)));
            return m;
        }
    }

    private final Supplier<List<DeviceInfo>> devicesSupplier;
    private final Supplier<DeviceInfo> activeDeviceSupplier;
    private final AdbClient adb;
    private final HdcClient hdc;
    private final DeviceTweaksService tweaks;
    private volatile boolean allowShellTool = false;
    private volatile Function<String, ToolResult> compositeTaskHandler;

    // 缓存每台设备的真实物理分辨率、发给 AI 的图片像素尺寸与最新一次 SoM 编号控件表
    private final Map<String, int[]> physSizeCache = new ConcurrentHashMap<>();
    private final Map<String, int[]> lastSentSizeCache = new ConcurrentHashMap<>();
    private final Map<String, List<UiElement>> observedElementsCache = new ConcurrentHashMap<>();
    // 动态动画页 uiautomator 超时冷却（避免每轮白等 2~3 秒）
    private final Map<String, Long> uiDumpCooldownUntilMs = new ConcurrentHashMap<>();
    private static final long UI_DUMP_COOLDOWN_MS = 12_000L;
    private static final int AI_TARGET_PORTRAIT_W = 720;
    private static final int AI_TARGET_LANDSCAPE_W = 1280;
    private volatile Function<DeviceInfo, BufferedImage> liveFrameProvider;

    public PhoneAgentToolkit(Supplier<List<DeviceInfo>> devicesSupplier,
                             Supplier<DeviceInfo> activeDeviceSupplier,
                             AdbClient adb, HdcClient hdc, DeviceTweaksService tweaks) {
        this.devicesSupplier = devicesSupplier;
        this.activeDeviceSupplier = activeDeviceSupplier;
        this.adb = adb;
        this.hdc = hdc;
        this.tweaks = tweaks;
    }

    public void setAllowShellTool(boolean allow) { this.allowShellTool = allow; }
    public boolean isAllowShellTool() { return allowShellTool; }
    public void setCompositeTaskHandler(Function<String, ToolResult> handler) { this.compositeTaskHandler = handler; }

    /** 注入右侧实时监控零延迟取帧回调：优先直接抓实时监控帧，做到「监控见即 AI 见」且免 ADB 截屏耗时。 */
    public void setLiveFrameProvider(Function<DeviceInfo, BufferedImage> provider) {
        this.liveFrameProvider = provider;
    }

    public DeviceInfo activeDevice() {
        DeviceInfo d = activeDeviceSupplier != null ? activeDeviceSupplier.get() : null;
        if (d != null) return d;
        List<DeviceInfo> all = devicesSupplier != null ? devicesSupplier.get() : List.of();
        return all.stream().filter(DeviceInfo::isAndroid).findFirst()
                .orElse(all.isEmpty() ? null : all.get(0));
    }

    // ==================== 统一图片像素坐标系（与发送给 VLM 的图片像素 1:1 对齐） ====================

    public static int imgToPhys(int imgCoord, int sentSize, int physSize) {
        if (physSize <= 0) return Math.max(0, imgCoord);
        int base = sentSize > 0 ? sentSize : 720;
        int clamped = Math.max(0, Math.min(base, imgCoord));
        return (int) Math.round(clamped * (physSize / (double) base));
    }

    public static int physToImg(int physCoord, int physSize, int sentSize) {
        if (physSize <= 0 || sentSize <= 0) return Math.max(0, physCoord);
        return Math.max(0, Math.min(sentSize, (int) Math.round(physCoord * (sentSize / (double) physSize))));
    }

    public static int normToPhys(int norm, int physSize) {
        if (physSize <= 0) return Math.max(0, norm);
        int clamped = Math.max(0, Math.min(1000, norm));
        return (int) Math.round(clamped * physSize / 1000.0);
    }

    public static int physToNorm(int phys, int physSize) {
        if (physSize <= 0) return 500;
        return Math.max(0, Math.min(1000, (int) Math.round(phys * 1000.0 / physSize)));
    }

    /** 返回最近一次发给 AI 模型的图片像素尺寸 {sentW, sentH}（供 UI 光效精准对齐）。 */
    public int[] lastSentSize(DeviceInfo d) {
        if (d != null) {
            int[] cached = lastSentSizeCache.get(d.serial());
            if (cached != null && cached[0] > 0 && cached[1] > 0) return cached;
        }
        return new int[]{AI_TARGET_PORTRAIT_W, 1600};
    }

    // ==================== 统一工具 Schema（兼容 OpenAI Tools & MCP） ====================

    public List<Map<String, Object>> mcpToolSchemas(boolean includeRunTask) {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(tool("phone_observe",
                "【首选感知工具】一步获取带 [1][2][3] SoM 编号框与四边像素刻度标尺的高清截屏 + 精简控件索引表（图片像素尺寸通常为 720x1600）。之后优先用 phone_tap_element(id)，无编号时直接按图片像素坐标调用 phone_tap(x,y)！",
                Map.of(), List.of()));
        list.add(tool("phone_tap_element",
                "【首选点击方式 · 0 像素误差】按 phone_observe 返回的控件编号 id 精确点击该按钮/输入框的原生几何中心",
                Map.of("id", intProp("截屏上红色/蓝色标签及控件表中的数字编号 id")),
                List.of("id")));
        list.add(tool("phone_tap_text",
                "【文字直点 · 0 像素误差】直接按屏幕上可见的按钮/文本名称点击其原生控件中心（如 '搜索'、'外卖'、'确认'）",
                Map.of("text", strProp("目标按钮或文字内容（支持精确或部分匹配）"),
                        "index", intProp("若存在多个匹配项，指定第几个（从 0 开始，默认 0）")),
                List.of("text")));
        list.add(tool("phone_tap",
                "按最近一次截屏的【图片像素坐标 (x, y)】点击屏幕（例如图片为 720x1600 时，x 范围 0~720，y 范围 0~1600，与图片顶部/左侧标尺像素数字完全一致）",
                Map.of("x", intProp("图片横向像素坐标（0 ~ image_width）"), "y", intProp("图片纵向像素坐标（0 ~ image_height）")),
                List.of("x", "y")));
        list.add(tool("phone_long_press",
                "按最近一次截屏的【图片像素坐标 (x, y)】长按屏幕指定位置",
                Map.of("x", intProp("图片横向像素坐标（0 ~ image_width）"), "y", intProp("图片纵向像素坐标（0 ~ image_height）"),
                        "duration_ms", intProp("长按毫秒数，默认 800")),
                List.of("x", "y")));
        list.add(tool("phone_swipe",
                "按最近一次截屏的【图片像素坐标】在屏幕上滑动（例如 720x1600 上滑翻页：x1=360,y1=1200,x2=360,y2=400）",
                Map.of("x1", intProp("起点图片像素 X"), "y1", intProp("起点图片像素 Y"),
                        "x2", intProp("终点图片像素 X"), "y2", intProp("终点图片像素 Y"),
                        "duration_ms", intProp("滑动耗时毫秒，默认 320")),
                List.of("x1", "y1", "x2", "y2")));
        list.add(tool("phone_input_text",
                "向当前获得焦点的输入框输入任意中文、英文或 Emoji（零安装走系统剪贴板粘贴，请先用 phone_tap_element/phone_tap 点输入框再调用）",
                Map.of("text", strProp("要输入的文本内容，支持中文与 Emoji"),
                        "clear_first", boolProp("粘贴前是否先全选清空当前内容，默认 false"),
                        "press_enter", boolProp("输入后是否立即按回车/搜索键，默认 false")),
                List.of("text")));
        list.add(tool("phone_key", "按下手机系统按键",
                Map.of("key", strProp("按键名：back / home / recent / enter / wake / lock / vol_up / vol_down / delete")),
                List.of("key")));
        list.add(tool("phone_screenshot", "仅截取带像素刻度标尺的高清屏幕画面（常规交互请优先用 phone_observe）", Map.of(), List.of()));
        list.add(tool("phone_ui_tree", "仅读取当前界面的精简 UI 控件树 JSON（返回编号 id 与图片像素坐标 xy，纯文本模型首选）", Map.of(), List.of()));
        list.add(tool("phone_focused_app", "查询当前手机前台正在运行的应用包名与页面 Activity", Map.of(), List.of()));
        list.add(tool("phone_notifications", "读取手机通知栏最新通知（含微信/短信/快递/验证码等标题与正文）", Map.of(), List.of()));
        list.add(tool("phone_device_status", "读取手机硬件信息、电量、温度、分辨率与存储状态", Map.of(), List.of()));
        list.add(tool("phone_launch_app", "按应用中文名或包名启动手机上的 App（如 '美团'、'微信' 或 'com.sankuai.meituan'）",
                Map.of("app", strProp("应用名称或完整包名")), List.of("app")));
        list.add(tool("phone_open_url", "在手机上打开网页链接或 App DeepLink",
                Map.of("url", strProp("目标 URL 或 Scheme 链接")), List.of("url")));
        list.add(tool("phone_force_stop", "强行停止指定包名的应用",
                Map.of("package_name", strProp("完整包名")), List.of("package_name")));
        list.add(tool("phone_list_apps", "列出手机已安装应用（可按关键词过滤中文名或包名）",
                Map.of("query", strProp("可选搜索关键词")), List.of()));
        list.add(tool("phone_list_files", "列出手机 /sdcard 指定目录下的文件列表",
                Map.of("path", strProp("目录路径，默认 /sdcard")), List.of()));
        list.add(tool("phone_tweak", "快捷调节手机系统状态",
                Map.of("action", strProp("可选值：monochrome_on / monochrome_off / anim_fast / anim_default / wifi_fix / immersive_full / immersive_reset")),
                List.of("action")));
        list.add(tool("phone_list_devices", "列出当前连接到 UniLink 的在线手机列表", Map.of(), List.of()));
        if (allowShellTool) {
            list.add(tool("phone_shell", "在设备上执行高级 Shell 命令（需在设置中手动授权）",
                    Map.of("command", strProp("要执行的 shell 命令")), List.of("command")));
        }
        if (includeRunTask && compositeTaskHandler != null) {
            list.add(tool("phone_run_task", "委托 UniLink 内置视觉 Agent 自主完成多步中文手机任务",
                    Map.of("goal", strProp("自然语言任务目标")), List.of("goal")));
        }
        return list;
    }

    public List<Map<String, Object>> openAiToolSchemas() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> mcp : mcpToolSchemas(false)) {
            Map<String, Object> fn = new LinkedHashMap<>();
            fn.put("name", mcp.get("name"));
            fn.put("description", mcp.get("description"));
            fn.put("parameters", mcp.get("inputSchema"));
            Map<String, Object> wrap = new LinkedHashMap<>();
            wrap.put("type", "function");
            wrap.put("function", fn);
            out.add(wrap);
        }
        return out;
    }

    public static boolean isSensitiveTool(String name, Map<String, Object> args) {
        if ("phone_shell".equals(name)) return true;
        if ("phone_input_text".equals(name)) {
            String txt = MiniJson.str(args, "text", "").toLowerCase();
            return txt.contains("密码") || txt.contains("支付");
        }
        return false;
    }

    // ==================== 统一工具执行分发 ====================

    public ToolResult executeTool(String name, Map<String, Object> args) {
        Map<String, Object> a = args != null ? args : Map.of();
        if ("phone_list_devices".equals(name)) return execListDevices();
        if ("phone_run_task".equals(name)) {
            if (compositeTaskHandler == null) return ToolResult.err("未配置内置视觉模型，请在设置中填写 API Key");
            return compositeTaskHandler.apply(MiniJson.str(a, "goal", ""));
        }
        DeviceInfo d = activeDevice();
        if (d == null) return ToolResult.err("当前没有在线手机，请先在 UniLink 设备中心连接设备");

        return switch (name) {
            case "phone_observe" -> execObserve(d);
            case "phone_tap_element" -> execTapElement(d, MiniJson.intVal(a, "id", -1));
            case "phone_tap_text" -> execTapText(d, MiniJson.str(a, "text", ""), MiniJson.intVal(a, "index", 0));
            case "phone_screenshot" -> execScreenshot(d, false);
            case "phone_ui_tree" -> execUiTree(d);
            case "phone_focused_app" -> execFocusedApp(d);
            case "phone_notifications" -> execNotifications(d);
            case "phone_device_status" -> execDeviceStatus(d);
            case "phone_tap" -> execTapNormalized(d, MiniJson.intVal(a, "x", 500), MiniJson.intVal(a, "y", 500));
            case "phone_long_press" -> execLongPressNormalized(d, MiniJson.intVal(a, "x", 500), MiniJson.intVal(a, "y", 500),
                    MiniJson.intVal(a, "duration_ms", 800));
            case "phone_swipe" -> execSwipeNormalized(d, MiniJson.intVal(a, "x1", 500), MiniJson.intVal(a, "y1", 750),
                    MiniJson.intVal(a, "x2", 500), MiniJson.intVal(a, "y2", 250),
                    MiniJson.intVal(a, "duration_ms", 320));
            case "phone_key" -> execKey(d, MiniJson.str(a, "key", "back"));
            case "phone_input_text" -> execInputText(d, MiniJson.str(a, "text", ""),
                    MiniJson.boolVal(a, "clear_first", false), MiniJson.boolVal(a, "press_enter", false));
            case "phone_launch_app" -> execLaunchApp(d, MiniJson.str(a, "app", ""));
            case "phone_open_url" -> execOpenUrl(d, MiniJson.str(a, "url", ""));
            case "phone_force_stop" -> execForceStop(d, MiniJson.str(a, "package_name", ""));
            case "phone_list_apps" -> execListApps(d, MiniJson.str(a, "query", ""));
            case "phone_list_files" -> execListFiles(d, MiniJson.str(a, "path", "/sdcard"));
            case "phone_tweak" -> execTweak(d, MiniJson.str(a, "action", ""));
            case "phone_shell" -> execShell(d, MiniJson.str(a, "command", ""));
            default -> ToolResult.err("未知工具: " + name);
        };
    }

    // ==================== SOTA 精准感知与 0 误差点击实现 ====================

    /** 一步到位：截屏 + uiautomator 解析 + 在发给 AI 的 1080p 图上绘制 SoM [1][2][3] 编号与 0~1000 标尺。 */
    private ToolResult execObserve(DeviceInfo d) {
        return execScreenshot(d, true);
    }

    private ToolResult execScreenshot(DeviceInfo d, boolean withSoM) {
        try {
            // 1. 优先零延迟直采右侧 60 FPS 实时监控画面（<10ms，且与实时监控 100% 一致）
            BufferedImage liveImg = tryCaptureLiveFrame(d);
            if (liveImg != null && !isMostlyBlack(liveImg)) {
                int[] phys = resolvePhysicalSizeMatchingOrientation(d, liveImg.getWidth(), liveImg.getHeight());
                int origW = phys[0];
                int origH = phys[1];
                int[] sentDims = computeTargetImageSize(origW, origH);
                lastSentSizeCache.put(d.serial(), sentDims);
                List<UiElement> elements = List.of();
                if (withSoM && d.isAndroid() && adb != null) {
                    elements = tryDumpUiElementsAdaptive(d, origW, origH);
                }
                String b64 = encodeAnnotatedJpeg(liveImg, sentDims[0], sentDims[1], 0.84f,
                        withSoM ? elements : List.of(), origW, origH);
                return buildObserveResult(withSoM, elements, b64, origW, origH, sentDims[0], sentDims[1], true);
            }

            // 2. 未开启实时监控（或监控首帧全黑）时，回退 ADB screencap / HDC snapshot_display
            Path tmp = Files.createTempFile("unilink-agent-cap-", d.isAndroid() ? ".png" : ".jpeg");
            try {
                List<UiElement> elements = List.of();
                boolean attemptedUiDump = false;
                if (d.isAndroid()) {
                    if (adb == null) return ToolResult.err("ADB 不可用");
                    String remote = "/data/local/tmp/unilink_agent_cap.png";
                    if (withSoM && !isUiDumpInCooldown(d.serial())) {
                        attemptedUiDump = true;
                        // 先确保截屏成功，再限时 2 秒尝试导出压缩 UI 树（防止美团/大众点评/抖音动态动画卡死 uiautomator）
                        String xml = adb.shell(d.serial(),
                                "screencap -p " + remote
                                        + "; rm -f /data/local/tmp/unilink_ui.xml"
                                        + "; timeout 2 uiautomator dump --compressed /data/local/tmp/unilink_ui.xml >/dev/null 2>&1"
                                        + "; [ -f /data/local/tmp/unilink_ui.xml ] && cat /data/local/tmp/unilink_ui.xml", 8);
                        elements = parseCompactUiXml(xml, 75);
                    } else {
                        adb.shell(d.serial(), "screencap -p " + remote, 10);
                    }
                    AdbClient.AdbResult pull = adb.pull(d.serial(), remote, tmp, 12);
                    if (!pull.ok() || Files.size(tmp) == 0) {
                        return ToolResult.err("截屏拉取失败: " + pull.message());
                    }
                } else {
                    if (hdc == null) return ToolResult.err("HDC 不可用");
                    String remote = "/data/local/tmp/unilink_agent_cap.jpeg";
                    hdc.shell(d.serial(), "snapshot_display -f " + remote, 10);
                    if (!hdc.fileRecv(d.serial(), remote, tmp) || Files.size(tmp) == 0) {
                        return ToolResult.err("鸿蒙截屏失败");
                    }
                }
                BufferedImage img = ImageIO.read(tmp.toFile());
                if (img == null) return ToolResult.err("截屏解码失败");
                int origW = img.getWidth();
                int origH = img.getHeight();
                physSizeCache.put(d.serial(), new int[]{origW, origH});
                int[] sentDims = computeTargetImageSize(origW, origH);
                lastSentSizeCache.put(d.serial(), sentDims);
                if (withSoM) {
                    elements = filterReasonableElements(elements, origW, origH);
                    observedElementsCache.put(d.serial(), elements);
                    if (attemptedUiDump) {
                        noteUiDumpOutcome(d.serial(), !elements.isEmpty());
                    }
                }

                boolean blackScreen = isMostlyBlack(img);
                String b64 = encodeAnnotatedJpeg(img, sentDims[0], sentDims[1], 0.84f,
                        withSoM ? elements : List.of(), origW, origH);

                if (blackScreen) {
                    return new ToolResult(true,
                            "⚠ 检测到全黑画面（可能处于锁屏或银行/支付 FLAG_SECURE 安全页面，请唤醒或人工接管）",
                            b64, origW, origH);
                }
                return buildObserveResult(withSoM, elements, b64, origW, origH, sentDims[0], sentDims[1], false);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (Exception e) {
            return ToolResult.err("感知截屏异常: " + e.getMessage());
        }
    }

    private BufferedImage tryCaptureLiveFrame(DeviceInfo d) {
        Function<DeviceInfo, BufferedImage> provider = liveFrameProvider;
        if (provider == null) return null;
        try {
            BufferedImage img = provider.apply(d);
            return (img != null && img.getWidth() > 0 && img.getHeight() > 0) ? img : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private int[] resolvePhysicalSizeMatchingOrientation(DeviceInfo d, int frameW, int frameH) {
        int[] phys = resolvePhysicalSize(d);
        int pw = phys[0], ph = phys[1];
        boolean frameLandscape = frameW > frameH;
        boolean physLandscape = pw > ph;
        return frameLandscape != physLandscape ? new int[]{ph, pw} : new int[]{pw, ph};
    }

    private boolean isUiDumpInCooldown(String serial) {
        Long until = uiDumpCooldownUntilMs.get(serial);
        return until != null && System.currentTimeMillis() < until;
    }

    private void noteUiDumpOutcome(String serial, boolean hasElements) {
        if (hasElements) {
            uiDumpCooldownUntilMs.remove(serial);
        } else {
            uiDumpCooldownUntilMs.put(serial, System.currentTimeMillis() + UI_DUMP_COOLDOWN_MS);
        }
    }

    private List<UiElement> tryDumpUiElementsAdaptive(DeviceInfo d, int origW, int origH) {
        if (isUiDumpInCooldown(d.serial())) {
            observedElementsCache.put(d.serial(), List.of());
            return List.of();
        }
        String xml = adb.shell(d.serial(),
                "rm -f /data/local/tmp/unilink_ui.xml"
                        + "; timeout 2 uiautomator dump --compressed /data/local/tmp/unilink_ui.xml >/dev/null 2>&1"
                        + "; [ -f /data/local/tmp/unilink_ui.xml ] && cat /data/local/tmp/unilink_ui.xml", 5);
        List<UiElement> elements = filterReasonableElements(parseCompactUiXml(xml, 75), origW, origH);
        observedElementsCache.put(d.serial(), elements);
        noteUiDumpOutcome(d.serial(), !elements.isEmpty());
        return elements;
    }

    /** 计算发给 VLM 的统一标准像素尺寸（竖屏固定宽 720，横屏固定宽 1280，严格保持原屏宽高比）。 */
    static int[] computeTargetImageSize(int origW, int origH) {
        int safeW = Math.max(1, origW);
        int safeH = Math.max(1, origH);
        int targetW = safeW > safeH ? AI_TARGET_LANDSCAPE_W : AI_TARGET_PORTRAIT_W;
        int tw = targetW;
        int th = Math.max(1, (int) Math.round(safeH * (tw / (double) safeW)));
        return new int[]{tw, th};
    }

    private ToolResult buildObserveResult(boolean withSoM, List<UiElement> elements,
                                          String b64, int origW, int origH,
                                          int sentW, int sentH, boolean fromLiveStream) {
        String sourceTag = fromLiveStream ? "（实时监控零延迟直采）" : "";
        String dimHint = "图片像素尺寸 " + sentW + "x" + sentH + "（x: 0~" + sentW + ", y: 0~" + sentH + "）";
        if (withSoM && !elements.isEmpty()) {
            List<Map<String, Object>> table = elements.stream()
                    .map(el -> el.toImagePixelMap(origW, origH, sentW, sentH)).toList();
            String payload = MiniJson.stringify(Map.of(
                    "note", "截屏已叠加 [id] 编号与像素刻度标尺" + sourceTag + "，" + dimHint
                            + "。点击编号请直接用 phone_tap_element(id)；若无编号请直接按图片像素坐标调用 phone_tap(x,y)。",
                    "source", fromLiveStream ? "live_mirror" : "adb_screencap",
                    "image_width", sentW,
                    "image_height", sentH,
                    "element_count", table.size(),
                    "elements", table));
            return new ToolResult(true, payload, b64, origW, origH);
        }
        String note = "截屏成功" + sourceTag + "，" + dimHint
                + "（顶部与左侧标尺数字即为对应像素坐标）。请直接按图片像素坐标调用 phone_tap / phone_swipe。";
        return new ToolResult(true, note, b64, origW, origH);
    }

    private ToolResult execTapElement(DeviceInfo d, int id) {
        if (!d.isAndroid() || adb == null) return ToolResult.err("控件编号点击仅支持 Android");
        List<UiElement> list = observedElementsCache.getOrDefault(d.serial(), List.of());
        if (list.isEmpty()) {
            execUiTree(d);
            list = observedElementsCache.getOrDefault(d.serial(), List.of());
        }
        UiElement target = list.stream().filter(e -> e.index() == id).findFirst().orElse(null);
        if (target == null) {
            return ToolResult.err("未找到编号 id=" + id + " 的控件，请先调用 phone_observe 刷新界面");
        }
        int[] wh = resolvePhysicalSize(d);
        int nx = physToNorm(target.cx(), wh[0]);
        int ny = physToNorm(target.cy(), wh[1]);
        adb.shell(d.serial(), "input tap " + target.cx() + " " + target.cy(), 6);
        String name = !target.text().isEmpty() ? target.text() : (!target.desc().isEmpty() ? target.desc() : target.type());
        return ToolResult.okTap("✅ 已精准点击控件 [" + id + "]「" + name + "」(物理 " + target.cx() + "," + target.cy() + " / 归一化 " + nx + "," + ny + ")", nx, ny);
    }

    private ToolResult execTapText(DeviceInfo d, String text, int matchIndex) {
        if (!d.isAndroid() || adb == null) return ToolResult.err("按文字直点仅支持 Android");
        if (text == null || text.isBlank()) return ToolResult.err("目标文字不能为空");
        // 每次限时 3 秒拉取最新压缩 UI 树，避免动态动画页卡死 10 秒
        String xml = adb.shell(d.serial(),
                "rm -f /data/local/tmp/unilink_ui.xml"
                        + "; timeout 3 uiautomator dump --compressed /data/local/tmp/unilink_ui.xml >/dev/null 2>&1"
                        + "; [ -f /data/local/tmp/unilink_ui.xml ] && cat /data/local/tmp/unilink_ui.xml", 6);
        int[] wh = resolvePhysicalSize(d);
        List<UiElement> list = filterReasonableElements(parseCompactUiXml(xml, 100), wh[0], wh[1]);
        if (!list.isEmpty()) observedElementsCache.put(d.serial(), list);

        UiElement found = findElementByText(list, text, matchIndex);
        if (found == null) {
            return ToolResult.err("当前页面控件树中未找到包含「" + text + "」的元素，请调用 phone_observe 查看编号或坐标");
        }
        int nx = physToNorm(found.cx(), wh[0]);
        int ny = physToNorm(found.cy(), wh[1]);
        adb.shell(d.serial(), "input tap " + found.cx() + " " + found.cy(), 6);
        String matched = !found.text().isEmpty() ? found.text() : found.desc();
        return ToolResult.okTap("✅ 已按文字精准点击「" + matched + "」(物理 " + found.cx() + "," + found.cy() + " / 归一化 " + nx + "," + ny + ")", nx, ny);
    }

    static UiElement findElementByText(List<UiElement> list, String query, int index) {
        if (list == null || query == null || query.isBlank()) return null;
        String q = query.trim().toLowerCase();
        List<UiElement> exact = new ArrayList<>();
        List<UiElement> partial = new ArrayList<>();
        for (UiElement e : list) {
            String t = e.text().toLowerCase();
            String desc = e.desc().toLowerCase();
            if (t.equals(q) || desc.equals(q)) exact.add(e);
            else if (t.contains(q) || desc.contains(q)) partial.add(e);
        }
        List<UiElement> pool = !exact.isEmpty() ? exact : partial;
        if (pool.isEmpty()) return null;
        int idx = Math.max(0, Math.min(pool.size() - 1, index));
        return pool.get(idx);
    }

    private int[] resolveSentImageSize(DeviceInfo d, int[] phys) {
        int[] cached = lastSentSizeCache.get(d.serial());
        if (cached != null && cached[0] > 0 && cached[1] > 0) return cached;
        return computeTargetImageSize(phys[0], phys[1]);
    }

    private ToolResult execTapNormalized(DeviceInfo d, int imgX, int imgY) {
        int[] wh = resolvePhysicalSize(d);
        int[] sent = resolveSentImageSize(d, wh);
        int px = imgToPhys(imgX, sent[0], wh[0]);
        int py = imgToPhys(imgY, sent[1], wh[1]);
        int nx = physToNorm(px, wh[0]);
        int ny = physToNorm(py, wh[1]);
        if (d.isAndroid()) {
            adb.shell(d.serial(), "input tap " + px + " " + py, 6);
        } else {
            hdc.shell(d.serial(), "uinput -T -c " + px + " " + py, 6);
        }
        return ToolResult.okTap("已点击图片像素 (" + imgX + ", " + imgY + ") / " + sent[0] + "x" + sent[1]
                + " -> 物理 (" + px + ", " + py + ")", nx, ny);
    }

    private ToolResult execLongPressNormalized(DeviceInfo d, int imgX, int imgY, int ms) {
        int[] wh = resolvePhysicalSize(d);
        int[] sent = resolveSentImageSize(d, wh);
        int px = imgToPhys(imgX, sent[0], wh[0]);
        int py = imgToPhys(imgY, sent[1], wh[1]);
        int nx = physToNorm(px, wh[0]);
        int ny = physToNorm(py, wh[1]);
        int dur = Math.max(200, Math.min(5000, ms));
        if (d.isAndroid()) {
            adb.shell(d.serial(), "input swipe " + px + " " + py + " " + px + " " + py + " " + dur, 8);
        } else {
            hdc.shell(d.serial(), "uinput -T -m " + px + " " + py + " " + px + " " + py + " " + dur, 8);
        }
        return ToolResult.okTap("已长按图片像素 (" + imgX + ", " + imgY + ") " + dur + "ms", nx, ny);
    }

    private ToolResult execSwipeNormalized(DeviceInfo d, int ix1, int iy1, int ix2, int iy2, int ms) {
        int[] wh = resolvePhysicalSize(d);
        int[] sent = resolveSentImageSize(d, wh);
        int px1 = imgToPhys(ix1, sent[0], wh[0]);
        int py1 = imgToPhys(iy1, sent[1], wh[1]);
        int px2 = imgToPhys(ix2, sent[0], wh[0]);
        int py2 = imgToPhys(iy2, sent[1], wh[1]);
        int dur = Math.max(80, Math.min(3000, ms));
        if (d.isAndroid()) {
            adb.shell(d.serial(), "input swipe " + px1 + " " + py1 + " " + px2 + " " + py2 + " " + dur, 8);
        } else {
            hdc.shell(d.serial(), "uinput -T -m " + px1 + " " + py1 + " " + px2 + " " + py2 + " " + dur, 8);
        }
        return ToolResult.ok("已滑动 (" + ix1 + "," + iy1 + ") -> (" + ix2 + "," + iy2 + ") [物理 "
                + px1 + "," + py1 + " -> " + px2 + "," + py2 + "]");
    }

    private int[] resolvePhysicalSize(DeviceInfo d) {
        int[] cached = physSizeCache.get(d.serial());
        if (cached != null && cached[0] > 0 && cached[1] > 0) return cached;
        if (d.isAndroid() && adb != null) {
            var opt = adb.screenSize(d.serial());
            if (opt.isPresent()) {
                physSizeCache.put(d.serial(), opt.get());
                return opt.get();
            }
        } else if (!d.isAndroid() && hdc != null) {
            var opt = hdc.screenSize(d.serial());
            if (opt.isPresent()) {
                int[] wh = new int[]{opt.get()[0], opt.get()[1]};
                physSizeCache.put(d.serial(), wh);
                return wh;
            }
        }
        return new int[]{1080, 2400};
    }

    private ToolResult execUiTree(DeviceInfo d) {
        if (!d.isAndroid() || adb == null) {
            return ToolResult.err("精简 UI 控件树目前仅支持 Android（鸿蒙请使用 phone_observe）");
        }
        String xml = adb.shell(d.serial(),
                "rm -f /data/local/tmp/unilink_ui.xml"
                        + "; timeout 3 uiautomator dump --compressed /data/local/tmp/unilink_ui.xml >/dev/null 2>&1"
                        + "; [ -f /data/local/tmp/unilink_ui.xml ] && cat /data/local/tmp/unilink_ui.xml", 6);
        if (xml == null || !xml.contains("<node")) {
            return ToolResult.err("未能导出 UI 控件树（屏幕可能熄屏、动画中或为游戏/WebView，请使用 phone_observe）");
        }
        int[] wh = resolvePhysicalSize(d);
        int[] sent = resolveSentImageSize(d, wh);
        List<UiElement> elements = filterReasonableElements(parseCompactUiXml(xml, 90), wh[0], wh[1]);
        observedElementsCache.put(d.serial(), elements);
        List<Map<String, Object>> compact = elements.stream()
                .map(el -> el.toImagePixelMap(wh[0], wh[1], sent[0], sent[1])).toList();
        return ToolResult.ok(MiniJson.stringify(Map.of(
                "note", "可直接用 phone_tap_element(id) 零误差点击，或用 xy（对应 " + sent[0] + "x" + sent[1] + " 图片像素坐标）",
                "image_width", sent[0],
                "image_height", sent[1],
                "element_count", compact.size(),
                "elements", compact)));
    }

    /** 过滤掉占满全屏的无意义父容器，并对可见交互元素重新连续编号 [1..N]。 */
    static List<UiElement> filterReasonableElements(List<UiElement> raw, int physW, int physH) {
        if (raw == null || raw.isEmpty()) return List.of();
        long screenArea = Math.max(1L, (long) physW * physH);
        List<UiElement> out = new ArrayList<>();
        int nextId = 1;
        for (UiElement e : raw) {
            long area = (long) (e.x2() - e.x1()) * (e.y2() - e.y1());
            // 跳过覆盖 >75% 屏幕且无文字的大背景容器（如 RecyclerView / FrameLayout）
            if (area > screenArea * 0.75 && e.text().isEmpty() && e.desc().isEmpty()) continue;
            // 合并与上一个元素中心几乎完全重合且内容为空的重复嵌套包装
            boolean dup = false;
            for (UiElement prev : out) {
                if (Math.abs(prev.cx() - e.cx()) <= 10 && Math.abs(prev.cy() - e.cy()) <= 10
                        && prev.text().equals(e.text()) && prev.desc().equals(e.desc())) {
                    dup = true;
                    break;
                }
            }
            if (dup) continue;
            out.add(new UiElement(nextId++, e.type(), e.text(), e.desc(), e.id(),
                    e.clickable(), e.editable(), e.scrollable(),
                    e.cx(), e.cy(), e.x1(), e.y1(), e.x2(), e.y2()));
            if (out.size() >= 60) break;
        }
        return out;
    }

    static List<UiElement> parseCompactUiXml(String xml, int limit) {
        List<UiElement> out = new ArrayList<>();
        if (xml == null || xml.isBlank()) return out;
        Matcher nm = NODE_PAT.matcher(xml);
        int idx = 1;
        while (nm.find() && out.size() < limit) {
            String attrsStr = nm.group(1);
            Map<String, String> attrs = new LinkedHashMap<>();
            Matcher am = ATTR_PAT.matcher(attrsStr);
            while (am.find()) attrs.put(am.group(1), unescapeXml(am.group(2)));
            String text = attrs.getOrDefault("text", "").trim();
            String desc = attrs.getOrDefault("content-desc", "").trim();
            String cls = shortClass(attrs.getOrDefault("class", ""));
            String resId = shortResId(attrs.getOrDefault("resource-id", ""));
            boolean click = "true".equals(attrs.get("clickable"));
            boolean scroll = "true".equals(attrs.get("scrollable"));
            boolean edit = cls.contains("EditText") || "true".equals(attrs.get("focused"));
            if (text.isEmpty() && desc.isEmpty() && !click && !edit && !scroll) continue;
            Matcher bm = BOUNDS_PAT.matcher(attrs.getOrDefault("bounds", ""));
            if (!bm.find()) continue;
            int x1 = Integer.parseInt(bm.group(1));
            int y1 = Integer.parseInt(bm.group(2));
            int x2 = Integer.parseInt(bm.group(3));
            int y2 = Integer.parseInt(bm.group(4));
            if (x2 - x1 < 8 || y2 - y1 < 8) continue;
            out.add(new UiElement(idx++, cls, truncate(text, 50), truncate(desc, 50), resId,
                    click, edit, scroll, (x1 + x2) / 2, (y1 + y2) / 2, x1, y1, x2, y2));
        }
        return out;
    }

    // ==================== 其余通用手机工具 ====================

    private ToolResult execListDevices() {
        List<DeviceInfo> all = devicesSupplier != null ? devicesSupplier.get() : List.of();
        DeviceInfo active = activeDevice();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DeviceInfo d : all) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("serial", d.serial());
            m.put("name", d.displayName());
            m.put("platform", d.platform().label());
            m.put("active", active != null && active.serial().equals(d.serial()));
            rows.add(m);
        }
        return ToolResult.ok(MiniJson.stringify(Map.of("count", rows.size(), "devices", rows)));
    }

    private ToolResult execFocusedApp(DeviceInfo d) {
        DeviceTweaksService.FocusedApp f = tweaks.queryFocusedApp(d, adb, hdc);
        return ToolResult.ok(MiniJson.stringify(Map.of("package", f.packageName(), "activity", f.activity())));
    }

    private ToolResult execNotifications(DeviceInfo d) {
        if (!d.isAndroid() || adb == null) return ToolResult.err("通知栏读取目前支持 Android 设备");
        String raw = adb.shell(d.serial(),
                "dumpsys notification --noredact 2>/dev/null | grep -E 'pkg=|android\\.title=|android\\.text=' | head -n 90", 8);
        List<Map<String, Object>> items = parseQuickNotifications(raw, 20);
        return ToolResult.ok(MiniJson.stringify(Map.of("count", items.size(), "notifications", items)));
    }

    static List<Map<String, Object>> parseQuickNotifications(String raw, int limit) {
        List<Map<String, Object>> list = new ArrayList<>();
        if (raw == null || raw.isBlank()) return list;
        String pkg = "", title = "", text = "";
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.contains("pkg=")) {
                if (!pkg.isEmpty() && (!title.isEmpty() || !text.isEmpty())) {
                    list.add(Map.of("pkg", pkg, "title", title, "text", text));
                    if (list.size() >= limit) break;
                }
                Matcher pm = Pattern.compile("pkg=([^\\s,}]+)").matcher(t);
                pkg = pm.find() ? pm.group(1) : "";
                title = "";
                text = "";
            } else if (t.contains("android.title=")) {
                title = extractExtraValue(t, "android.title=");
            } else if (t.contains("android.text=")) {
                text = extractExtraValue(t, "android.text=");
            }
        }
        if (list.size() < limit && !pkg.isEmpty() && (!title.isEmpty() || !text.isEmpty())) {
            list.add(Map.of("pkg", pkg, "title", title, "text", text));
        }
        return list;
    }

    private static String extractExtraValue(String line, String key) {
        int i = line.indexOf(key);
        if (i < 0) return "";
        String val = line.substring(i + key.length()).trim();
        if (val.startsWith("String (") || val.startsWith("SpannableString (")) {
            int open = val.indexOf('(');
            int close = val.lastIndexOf(')');
            if (close > open) {
                String after = val.substring(close + 1).trim();
                if (after.startsWith(":")) after = after.substring(1).trim();
                val = !after.isEmpty() ? after : val.substring(open + 1, close).trim();
            }
        }
        return "null".equals(val) ? "" : truncate(val, 140);
    }

    private ToolResult execDeviceStatus(DeviceInfo d) {
        DeviceTweaksService.DeviceProfile p = tweaks.queryDeviceProfile(d, adb, hdc);
        DeviceTweaksService.BatteryDetails b = tweaks.queryBatteryDetails(d, adb, hdc);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("device", p.model());
        m.put("os", p.osVersion());
        m.put("display", p.displayInfo());
        m.put("storage", p.storageInfo());
        m.put("uptime", p.uptime());
        m.put("battery_level", b.level());
        m.put("battery_temp_c", b.tempC());
        m.put("battery_status", b.statusText());
        m.put("battery_plugged", b.pluggedText());
        return ToolResult.ok(MiniJson.stringify(m));
    }

    private ToolResult execKey(DeviceInfo d, String key) {
        int ak, hk;
        switch (key.trim().toLowerCase()) {
            case "back" -> { ak = 4; hk = 2; }
            case "home" -> { ak = 3; hk = 1; }
            case "recent", "recents", "app_switch" -> { ak = 187; hk = 2078; }
            case "enter", "search" -> { ak = 66; hk = 2054; }
            case "wake", "wakeup" -> { ak = 224; hk = 18; }
            case "lock", "power" -> { ak = 26; hk = 18; }
            case "vol_up" -> { ak = 24; hk = 16; }
            case "vol_down" -> { ak = 25; hk = 17; }
            case "delete", "backspace" -> { ak = 67; hk = 2055; }
            default -> { return ToolResult.err("不支持的按键名: " + key); }
        }
        DeviceTweaksService.ActionResult r = tweaks.sendKeyEvent(d, adb, hdc, ak, hk, false);
        return r.ok() ? ToolResult.ok(r.message()) : ToolResult.err(r.message());
    }

    public ToolResult execInputText(DeviceInfo d, String text, boolean clearFirst, boolean pressEnter) {
        if (text == null) text = "";
        if (!d.isAndroid() || adb == null) return ToolResult.err("零安装剪贴板中文输入目前支持 Android 设备");
        ensureHelperPushed(d.serial());
        String prevB64 = "";
        String getOut = adb.shell(d.serial(),
                "CLASSPATH=" + REMOTE_HELPER + " app_process / com.unilink.IconHelper --get-clipboard", 6);
        if (getOut != null && getOut.contains("CLIP\t")) {
            prevB64 = getOut.substring(getOut.indexOf("CLIP\t") + 5).lines().findFirst().orElse("").trim();
        }
        String b64 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        String setOut = adb.shell(d.serial(),
                "CLASSPATH=" + REMOTE_HELPER + " app_process / com.unilink.IconHelper --set-clipboard " + b64, 6);
        if (setOut == null || !setOut.contains("CLIP_OK")) {
            return ToolResult.err("剪贴板写入失败: " + setOut);
        }
        StringBuilder pasteCmd = new StringBuilder();
        if (clearFirst) pasteCmd.append("input keycombination 113 29 2>/dev/null; input keyevent 67; ");
        pasteCmd.append("input keyevent 279");
        if (pressEnter) pasteCmd.append("; sleep 0.15; input keyevent 66");
        adb.shell(d.serial(), pasteCmd.toString(), 6);
        if (!prevB64.isEmpty()) {
            adb.shell(d.serial(),
                    "sleep 0.2; CLASSPATH=" + REMOTE_HELPER + " app_process / com.unilink.IconHelper --set-clipboard " + prevB64, 6);
        }
        return ToolResult.ok("已通过零安装剪贴板输入文本：" + truncate(text, 60) + (pressEnter ? " 并按下回车" : ""));
    }

    private ToolResult execLaunchApp(DeviceInfo d, String appQuery) {
        if (appQuery == null || appQuery.isBlank()) return ToolResult.err("请提供应用名称或包名");
        String q = appQuery.trim();
        String pkg = q;
        if (!q.contains(".") && d.isAndroid() && adb != null) {
            List<AndroidAppCatalog.AppItem> catalog = AndroidAppCatalog.listApps(adb, d.serial());
            String lower = q.toLowerCase();
            pkg = catalog.stream()
                    .filter(it -> it.label().toLowerCase().contains(lower) || it.packageName().toLowerCase().contains(lower))
                    .map(AndroidAppCatalog.AppItem::packageName)
                    .findFirst().orElse(q);
        }
        DeviceTweaksService.ActionResult r = tweaks.launchApp(d, adb, hdc, pkg);
        return r.ok() ? ToolResult.ok(r.message()) : ToolResult.err(r.message());
    }

    private ToolResult execOpenUrl(DeviceInfo d, String url) {
        if (url == null || url.isBlank()) return ToolResult.err("URL 不能为空");
        String q = "'" + url.trim().replace("'", "'\\''") + "'";
        if (d.isAndroid()) adb.shell(d.serial(), "am start -a android.intent.action.VIEW -d " + q, 8);
        else hdc.shell(d.serial(), "aa start -A ohos.want.action.viewData -U " + q, 8);
        return ToolResult.ok("已打开链接: " + url);
    }

    private ToolResult execForceStop(DeviceInfo d, String pkg) {
        if (!d.isAndroid() || adb == null) return ToolResult.err("仅支持 Android 设备");
        DeviceTweaksService.ActionResult r = tweaks.forceStopApp(adb, d.serial(), pkg);
        return r.ok() ? ToolResult.ok(r.message()) : ToolResult.err(r.message());
    }

    private ToolResult execListApps(DeviceInfo d, String query) {
        List<DeviceTweaksService.ManagedApp> apps = d.isAndroid()
                ? tweaks.listAndroidApps(adb, d.serial())
                : tweaks.listHarmonyApps(hdc, d.serial());
        String kw = query == null ? "" : query.trim().toLowerCase();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var app : apps) {
            if (app.systemApp() && kw.isEmpty()) continue;
            if (!kw.isEmpty() && !app.label().toLowerCase().contains(kw)
                    && !app.packageName().toLowerCase().contains(kw)) continue;
            rows.add(Map.of("label", app.label(), "pkg", app.packageName(), "disabled", app.disabled()));
            if (rows.size() >= 60) break;
        }
        return ToolResult.ok(MiniJson.stringify(Map.of("count", rows.size(), "apps", rows)));
    }

    private ToolResult execListFiles(DeviceInfo d, String path) {
        String dir = (path == null || path.isBlank()) ? "/sdcard" : path.trim();
        String q = "'" + dir.replace("'", "'\\''") + "'";
        String out = d.isAndroid()
                ? adb.shell(d.serial(), "ls -la " + q + " 2>&1 | head -n 50", 8)
                : hdc.shell(d.serial(), "ls -la " + q + " 2>&1 | head -n 50", 8);
        return ToolResult.ok(out);
    }

    private ToolResult execTweak(DeviceInfo d, String action) {
        if (!d.isAndroid() || adb == null) return ToolResult.err("快捷微调仅支持 Android");
        DeviceTweaksService.ActionResult r = switch (action.trim().toLowerCase()) {
            case "monochrome_on" -> tweaks.setMonochromeMode(adb, d.serial(), true);
            case "monochrome_off" -> tweaks.setMonochromeMode(adb, d.serial(), false);
            case "anim_fast" -> tweaks.setAnimationScale(adb, d.serial(), 0.5);
            case "anim_default" -> tweaks.setAnimationScale(adb, d.serial(), 1.0);
            case "wifi_fix" -> tweaks.fixWifiCaptivePortal(adb, d.serial());
            case "immersive_full" -> tweaks.setImmersiveMode(adb, d.serial(), "full", "*");
            case "immersive_reset" -> tweaks.setImmersiveMode(adb, d.serial(), "reset", "");
            default -> new DeviceTweaksService.ActionResult(false, "未知微调指令: " + action);
        };
        return r.ok() ? ToolResult.ok(r.message()) : ToolResult.err(r.message());
    }

    private ToolResult execShell(DeviceInfo d, String command) {
        if (!allowShellTool) return ToolResult.err("Shell 工具未开启，请先在设置中勾选「允许 AI 调用 phone_shell」");
        String out = d.isAndroid() ? adb.shell(d.serial(), command, 15) : hdc.shell(d.serial(), command, 15);
        return ToolResult.ok(out == null || out.isBlank() ? "(无输出)" : truncate(out, 3000));
    }

    private void ensureHelperPushed(String serial) {
        if (PUSHED_SERIALS.contains(serial)) return;
        Path jar = AdbLocator.locateIconHelper();
        if (jar != null && Files.isRegularFile(jar) && adb != null) {
            AdbClient.AdbResult r = adb.push(serial, jar, REMOTE_HELPER, 15);
            if (r.ok()) PUSHED_SERIALS.add(serial);
        }
    }

    // ==================== 统一像素坐标系 SoM 标注 + 像素刻度标尺图像编码 ====================

    private static String encodeAnnotatedJpeg(BufferedImage src, int tw, int th, float quality,
                                              List<UiElement> elements, int origW, int origH) throws Exception {
        BufferedImage canvas = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.drawImage(src, 0, 0, tw, th, null);

        // 1. 像素刻度标尺与极淡参考网格（标尺数字直接等于图片真实像素坐标 0..tw / 0..th，与所有 VLM 原生视觉定位 100% 统一）
        drawRulerOverlay(g, tw, th);

        // 2. Set-of-Mark (SoM) 编号框与高对比小徽章（仅绘制在发给 AI 的图片上）
        if (elements != null && !elements.isEmpty() && origW > 0 && origH > 0) {
            double sx = tw / (double) origW;
            double sy = th / (double) origH;
            Font badgeFont = new Font("SansSerif", Font.BOLD, Math.max(13, tw / 56));
            g.setFont(badgeFont);
            FontMetrics fm = g.getFontMetrics();
            g.setStroke(new BasicStroke(Math.max(1.5f, tw / 480f)));

            for (UiElement el : elements) {
                int bx = (int) Math.round(el.x1() * sx);
                int by = (int) Math.round(el.y1() * sy);
                int bw = Math.max(8, (int) Math.round((el.x2() - el.x1()) * sx));
                int bh = Math.max(8, (int) Math.round((el.y2() - el.y1()) * sy));
                Color c = SOM_COLORS[(el.index() - 1) % SOM_COLORS.length];

                // 细边框
                g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 195));
                g.drawRect(bx, by, bw, bh);

                // 高对比实心数字编号徽章 [id]
                String tag = String.valueOf(el.index());
                int padX = 5;
                int tagW = fm.stringWidth(tag) + padX * 2;
                int tagH = fm.getHeight();
                int tx = Math.max(2, Math.min(tw - tagW - 2, bx));
                int ty = Math.max(2, Math.min(th - tagH - 2, by));
                g.setColor(c);
                g.fillRoundRect(tx, ty, tagW, tagH, 6, 6);
                g.setColor(Color.WHITE);
                g.drawString(tag, tx + padX, ty + fm.getAscent());
            }
        }
        g.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream(65536);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(baos)) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(canvas, null, null), param);
        } finally {
            writer.dispose();
        }
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    private static void drawRulerOverlay(Graphics2D g, int tw, int th) {
        Font rulerFont = new Font("Monospaced", Font.BOLD, Math.max(12, tw / 58));
        g.setFont(rulerFont);
        FontMetrics fm = g.getFontMetrics();
        g.setStroke(new BasicStroke(1f));
        int step = 100;
        for (int x = step; x <= tw - 32; x += step) {
            g.setColor(new Color(56, 189, 248, 34));
            g.drawLine(x, 0, x, th);
            String lbl = String.valueOf(x);
            int lw = fm.stringWidth(lbl) + 6;
            int lh = fm.getHeight();
            g.setColor(new Color(15, 23, 42, 170));
            g.fillRect(x - lw / 2, 1, lw, lh);
            g.setColor(new Color(224, 242, 254, 240));
            g.drawString(lbl, x - lw / 2 + 3, 1 + fm.getAscent());
        }
        for (int y = step; y <= th - 24; y += step) {
            g.setColor(new Color(56, 189, 248, 34));
            g.drawLine(0, y, tw, y);
            String lbl = String.valueOf(y);
            int lw = fm.stringWidth(lbl) + 6;
            int lh = fm.getHeight();
            g.setColor(new Color(15, 23, 42, 170));
            g.fillRect(1, y - lh / 2, lw, lh);
            g.setColor(new Color(224, 242, 254, 240));
            g.drawString(lbl, 4, y - lh / 2 + fm.getAscent());
        }
    }

    private static boolean isMostlyBlack(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int stepX = Math.max(1, w / 16), stepY = Math.max(1, h / 16);
        int total = 0, dark = 0;
        for (int y = stepY; y < h; y += stepY) {
            for (int x = stepX; x < w; x += stepX) {
                int rgb = img.getRGB(x, y);
                int lum = ((rgb >> 16) & 0xff) + ((rgb >> 8) & 0xff) + (rgb & 0xff);
                total++;
                if (lum < 18) dark++;
            }
        }
        return total > 0 && dark >= total * 0.96;
    }

    private static Map<String, Object> tool(String name, String desc, Map<String, Object> props, List<String> req) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        if (!req.isEmpty()) schema.put("required", req);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", desc);
        m.put("inputSchema", schema);
        return m;
    }

    private static Map<String, Object> strProp(String desc) { return Map.of("type", "string", "description", desc); }
    private static Map<String, Object> intProp(String desc) { return Map.of("type", "integer", "description", desc); }
    private static Map<String, Object> boolProp(String desc) { return Map.of("type", "boolean", "description", desc); }
    private static String shortClass(String cls) { int d = cls.lastIndexOf('.'); return d >= 0 ? cls.substring(d + 1) : cls; }
    private static String shortResId(String id) { int s = id.lastIndexOf('/'); return s >= 0 ? id.substring(s + 1) : id; }
    private static String unescapeXml(String s) { return s.replace("&quot;", "\"").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&apos;", "'"); }
    private static String truncate(String s, int max) { return s == null ? "" : (s.length() <= max ? s : s.substring(0, max) + "…"); }
}
