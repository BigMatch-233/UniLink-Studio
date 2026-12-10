package com.hnscrcpy.files;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 Android / HarmonyOS {@code ls -la} 输出为 {@link RemoteFileEntry} 列表。
 * 兼容 toybox ISO 日期 (2026-12-01 10:22) 与传统 BSD/GNU 日期 (Dec 1 10:22 / Dec 1 2026)，
 * 正确保留含空格的文件名并过滤 {@code .}、{@code ..} 与汇总行。
 */
public final class UnixLsParser {

    // 示例 1 (toybox Android/Harmony):
    // drwxrwx--- 4 u0_a123 media_rw 3488 2026-12-01 10:22 Camera
    // -rw-rw---- 1 root sdcard_rw 123456 2026-12-01 10:22 IMG 001.jpg
    private static final Pattern ISO_LINE = Pattern.compile(
            "^([dlcbps\\-][rwxstST\\-]{9}[.+@]?)\\s+\\d+\\s+\\S+\\s+\\S+\\s+(\\d+)\\s+"
                    + "(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2})\\s+(.+)$");

    // 示例 2 (BSD / BusyBox):
    // -rw-r--r-- 1 root root 1024 Dec  1 10:22 test file.txt
    private static final Pattern BSD_LINE = Pattern.compile(
            "^([dlcbps\\-][rwxstST\\-]{9}[.+@]?)\\s+\\d+\\s+\\S+\\s+\\S+\\s+(\\d+)\\s+"
                    + "([A-Z][a-z]{2}\\s+\\d{1,2}\\s+(?:\\d{2}:\\d{2}|\\d{4}))\\s+(.+)$");

    private UnixLsParser() {
    }

    public static List<RemoteFileEntry> parse(String dirPath, String lsOutput) {
        List<RemoteFileEntry> result = new ArrayList<>();
        if (lsOutput == null || lsOutput.isBlank()) {
            return result;
        }
        String base = normalizeDir(dirPath);
        for (String raw : lsOutput.split("\n")) {
            String line = raw.replace("\r", "").trim();
            if (line.isEmpty() || line.startsWith("total ")) {
                continue;
            }
            Matcher m = ISO_LINE.matcher(line);
            if (!m.matches()) {
                m = BSD_LINE.matcher(line);
            }
            if (!m.matches()) {
                continue;
            }
            String perms = m.group(1);
            long size = parseLong(m.group(2));
            String mtime = m.group(3).trim();
            String name = m.group(4).trim();

            boolean isLink = perms.startsWith("l");
            if (isLink) {
                int arrow = name.indexOf(" -> ");
                if (arrow > 0) {
                    name = name.substring(0, arrow);
                }
            }
            if (".".equals(name) || "..".equals(name) || name.isEmpty()) {
                continue;
            }
            boolean isDir = perms.startsWith("d") || isLink;
            String fullPath = "/".equals(base) ? ("/" + name) : (base + "/" + name);
            result.add(new RemoteFileEntry(name, fullPath, isDir, isDir ? 0 : size, mtime));
        }
        result.sort(Comparator.comparing(RemoteFileEntry::directory).reversed()
                .thenComparing(e -> e.name().toLowerCase()));
        return result;
    }

    public static String normalizeDir(String dirPath) {
        if (dirPath == null || dirPath.isBlank()) {
            return "/";
        }
        String s = dirPath.trim();
        while (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** Shell 单引号安全转义。 */
    public static String shellQuote(String s) {
        if (s == null) {
            return "''";
        }
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
