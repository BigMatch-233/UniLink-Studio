package com.hnscrcpy.audio;

import com.hnscrcpy.util.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 鸿蒙 .hap 安装包元数据提取与本地默认目录查找工具。
 * 编译后的 .hap 本质为 ZIP 归档，根目录含 {@code module.json} / {@code pack.info}，
 * 从中可直接提取 {@code bundleName}，免去用户手动查阅与填写包名。
 */
public final class HapMetadata {

    private static final Logger log = LoggerFactory.getLogger(HapMetadata.class);
    private static final Pattern BUNDLE_NAME =
            Pattern.compile("\"bundleName\"\\s*:\\s*\"([A-Za-z0-9_.]+)\"");

    private HapMetadata() {
    }

    /** 从 .hap 文件解析 bundleName；失败返回 empty。 */
    public static Optional<String> readBundleName(Path hapPath) {
        if (hapPath == null || !Files.isRegularFile(hapPath)) {
            return Optional.empty();
        }
        try (ZipFile zip = new ZipFile(hapPath.toFile())) {
            for (String candidate : new String[]{"module.json", "pack.info"}) {
                ZipEntry entry = zip.getEntry(candidate);
                if (entry == null) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    Matcher m = BUNDLE_NAME.matcher(json);
                    if (m.find()) {
                        return Optional.of(m.group(1));
                    }
                }
            }
        } catch (IOException e) {
            log.warn("failed to parse bundleName from {}: {}", hapPath, e.toString());
        }
        return Optional.empty();
    }

    /** 默认音频 HAP 存放目录：{@code ~/.hnscrcpy/audio/}。 */
    public static Path defaultAudioDir() {
        return Platform.userHomeDir().resolve("audio");
    }

    /** 查找 {@code ~/.hnscrcpy/audio/} 下最新修改的已签名 .hap 文件（忽略 unsigned 包）。 */
    public static Optional<Path> findLocalSignedHap() {
        return findSignedHapInDir(defaultAudioDir());
    }

    public static Optional<Path> findSignedHapInDir(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return Optional.empty();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".hap"))
                    .filter(p -> !p.getFileName().toString().contains("unsigned"))
                    .max(Comparator.comparingLong(p -> p.toFile().lastModified()));
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
