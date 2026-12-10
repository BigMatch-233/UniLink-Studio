package com.hnscrcpy.android;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.AdbLocator;
import com.hnscrcpy.util.Platform;
import javafx.scene.image.Image;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Android 真实应用图标（96x96 PNG）与本地化中文应用名缓存管理器。
 * 通过内置 2.4 KB {@code unilink-icon-helper.jar} 走 {@code app_process} 直接调用 Android
 * {@code PackageManager.getApplicationIcon / getApplicationLabel}，并持久化缓存到
 * {@code ~/.hnscrcpy/cache/icons/<pkg>.png} 实现二次秒开。
 */
public final class AndroidAppMetadataCache {

    private static final Logger log = LoggerFactory.getLogger(AndroidAppMetadataCache.class);
    private static final String REMOTE_HELPER_PATH = "/data/local/tmp/unilink-icon-helper.jar";
    private static final int BATCH_SIZE = 24;

    private static final Map<String, String> LABEL_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Image> ICON_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> PUSHED_SERIALS = ConcurrentHashMap.newKeySet();

    private AndroidAppMetadataCache() {
    }

    public static void rememberLabel(String packageName, String label) {
        if (packageName != null && !packageName.isBlank() && label != null && !label.isBlank()) {
            LABEL_CACHE.put(packageName, label);
        }
    }

    public static String getCachedLabel(String packageName) {
        return packageName == null ? null : LABEL_CACHE.get(packageName);
    }

    /** 优先从内存或本地磁盘缓存获取真实 App 图标（无需访问手机，O(1)）。 */
    public static Image getCachedIcon(String packageName) {
        if (packageName == null || packageName.isBlank()) {
            return null;
        }
        Image hit = ICON_CACHE.get(packageName);
        if (hit != null) {
            return hit;
        }
        Path file = iconFilePath(packageName);
        if (Files.isRegularFile(file)) {
            try {
                byte[] bytes = Files.readAllBytes(file);
                if (bytes.length > 0) {
                    Image img = new Image(new ByteArrayInputStream(bytes));
                    if (!img.isError()) {
                        ICON_CACHE.put(packageName, img);
                        return img;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** 批量拉取缺失的真实图标与中文应用名（建议在后台线程调用）。 */
    public static void ensureMetadata(AdbClient adb, String serial, Collection<String> packages) {
        if (adb == null || serial == null || serial.isBlank() || packages == null || packages.isEmpty()) {
            return;
        }
        List<String> missing = new ArrayList<>();
        for (String pkg : packages) {
            if (pkg == null || pkg.isBlank()) {
                continue;
            }
            if (getCachedIcon(pkg) == null || getCachedLabel(pkg) == null) {
                missing.add(pkg);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        try {
            ensureHelperPushed(adb, serial);
            for (int i = 0; i < missing.size(); i += BATCH_SIZE) {
                List<String> batch = missing.subList(i, Math.min(missing.size(), i + BATCH_SIZE));
                fetchOneBatch(adb, serial, batch);
            }
        } catch (Exception e) {
            log.debug("fetch Android app icons failed: {}", e.toString());
        }
    }

    /** 确保单个包名的真实中文名与图标已就绪（供通知同步即时查询）。 */
    public static String resolveLabelAndIcon(AdbClient adb, String serial, String packageName) {
        if (packageName == null || packageName.isBlank()) {
            return "通知";
        }
        if (getCachedLabel(packageName) == null || getCachedIcon(packageName) == null) {
            ensureMetadata(adb, serial, List.of(packageName));
        }
        return getCachedLabel(packageName);
    }

    private static void ensureHelperPushed(AdbClient adb, String serial) {
        if (PUSHED_SERIALS.contains(serial)) {
            return;
        }
        Path jar = AdbLocator.locateIconHelper();
        AdbClient.AdbResult r = adb.push(serial, jar, REMOTE_HELPER_PATH, 15);
        if (r.ok()) {
            PUSHED_SERIALS.add(serial);
        }
    }

    private static void fetchOneBatch(AdbClient adb, String serial, List<String> pkgs) {
        StringBuilder cmd = new StringBuilder();
        cmd.append("CLASSPATH=").append(REMOTE_HELPER_PATH)
                .append(" app_process / com.unilink.IconHelper");
        for (String pkg : pkgs) {
            if (pkg.matches("[A-Za-z0-9._\\-]+")) {
                cmd.append(' ').append(pkg);
            }
        }
        String out = adb.shell(serial, cmd.toString(), 15);
        parseAndCacheOutput(out);
    }

    static void parseAndCacheOutput(String output) {
        if (output == null || output.isBlank()) {
            return;
        }
        Path dir = iconCacheDir();
        try {
            Files.createDirectories(dir);
        } catch (IOException ignored) {
        }
        for (String raw : output.split("\n")) {
            String line = raw.replace("\r", "");
            if (!line.startsWith("ICON\t") && !line.startsWith("LABEL\t")) {
                continue;
            }
            String[] parts = line.split("\t", 4);
            if (parts.length < 3) {
                continue;
            }
            String pkg = parts[1].trim();
            String label = parts[2].trim();
            if (!pkg.isEmpty() && !label.isEmpty()) {
                LABEL_CACHE.put(pkg, label);
            }
            if (parts.length == 4 && !parts[3].isBlank()) {
                try {
                    byte[] png = Base64.getDecoder().decode(parts[3].trim());
                    if (png.length > 16) {
                        Path out = iconFilePath(pkg);
                        Files.write(out, png);
                        Image img = new Image(new ByteArrayInputStream(png));
                        if (!img.isError()) {
                            ICON_CACHE.put(pkg, img);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static Path iconCacheDir() {
        return Platform.userHomeDir().resolve("cache").resolve("icons");
    }

    private static Path iconFilePath(String pkg) {
        String safe = pkg.replaceAll("[^A-Za-z0-9._\\-]", "_");
        return iconCacheDir().resolve(safe + ".png");
    }
}
