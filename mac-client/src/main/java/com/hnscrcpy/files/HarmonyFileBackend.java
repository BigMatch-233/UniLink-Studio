package com.hnscrcpy.files;

import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.util.AppConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * 鸿蒙无线文件管理后端：
 * <ul>
 *   <li>{@code companion://inbox}：通过「UniLink 伴侣」9961 互传通道发送文件到手机（支持在手机端一键存图库/文件管理），
 *       同时实时接收手机端相册/文档选择器发往 Mac 的文件；</li>
 *   <li>{@code mac://downloads}：直接查看 Mac 已接收的 {@code ~/Downloads/UniLink} 目录；</li>
 *   <li>{@code /data/local/tmp}：无需伴侣 App 也可通过 {@code hdc file send/recv} 直接读写设备临时目录。</li>
 * </ul>
 */
public final class HarmonyFileBackend implements RemoteFileBackend {

    private static final Logger log = LoggerFactory.getLogger(HarmonyFileBackend.class);
    public static final String PATH_COMPANION_INBOX = "companion://inbox";
    public static final String PATH_MAC_DOWNLOADS = "mac://downloads";
    public static final String PATH_TMP = "/data/local/tmp";

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private static final List<Bookmark> BOOKMARKS = List.of(
            new Bookmark("📦 伴侣互传收件箱", PATH_COMPANION_INBOX),
            new Bookmark("📥 Mac 已接收文件", PATH_MAC_DOWNLOADS),
            new Bookmark("🔧 临时传输目录", PATH_TMP)
    );

    private final HdcClient hdc;
    private final String serial;
    private final AppConfig config;
    private final HarmonyFileHub hub;

    public HarmonyFileBackend(HdcClient hdc, String serial, AppConfig config) {
        this.hdc = hdc;
        this.serial = serial;
        this.config = config;
        this.hub = new HarmonyFileHub(serial, hdc);
        this.hub.start();
    }

    @Override
    public List<Bookmark> bookmarks() {
        return BOOKMARKS;
    }

    @Override
    public String defaultPath() {
        return PATH_COMPANION_INBOX;
    }

    @Override
    public List<RemoteFileEntry> list(String dirPath) throws IOException {
        if (PATH_COMPANION_INBOX.equals(dirPath)) {
            if (!hub.isConnected()) {
                return List.of();
            }
            return hub.listCompanionInbox();
        }
        if (PATH_MAC_DOWNLOADS.equals(dirPath)) {
            return listLocalDownloads();
        }
        String normalized = UnixLsParser.normalizeDir(dirPath);
        String out = hdc.shell(serial, "ls -la " + UnixLsParser.shellQuote(normalized), 20);
        return UnixLsParser.parse(normalized, out);
    }

    private List<RemoteFileEntry> listLocalDownloads() throws IOException {
        Path dir = hub.downloadDir();
        Files.createDirectories(dir);
        List<RemoteFileEntry> entries = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            for (Path p : stream.toList()) {
                String name = p.getFileName().toString();
                if (name.startsWith(".")) {
                    continue;
                }
                boolean isDir = Files.isDirectory(p);
                long size = isDir ? 0L : Files.size(p);
                String mtime = TIME_FMT.format(Instant.ofEpochMilli(Files.getLastModifiedTime(p).toMillis()));
                entries.add(new RemoteFileEntry(name, p.toAbsolutePath().toString(), isDir, size, mtime));
            }
        }
        entries.sort(Comparator.comparing(RemoteFileEntry::modifiedDisplay).reversed());
        return entries;
    }

    @Override
    public void upload(Path localFile, String remoteDirPath) throws IOException {
        if (PATH_COMPANION_INBOX.equals(remoteDirPath)) {
            hub.sendFileToPhone(localFile);
            return;
        }
        if (PATH_MAC_DOWNLOADS.equals(remoteDirPath)) {
            // 在 Mac 已接收页拖入文件也默认直接推送到手机伴侣收件箱
            hub.sendFileToPhone(localFile);
            return;
        }
        String dir = UnixLsParser.normalizeDir(remoteDirPath);
        String remote = "/".equals(dir)
                ? ("/" + localFile.getFileName())
                : (dir + "/" + localFile.getFileName());
        if (!hdc.fileSend(serial, localFile, remote)) {
            throw new IOException("hdc file send 失败: " + remote);
        }
    }

    @Override
    public void download(RemoteFileEntry entry, Path localDestFile) throws IOException {
        if (entry.path().startsWith(PATH_COMPANION_INBOX + "/")) {
            hub.pullFileFromPhone(entry.name(), localDestFile);
            return;
        }
        if (Files.exists(Path.of(entry.path()))) {
            Files.copy(Path.of(entry.path()), localDestFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        if (!hdc.fileRecv(serial, entry.path(), localDestFile)) {
            throw new IOException("hdc file recv 失败: " + entry.path());
        }
    }

    @Override
    public void mkdir(String parentDir, String folderName) throws IOException {
        if (PATH_COMPANION_INBOX.equals(parentDir) || PATH_MAC_DOWNLOADS.equals(parentDir)) {
            throw new IOException("当前视图为平面互传收件箱，无需新建子目录");
        }
        String dir = UnixLsParser.normalizeDir(parentDir);
        String full = "/".equals(dir) ? ("/" + folderName) : (dir + "/" + folderName);
        String out = hdc.shell(serial, "mkdir -p " + UnixLsParser.shellQuote(full), 15);
        if (out.contains("[Fail]") || out.toLowerCase().contains("permission denied")) {
            throw new IOException("新建文件夹失败: " + out);
        }
    }

    @Override
    public void delete(RemoteFileEntry entry) throws IOException {
        if (entry.path().startsWith(PATH_COMPANION_INBOX + "/")) {
            hub.deleteFromPhone(entry.name());
            return;
        }
        if (entry.path().startsWith(hub.downloadDir().toAbsolutePath().toString())) {
            Files.deleteIfExists(Path.of(entry.path()));
            return;
        }
        String out = hdc.shell(serial, "rm -rf " + UnixLsParser.shellQuote(entry.path()), 15);
        if (out.contains("[Fail]") || out.toLowerCase().contains("permission denied")) {
            throw new IOException("删除失败: " + out);
        }
    }

    @Override
    public void rename(RemoteFileEntry entry, String newName) throws IOException {
        if (entry.path().startsWith(PATH_COMPANION_INBOX + "/")) {
            throw new IOException("伴侣收件箱不支持远端重命名");
        }
        if (entry.path().startsWith(hub.downloadDir().toAbsolutePath().toString())) {
            Path src = Path.of(entry.path());
            Files.move(src, src.resolveSibling(newName));
            return;
        }
        String parent = parentPath(entry.path());
        String dst = "/".equals(parent) ? ("/" + newName) : (parent + "/" + newName);
        String out = hdc.shell(serial,
                "mv " + UnixLsParser.shellQuote(entry.path()) + " " + UnixLsParser.shellQuote(dst), 15);
        if (out.contains("[Fail]") || out.toLowerCase().contains("permission denied")) {
            throw new IOException("重命名失败: " + out);
        }
    }

    @Override
    public boolean canNavigateUp(String currentPath) {
        return currentPath != null && currentPath.startsWith("/") && !"/".equals(currentPath);
    }

    @Override
    public boolean supportsCompanionLaunch() {
        return true;
    }

    @Override
    public boolean isCompanionConnected() {
        return hub.isConnected();
    }

    @Override
    public void launchCompanion() {
        Thread t = new Thread(() -> {
            String bundle = resolveCompanionBundle();
            if (bundle == null || bundle.isBlank()) {
                log.warn("no UniLink companion bundle found on {}", serial);
                return;
            }
            String out = hdc.shell(serial, "aa start -a EntryAbility -b " + bundle, 10);
            log.info("launched UniLink companion ({}): {}", bundle, out);
        }, "launch-companion-" + serial);
        t.setDaemon(true);
        t.start();
    }

    private String resolveCompanionBundle() {
        if (config != null && config.audioBundleName() != null && !config.audioBundleName().isBlank()) {
            if (hdc.isBundleInstalled(serial, config.audioBundleName())) {
                return config.audioBundleName();
            }
        }
        Optional<String> discovered = hdc.discoverAudioCaptureBundle(serial);
        return discovered.orElse(config != null ? config.audioBundleName() : "com.bg.harmony.audiocapture");
    }

    @Override
    public void setCompanionEventListener(Consumer<String> statusListener, Consumer<Path> incomingFileListener) {
        hub.setListeners(statusListener, incomingFileListener);
    }

    @Override
    public String backendSummary() {
        return "鸿蒙无线互传 · 伴侣收件箱支持双向照片/文件收发，临时目录支持 HDC 直传";
    }

    @Override
    public void close() {
        hub.close();
    }
}
