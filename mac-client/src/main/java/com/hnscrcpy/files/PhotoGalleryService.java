package com.hnscrcpy.files;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.AdbLocator;
import com.hnscrcpy.util.Platform;
import javafx.scene.image.Image;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Android 无线相册服务：
 * - 扫描手机相册（相机 / 截屏 / 图片，自动排除 .thumbnails 等隐藏目录），按拍摄/修改时间倒序；
 * - 通过内置 3.2KB {@code unilink-icon-helper.jar --thumb} 在手机端硬件解码输出 200x200 JPEG 缩略图并本地缓存；
 * - 支持一键导出原图到 {@code ~/Downloads/UniLink/Photos/} 与 Mac 照片上传并触发手机媒体库刷新。
 */
public final class PhotoGalleryService {

    private static final Logger log = LoggerFactory.getLogger(PhotoGalleryService.class);
    private static final String REMOTE_HELPER_PATH = "/data/local/tmp/unilink-icon-helper.jar";
    private static final int THUMB_SIZE = 200;
    private static final int BATCH_SIZE = 10;
    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private static final Map<String, Image> THUMB_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> RES_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> PUSHED_SERIALS = ConcurrentHashMap.newKeySet();

    public record PhotoItem(String remotePath, String name, String album, long sizeBytes, long modifiedEpochSec) {

        public String dateText() {
            return modifiedEpochSec > 0 ? DATE_FMT.format(Instant.ofEpochSecond(modifiedEpochSec)) : "";
        }

        public String sizeText() {
            if (sizeBytes < 1024) return sizeBytes + " B";
            if (sizeBytes < 1024 * 1024) return String.format("%.0f KB", sizeBytes / 1024.0);
            return String.format("%.1f MB", sizeBytes / (1024.0 * 1024.0));
        }
    }

    private PhotoGalleryService() {
    }

    /** 列出 Android 手机常见相册目录下的照片（最新在前，上限 240 张）。 */
    public static List<PhotoItem> listAndroidPhotos(AdbClient adb, String serial) {
        if (adb == null || serial == null || serial.isBlank()) {
            return List.of();
        }
        String script = """
                for d in /sdcard/DCIM/Camera /sdcard/DCIM/Screenshots /sdcard/Pictures/Screenshots /sdcard/Pictures; do
                  [ -d "$d" ] || continue
                  find "$d" -maxdepth 2 -type f \\( -iname '*.jpg' -o -iname '*.jpeg' -o -iname '*.png' -o -iname '*.webp' \\) 2>/dev/null
                done | grep -v '/\\.' | sort -u | head -n 260 | while IFS= read -r f; do
                  st=$(stat -c '%Y|%s' "$f" 2>/dev/null)
                  [ -n "$st" ] && echo "$st|$f"
                done
                """;
        String out = adb.shell(serial, script, 12);
        return parsePhotoListOutput(out);
    }

    public static List<PhotoItem> parsePhotoListOutput(String output) {
        if (output == null || output.isBlank()) {
            return List.of();
        }
        List<PhotoItem> list = new ArrayList<>();
        for (String raw : output.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\|", 3);
            if (parts.length != 3) {
                continue;
            }
            String path = parts[2].trim();
            if (path.isEmpty() || path.contains("/.")) {
                continue;
            }
            long mtime = parseLongSafe(parts[0], 0);
            long size = parseLongSafe(parts[1], 0);
            if (size <= 0) {
                continue;
            }
            int slash = path.lastIndexOf('/');
            String name = slash >= 0 ? path.substring(slash + 1) : path;
            String album = classifyAlbum(path);
            list.add(new PhotoItem(path, name, album, size, mtime));
        }
        list.sort(Comparator.comparingLong(PhotoItem::modifiedEpochSec).reversed());
        return list;
    }

    static String classifyAlbum(String path) {
        String lower = path.toLowerCase();
        if (lower.contains("/screenshots/")) {
            return "截屏";
        }
        if (lower.contains("/dcim/camera/")) {
            return "相机";
        }
        return "图片";
    }

