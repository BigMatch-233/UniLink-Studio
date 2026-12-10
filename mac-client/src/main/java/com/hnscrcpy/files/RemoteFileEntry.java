package com.hnscrcpy.files;

import java.util.Locale;

/**
 * 远端设备上的文件或目录条目（鸿蒙与安卓通用）。
 */
public record RemoteFileEntry(String name, String path, boolean directory,
                              long sizeBytes, String modifiedDisplay) {

    public String formattedSize() {
        if (directory) {
            return "—";
        }
        return formatBytes(sizeBytes);
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "—";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public String iconGlyph() {
        if (directory) {
            return "📁";
        }
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".heic") || lower.endsWith(".gif")) {
            return "🖼";
        }
        if (lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv")
                || lower.endsWith(".avi") || lower.endsWith(".webm")) {
            return "🎬";
        }
        if (lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".flac")
                || lower.endsWith(".m4a") || lower.endsWith(".aac")) {
            return "🎵";
        }
        if (lower.endsWith(".zip") || lower.endsWith(".rar") || lower.endsWith(".7z")
                || lower.endsWith(".tar") || lower.endsWith(".gz")) {
            return "🗜";
        }
        if (lower.endsWith(".apk") || lower.endsWith(".hap")) {
            return "📦";
        }
        if (lower.endsWith(".pdf") || lower.endsWith(".doc") || lower.endsWith(".docx")
                || lower.endsWith(".xls") || lower.endsWith(".xlsx") || lower.endsWith(".ppt")
                || lower.endsWith(".txt") || lower.endsWith(".md")) {
            return "📄";
        }
        return "📃";
    }
}
