package com.hnscrcpy.device;

import com.hnscrcpy.util.Platform;
import com.hnscrcpy.util.ProcessRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * 内置 Android ADB 与 scrcpy-server v3.1 定位器。
 * 首次运行自动释放到 ~/.hnscrcpy/tools/adb/，无需用户安装 Android SDK / Homebrew。
 */
public final class AdbLocator {

    private static final Logger log = LoggerFactory.getLogger(AdbLocator.class);
    public static final String SCRCPY_SERVER_VERSION = "3.1";
    private static final String SCRCPY_SERVER_RESOURCE = "/adb/scrcpy-server-v3.1";
    private static final String SCRCPY_SERVER_FILENAME = "scrcpy-server-v3.1";
    private static final String ICON_HELPER_RESOURCE = "/adb/unilink-icon-helper.jar";
    private static final String ICON_HELPER_FILENAME = "unilink-icon-helper.jar";

    private static volatile Path cachedAdb;
    private static volatile Path cachedServer;
    private static volatile Path cachedIconHelper;

    private AdbLocator() {
    }

    /** 定位可用的 adb 可执行文件（优先内置，macOS 外可回落系统 PATH）。 */
    public static Optional<Path> locateAdb() {
        Path hit = cachedAdb;
        if (hit != null && Files.isExecutable(hit)) {
            return Optional.of(hit);
        }
        Path extracted = extractBundledAdb();
        if (extracted != null) {
            cachedAdb = extracted;
            return Optional.of(extracted);
        }
        // 非 macOS 或精简环境回退到系统 PATH
        Path sys = findInPath();
        if (sys != null) {
            cachedAdb = sys;
            return Optional.of(sys);
        }
        return Optional.empty();
    }

    /** 提取内置 scrcpy-server-v3.1 到本地目录，供 adb push 到 Android 手机执行。 */
    public static Path locateScrcpyServer() {
        Path hit = cachedServer;
        if (hit != null && Files.isRegularFile(hit)) {
            return hit;
        }
        Path targetDir = Platform.userHomeDir().resolve("tools").resolve("adb");
        Path serverFile = targetDir.resolve(SCRCPY_SERVER_FILENAME);
        try {
            if (!Files.isRegularFile(serverFile) || Files.size(serverFile) == 0) {
                Files.createDirectories(targetDir);
                copyResource(SCRCPY_SERVER_RESOURCE, serverFile);
                log.info("scrcpy-server v{} extracted to {}", SCRCPY_SERVER_VERSION, serverFile);
            }
            cachedServer = serverFile;
            return serverFile;
        } catch (IOException e) {
            throw new IllegalStateException("内置 scrcpy-server 提取失败: " + e.getMessage(), e);
        }
    }

    /** 提取内置微型图标与缩略图助手 unilink-icon-helper.jar（内容变更时自动覆盖升级）。 */
    public static Path locateIconHelper() {
        Path hit = cachedIconHelper;
        if (hit != null && Files.isRegularFile(hit)) {
            return hit;
        }
        Path targetDir = Platform.userHomeDir().resolve("tools").resolve("adb");
        Path helperFile = targetDir.resolve(ICON_HELPER_FILENAME);
        try (InputStream in = AdbLocator.class.getResourceAsStream(ICON_HELPER_RESOURCE)) {
            if (in == null) {
                throw new IOException("resource not found: " + ICON_HELPER_RESOURCE);
            }
            byte[] bundled = in.readAllBytes();
            boolean needWrite = !Files.isRegularFile(helperFile) || Files.size(helperFile) != bundled.length;
            if (!needWrite) {
                byte[] existing = Files.readAllBytes(helperFile);
                needWrite = !java.util.Arrays.equals(existing, bundled);
            }
            if (needWrite) {
                Files.createDirectories(targetDir);
                Files.write(helperFile, bundled);
                log.info("unilink-icon-helper synced ({} bytes) to {}", bundled.length, helperFile);
            }
            cachedIconHelper = helperFile;
            return helperFile;
        } catch (IOException e) {
            throw new IllegalStateException("内置图标助手提取失败: " + e.getMessage(), e);
        }
    }

    private static Path extractBundledAdb() {
        Path targetDir = Platform.userHomeDir().resolve("tools").resolve("adb");
        if (Platform.isMac()) {
            Path adb = targetDir.resolve("adb");
            if (Files.isExecutable(adb)) {
                return adb;
            }
            try {
                Files.createDirectories(targetDir);
                copyResource("/adb/mac/adb", adb);
                ProcessRunner.run(List.of("chmod", "+x", adb.toString()), 10, TimeUnit.SECONDS);
                log.info("bundled macOS adb extracted to {}", adb);
                return adb;
            } catch (IOException e) {
                log.warn("extract bundled macOS adb failed: {}", e.toString());
                return null;
            }
        }
        if (Platform.isWindows()) {
            Path adbExe = targetDir.resolve("adb.exe");
            Path apiDll = targetDir.resolve("AdbWinApi.dll");
            Path usbDll = targetDir.resolve("AdbWinUsbApi.dll");
            try {
                if (Files.isRegularFile(adbExe) && Files.size(adbExe) > 0
                        && Files.isRegularFile(apiDll) && Files.size(apiDll) > 0
                        && Files.isRegularFile(usbDll) && Files.size(usbDll) > 0) {
                    return adbExe;
                }
                Files.createDirectories(targetDir);
                copyResource("/adb/win/adb.exe", adbExe);
                copyResource("/adb/win/AdbWinApi.dll", apiDll);
                copyResource("/adb/win/AdbWinUsbApi.dll", usbDll);
                log.info("bundled Windows adb extracted to {}", adbExe);
                return adbExe;
            } catch (IOException e) {
                log.warn("extract bundled Windows adb failed: {}", e.toString());
                return null;
            }
        }
        return null;
    }

    private static Path findInPath() {
        String exe = Platform.isWindows() ? "adb.exe" : "adb";
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }
        for (String dir : pathEnv.split(java.io.File.pathSeparator)) {
            if (dir.isBlank()) {
                continue;
            }
            Path p = Path.of(dir, exe);
            if (Files.isExecutable(p)) {
                return p;
            }
        }
        return null;
    }

    private static void copyResource(String resource, Path target) throws IOException {
        try (InputStream in = AdbLocator.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("resource not found: " + resource);
            }
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
