package com.hnscrcpy.files;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.util.ProcessRunner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Android 无线文件管理后端：基于 ADB 对 {@code /sdcard/} 全读写（浏览/上传/下载/新建/重命名/删除 + 图库自动刷新）。
 */
public final class AdbFileBackend implements RemoteFileBackend {

    private static final List<Bookmark> BOOKMARKS = List.of(
            new Bookmark("📱 内部存储", "/sdcard"),
            new Bookmark("📷 相机相册", "/sdcard/DCIM/Camera"),
            new Bookmark("🖼 截屏图片", "/sdcard/Pictures/Screenshots"),
            new Bookmark("⬇️ 下载目录", "/sdcard/Download"),
            new Bookmark("📄 文档目录", "/sdcard/Documents"),
            new Bookmark("🎵 音乐目录", "/sdcard/Music")
    );

    private final AdbClient adb;
    private final String serial;

    public AdbFileBackend(AdbClient adb, String serial) {
        this.adb = adb;
        this.serial = serial;
    }

    @Override
    public List<Bookmark> bookmarks() {
        return BOOKMARKS;
    }

    @Override
    public String defaultPath() {
        return "/sdcard";
    }

    @Override
    public List<RemoteFileEntry> list(String dirPath) throws IOException {
        String normalized = UnixLsParser.normalizeDir(dirPath);
        // 加尾部斜杠以穿透 /sdcard 软链接
        String target = "/".equals(normalized) ? "/" : normalized + "/";
        ProcessRunner.Result r = adb.shellResult(serial, "ls -la " + UnixLsParser.shellQuote(target), 20);
        if (!r.ok() && r.stdout().isBlank()) {
            throw new IOException("无法读取目录 " + normalized + ": " + r.output().trim());
        }
        return UnixLsParser.parse(normalized, r.stdout());
    }

    @Override
    public void upload(Path localFile, String remoteDirPath) throws IOException {
        String dir = UnixLsParser.normalizeDir(remoteDirPath);
        String fileName = localFile.getFileName().toString();
        String remotePath = "/".equals(dir) ? ("/" + fileName) : (dir + "/" + fileName);
        AdbClient.AdbResult r = adb.push(serial, localFile, remotePath, 180);
        if (!r.ok()) {
            throw new IOException("上传失败: " + r.message());
        }
        if (isMediaFile(fileName)) {
            adb.shell(serial, "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "
                    + UnixLsParser.shellQuote("file://" + remotePath), 8);
        }
    }

    @Override
    public void download(RemoteFileEntry entry, Path localDestFile) throws IOException {
        AdbClient.AdbResult r = adb.pull(serial, entry.path(), localDestFile, 180);
        if (!r.ok()) {
            throw new IOException("下载失败: " + r.message());
        }
    }

    @Override
    public void mkdir(String parentDir, String folderName) throws IOException {
        String dir = UnixLsParser.normalizeDir(parentDir);
        String full = "/".equals(dir) ? ("/" + folderName) : (dir + "/" + folderName);
        ProcessRunner.Result r = adb.shellResult(serial, "mkdir -p " + UnixLsParser.shellQuote(full), 15);
        if (!r.ok()) {
            throw new IOException("新建文件夹失败: " + r.output().trim());
        }
    }

    @Override
    public void delete(RemoteFileEntry entry) throws IOException {
        ProcessRunner.Result r = adb.shellResult(serial, "rm -rf " + UnixLsParser.shellQuote(entry.path()), 20);
        if (!r.ok()) {
            throw new IOException("删除失败: " + r.output().trim());
        }
    }

    @Override
    public void rename(RemoteFileEntry entry, String newName) throws IOException {
        String parent = parentPath(entry.path());
        String newPath = "/".equals(parent) ? ("/" + newName) : (parent + "/" + newName);
        ProcessRunner.Result r = adb.shellResult(serial,
                "mv " + UnixLsParser.shellQuote(entry.path()) + " " + UnixLsParser.shellQuote(newPath), 15);
        if (!r.ok()) {
            throw new IOException("重命名失败: " + r.output().trim());
        }
    }

    @Override
    public String backendSummary() {
        return "Android ADB 无线文件系统 · 支持 /sdcard 全读写与图库自动刷新";
    }

    private static boolean isMediaFile(String name) {
        String l = name.toLowerCase(Locale.ROOT);
        return l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png")
                || l.endsWith(".webp") || l.endsWith(".heic") || l.endsWith(".gif")
                || l.endsWith(".mp4") || l.endsWith(".mov") || l.endsWith(".mp3")
                || l.endsWith(".flac") || l.endsWith(".wav");
    }
}
