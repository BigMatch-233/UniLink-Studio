package com.hnscrcpy.lab;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 自动化控机脚本管理与轻量解释执行引擎（支持 ADB & HDC 双端自动路由）。
 * 支持语法：
 * - {@code adb shell <cmd>} / {@code hdc shell <cmd>} / 直接裸 shell 命令
 * - {@code echo <msg>}、{@code rem <注释>} / {@code # <注释>}、{@code @echo off}
 * - {@code set KEY=VAL} 与 {@code %KEY%} 变量替换
 * - {@code timeout /t <秒>} / {@code sleep <秒>}（支持小数秒）
 * - {@code repeat <次数>} ... {@code end} 循环块，以及 {@code for /l %%i in (start,step,end) do <cmd>}
 */
public final class LabScriptRunner {

    private static final Pattern FOR_L_PAT = Pattern.compile(
            "^for\\s+/l\\s+%{1,2}([a-zA-Z])\\s+in\\s*\\(\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\)\\s+do\\s+(.+)$",
            Pattern.CASE_INSENSITIVE);

    @FunctionalInterface
    public interface ShellExecutor {
        String exec(String shellCmd);
    }

    private final Path scriptDir;

    public LabScriptRunner() {
        this(Path.of(System.getProperty("user.home"), ".hnscrcpy", "scripts"));
    }

    public LabScriptRunner(Path scriptDir) {
        this.scriptDir = scriptDir;
        ensureDefaultScripts();
    }

    public Path scriptDir() {
        return scriptDir;
    }

    private void ensureDefaultScripts() {
        try {
            Files.createDirectories(scriptDir);
            try (var stream = Files.list(scriptDir)) {
                if (stream.findAny().isPresent()) return;
            }
            saveScript("快捷设备体检.txt", """
                    @echo off
                    echo === 开始快速体检 ===
                    adb shell getprop ro.product.model
                    adb shell wm size
                    adb shell dumpsys battery | head -n 10
                    echo === 体检完成 ===""");
            saveScript("定时亮屏打卡示例.txt", """
                    # 支持 repeat N ... end 循环与 sleep 延时
                    echo 唤醒屏幕并返回桌面
                    input keyevent 224
                    sleep 0.5
                    input keyevent 3
                    repeat 2
                      echo 向上滑动一屏
                      input swipe 540 1600 540 600 300
                      sleep 1
                    end
                    echo 脚本执行完毕""");
        } catch (IOException ignored) {
        }
    }

    public List<String> listScripts() {
        List<String> names = new ArrayList<>();
        try {
            Files.createDirectories(scriptDir);
            try (var stream = Files.list(scriptDir)) {
                stream.filter(Files::isRegularFile)
                        .map(p -> p.getFileName().toString())
                        .sorted(Comparator.naturalOrder())
                        .forEach(names::add);
            }
        } catch (IOException ignored) {
        }
        return names;
    }

    public String loadScript(String name) {
        if (name == null || name.isBlank()) return "";
        try {
            Path p = scriptDir.resolve(sanitizeName(name));
            return Files.isRegularFile(p) ? Files.readString(p, StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            return "";
        }
    }

    public boolean saveScript(String name, String content) {
        if (name == null || name.isBlank()) return false;
        try {
            Files.createDirectories(scriptDir);
            String safe = sanitizeName(name);
            if (!safe.contains(".")) safe += ".txt";
            Files.writeString(scriptDir.resolve(safe), content == null ? "" : content, StandardCharsets.UTF_8);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public boolean deleteScript(String name) {
        if (name == null || name.isBlank()) return false;
        try {
            return Files.deleteIfExists(scriptDir.resolve(sanitizeName(name)));
        } catch (IOException e) {
            return false;
        }
    }

    /** 在指定设备上执行脚本文本（可随时通过 cancelled 标志中止）。 */
    public void execute(String scriptText, DeviceInfo device, AdbClient adb, HdcClient hdc,
                        AtomicBoolean cancelled, Consumer<String> logger) {
        if (device == null) {
            logger.accept("! 请先选择一台在线设备");
            return;
        }
        ShellExecutor exec = cmd -> device.isAndroid()
                ? (adb != null ? adb.shell(device.serial(), cmd, 25) : "ADB 不可用")
                : (hdc != null ? hdc.shell(device.serial(), cmd, 25) : "HDC 不可用");
        executeWithExecutor(scriptText, exec, cancelled, logger);
    }

    /** 可测试的无设备依赖执行入口。 */
    public void executeWithExecutor(String scriptText, ShellExecutor exec,
                                    AtomicBoolean cancelled, Consumer<String> logger) {
        if (scriptText == null || scriptText.isBlank()) {
            logger.accept("(脚本内容为空)");
            return;
        }
        List<String> lines = new ArrayList<>();
        for (String l : scriptText.replace("\r\n", "\n").split("\n")) {
            lines.add(l.trim());
        }
        Map<String, String> vars = new LinkedHashMap<>();
        runBlock(lines, 0, lines.size(), vars, exec, cancelled, logger);
        if (cancelled.get()) {
            logger.accept("⏹ 脚本已手动中止");
        } else {
            logger.accept("✔ 脚本执行完成");
        }
    }

    private void runBlock(List<String> lines, int start, int end, Map<String, String> vars,
                          ShellExecutor exec, AtomicBoolean cancelled, Consumer<String> logger) {
        int i = start;
        while (i < end && !cancelled.get()) {
            String raw = lines.get(i);
            if (raw.isEmpty() || raw.startsWith("#") || raw.startsWith("::")
                    || raw.toLowerCase().startsWith("rem ")
                    || raw.equalsIgnoreCase("rem")
                    || raw.equalsIgnoreCase("@echo off")
                    || raw.equalsIgnoreCase("echo off")) {
                i++;
                continue;
            }
            if (raw.toLowerCase().startsWith("repeat ")) {
                int times = parsePositiveInt(raw.substring(7).trim(), 1);
                int matchEnd = findMatchingEnd(lines, i + 1, end);
                for (int k = 1; k <= times && !cancelled.get(); k++) {
                    vars.put("ITER", String.valueOf(k));
                    runBlock(lines, i + 1, matchEnd, vars, exec, cancelled, logger);
                }
                i = matchEnd + 1;
                continue;
            }
            if (raw.equalsIgnoreCase("end")) {
                i++;
                continue;
            }
            executeSingleLine(raw, vars, exec, cancelled, logger);
            i++;
        }
    }

    private void executeSingleLine(String raw, Map<String, String> vars, ShellExecutor exec,
                                   AtomicBoolean cancelled, Consumer<String> logger) {
        String line = expandVars(raw, vars);
        String lower = line.toLowerCase();

        // for /l %%i in (1,1,5) do ...
        Matcher fm = FOR_L_PAT.matcher(line);
        if (fm.matches()) {
            String varName = fm.group(1);
            int s = Integer.parseInt(fm.group(2));
            int step = Integer.parseInt(fm.group(3));
            int e = Integer.parseInt(fm.group(4));
            String body = fm.group(5).trim();
            if (step == 0) return;
            for (int v = s; (step > 0 ? v <= e : v >= e) && !cancelled.get(); v += step) {
                String expanded = body.replace("%%" + varName, String.valueOf(v))
                        .replace("%" + varName, String.valueOf(v));
                executeSingleLine(expanded, vars, exec, cancelled, logger);
            }
            return;
        }

        if (lower.startsWith("echo ")) {
            logger.accept("▸ " + line.substring(5));
            return;
        }
        if (lower.equals("echo.")) {
            logger.accept("");
            return;
        }
        if (lower.startsWith("set ")) {
            String expr = line.substring(4).trim();
            if (expr.toLowerCase().startsWith("/a ")) expr = expr.substring(3).trim();
            int eq = expr.indexOf('=');
            if (eq > 0) {
                vars.put(expr.substring(0, eq).trim(), expr.substring(eq + 1).trim());
            }
            return;
        }
        if (lower.startsWith("sleep ") || lower.startsWith("timeout ")) {
            double sec = parseDelaySeconds(line);
            logger.accept("⏳ 延时 " + sec + "s");
            sleepInterruptible((long) (sec * 1000), cancelled);
            return;
        }

        String shellCmd = stripDevicePrefix(line);
        if (shellCmd.isEmpty()) return;
        logger.accept("$ " + shellCmd);
        String out = exec.exec(shellCmd);
        if (out != null && !out.isBlank()) {
            logger.accept(out.trim());
        }
    }

    static String stripDevicePrefix(String line) {
        String t = line.trim();
        String lower = t.toLowerCase();
        if (lower.startsWith("adb shell ")) return t.substring(10).trim();
        if (lower.startsWith("hdc shell ")) return t.substring(10).trim();
        if (lower.startsWith("shell ")) return t.substring(6).trim();
        return t;
    }

    static double parseDelaySeconds(String line) {
        Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(line);
        return m.find() ? Math.max(0.05, Math.min(300.0, Double.parseDouble(m.group(1)))) : 1.0;
    }

    private static int findMatchingEnd(List<String> lines, int start, int end) {
        int depth = 0;
        for (int i = start; i < end; i++) {
            String l = lines.get(i).toLowerCase();
            if (l.startsWith("repeat ")) depth++;
            else if (l.equals("end")) {
                if (depth == 0) return i;
                depth--;
            }
        }
        return end;
    }

    private static String expandVars(String text, Map<String, String> vars) {
        String r = text;
        for (var e : vars.entrySet()) {
            r = r.replace("%" + e.getKey() + "%", e.getValue());
        }
        return r;
    }

    private static int parsePositiveInt(String s, int fallback) {
        try {
            return Math.max(1, Math.min(500, Integer.parseInt(s)));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static void sleepInterruptible(long ms, AtomicBoolean cancelled) {
        long end = System.currentTimeMillis() + ms;
        while (!cancelled.get() && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(Math.min(100, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private static String sanitizeName(String name) {
        return name.trim().replaceAll("[\\\\/:*?\"<>|]+", "_");
    }
}