    public static Image getCachedThumb(String remotePath, long modifiedEpochSec) {
        if (remotePath == null || remotePath.isBlank()) {
            return null;
        }
        String key = cacheKey(remotePath, modifiedEpochSec);
        Image hit = THUMB_CACHE.get(key);
        if (hit != null) {
            return hit;
        }
        Path file = thumbFile(key);
        if (Files.isRegularFile(file)) {
            try {
                byte[] bytes = Files.readAllBytes(file);
                if (bytes.length > 16) {
                    Image img = new Image(new ByteArrayInputStream(bytes));
                    if (!img.isError()) {
                        THUMB_CACHE.put(key, img);
                        return img;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    public static String getCachedResolution(String remotePath) {
        return remotePath == null ? null : RES_CACHE.get(remotePath);
    }

    /** 批量在手机端生成 200x200 缩略图并缓存到本地磁盘。 */
    public static void ensureThumbnails(AdbClient adb, String serial, Collection<PhotoItem> items) {
        if (adb == null || serial == null || serial.isBlank() || items == null || items.isEmpty()) {
            return;
        }
        List<PhotoItem> missing = new ArrayList<>();
        for (PhotoItem it : items) {
            if (getCachedThumb(it.remotePath(), it.modifiedEpochSec()) == null) {
                missing.add(it);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        try {
            ensureHelperPushed(adb, serial);
            for (int i = 0; i < missing.size(); i += BATCH_SIZE) {
                List<PhotoItem> batch = missing.subList(i, Math.min(missing.size(), i + BATCH_SIZE));
                fetchThumbBatch(adb, serial, batch);
            }
        } catch (Exception e) {
            log.debug("fetch photo thumbnails failed: {}", e.toString());
        }
    }

    /** 拉取原图到本地目标目录（默认 ~/Downloads/UniLink/Photos/）。 */
    public static Path exportPhoto(AdbClient adb, String serial, PhotoItem item, Path targetDir) throws IOException {
        Files.createDirectories(targetDir);
        Path dest = targetDir.resolve(item.name());
        AdbClient.AdbResult r = adb.pull(serial, item.remotePath(), dest);
        if (!r.ok()) {
            throw new IOException("导出失败: " + r.message());
        }
        return dest;
    }

    /** 拉取原图到临时预览目录供灯箱查看大图。 */
    public static Path pullForPreview(AdbClient adb, String serial, PhotoItem item) throws IOException {
        Path previewDir = Platform.userHomeDir().resolve("cache").resolve("photo_preview");
        Files.createDirectories(previewDir);
        String key = cacheKey(item.remotePath(), item.modifiedEpochSec());
        String ext = item.name().contains(".") ? item.name().substring(item.name().lastIndexOf('.')) : ".jpg";
        Path dest = previewDir.resolve(key + ext);
        if (Files.isRegularFile(dest) && Files.size(dest) > 0) {
            return dest;
        }
        AdbClient.AdbResult r = adb.pull(serial, item.remotePath(), dest);
        if (!r.ok()) {
            throw new IOException("加载原图失败: " + r.message());
        }
        return dest;
    }

    /** 上传 Mac 图片到手机 /sdcard/Pictures/UniLink/ 并触发媒体库刷新。 */
    public static String uploadPhoto(AdbClient adb, String serial, Path localPhoto) {
        String name = localPhoto.getFileName().toString();
        String remoteDir = "/sdcard/Pictures/UniLink";
        String remotePath = remoteDir + "/" + name;
        adb.shell(serial, "mkdir -p " + shellQuote(remoteDir), 5);
        AdbClient.AdbResult res = adb.push(serial, localPhoto, remotePath, 45);
        if (!res.ok()) {
            return "上传失败: " + res.message();
        }
        adb.shell(serial,
                "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "
                        + shellQuote("file://" + remotePath), 5);
        return "已发送至手机相册: " + remotePath;
    }

    public static Path defaultExportDir() {
        return Path.of(System.getProperty("user.home"), "Downloads", "UniLink", "Photos");
    }

    private static void ensureHelperPushed(AdbClient adb, String serial) {
        if (PUSHED_SERIALS.contains(serial)) {
            return;
        }
        Path jar = AdbLocator.locateIconHelper();
        if (adb.push(serial, jar, REMOTE_HELPER_PATH, 15).ok()) {
            PUSHED_SERIALS.add(serial);
        }
    }

    private static void fetchThumbBatch(AdbClient adb, String serial, List<PhotoItem> batch) {
        Map<String, Long> mtimeByPath = new java.util.HashMap<>();
        StringBuilder cmd = new StringBuilder();
        cmd.append("CLASSPATH=").append(REMOTE_HELPER_PATH)
                .append(" app_process / com.unilink.IconHelper --thumb ").append(THUMB_SIZE);
        for (PhotoItem it : batch) {
            mtimeByPath.put(it.remotePath(), it.modifiedEpochSec());
            cmd.append(' ').append(shellQuote(it.remotePath()));
        }
        String out = adb.shell(serial, cmd.toString(), 20);
        if (out == null || out.isBlank()) {
            return;
        }
        Path dir = thumbCacheDir();
        try {
            Files.createDirectories(dir);
        } catch (IOException ignored) {
        }
        for (String raw : out.split("\n")) {
            String line = raw.replace("\r", "");
            if (!line.startsWith("THUMB\t")) {
                continue;
            }
            String[] p = line.split("\t", 4);
            if (p.length != 4 || p[3].isBlank()) {
                continue;
            }
            String path = p[1];
            String res = p[2];
            if (!res.isBlank()) {
                RES_CACHE.put(path, res);
            }
            try {
                byte[] jpg = Base64.getDecoder().decode(p[3].trim());
                if (jpg.length > 16) {
                    long mtime = mtimeByPath.getOrDefault(path, 0L);
                    String key = cacheKey(path, mtime);
                    Files.write(thumbFile(key), jpg);
                    Image img = new Image(new ByteArrayInputStream(jpg));
                    if (!img.isError()) {
                        THUMB_CACHE.put(key, img);
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static Path thumbCacheDir() {
        return Platform.userHomeDir().resolve("cache").resolve("thumbs");
    }

    private static Path thumbFile(String key) {
        return thumbCacheDir().resolve(key + ".jpg");
    }

    private static String cacheKey(String path, long mtime) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] dig = md.digest((path + "|" + mtime).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(dig, 0, 10);
        } catch (Exception e) {
            return Integer.toHexString((path + "|" + mtime).hashCode());
        }
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static long parseLongSafe(String s, long fallback) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
