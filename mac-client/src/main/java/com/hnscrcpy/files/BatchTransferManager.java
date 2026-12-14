package com.hnscrcpy.files;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * 跨平台多路并发批量文件传输引擎（支持文件 + 文件夹递归批量导入/导出、冲突策略、实时速率统计、取消与失败重试）。
 * <p>
 * - Android ADB：默认 3 路并发，大幅提升多小文件/相册/资源目录批量传输效率；
 * - HarmonyOS 伴侣单链路：自动降为 1 路顺序传输，保证 TCP 字节流帧序绝对安全。
 */
public final class BatchTransferManager implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BatchTransferManager.class);

    public enum Direction {
        UPLOAD("上传"),
        DOWNLOAD("下载");

        private final String label;

        Direction(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum ConflictPolicy {
        OVERWRITE("覆盖"),
        SKIP("跳过已存在"),
        RENAME("自动重命名");

        private final String label;

        ConflictPolicy(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum TaskStatus {
        QUEUED, RUNNING, DONE, SKIPPED, FAILED, CANCELLED
    }

    public record TaskView(
            long id,
            String name,
            String detailPath,
            Direction direction,
            long sizeBytes,
            TaskStatus status,
            double progress,
            String message) {
    }

    public record QueueSnapshot(
            List<TaskView> tasks,
            int activeCount,
            int queuedCount,
            int completedCount,
            int skippedCount,
            int failedCount,
            int totalCount,
            long completedBytes,
            long totalBytes,
            double speedBytesPerSec,
            int concurrency) {

        public double overallProgress() {
            if (totalCount == 0) {
                return 0.0;
            }
            if (totalBytes > 0) {
                return Math.max(0.0, Math.min(1.0, (double) completedBytes / totalBytes));
            }
            return Math.max(0.0, Math.min(1.0, (double) (completedCount + skippedCount) / totalCount));
        }

        public boolean isBusy() {
            return activeCount > 0 || queuedCount > 0;
        }
    }

    private static final class MutableTask {
        final long id;
        final String name;
        final String detailPath;
        final Direction direction;
        final long sizeBytes;
        final Path localPath;
        final String remoteTargetDir;
        final RemoteFileEntry remoteEntry;
        final Path localDestDir;

        volatile TaskStatus status = TaskStatus.QUEUED;
        volatile double progress = 0.0;
        volatile String message = "排队中";

        MutableTask(long id, String name, String detailPath, Direction direction, long sizeBytes,
                    Path localPath, String remoteTargetDir, RemoteFileEntry remoteEntry, Path localDestDir) {
            this.id = id;
            this.name = name;
            this.detailPath = detailPath;
            this.direction = direction;
            this.sizeBytes = Math.max(0L, sizeBytes);
            this.localPath = localPath;
            this.remoteTargetDir = remoteTargetDir;
            this.remoteEntry = remoteEntry;
            this.localDestDir = localDestDir;
        }

        TaskView snapshot() {
            return new TaskView(id, name, detailPath, direction, sizeBytes, status, progress, message);
        }
    }

    private final RemoteFileBackend backend;
    private final int concurrency;
    private final ExecutorService pool;
    private final ExecutorService scanner;
    private final List<MutableTask> tasks = new CopyOnWriteArrayList<>();
    private final AtomicLong idSeq = new AtomicLong(1);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicLong batchWindowStartNs = new AtomicLong(0);
    private final AtomicLong batchWindowBytes = new AtomicLong(0);

    private volatile ConflictPolicy conflictPolicy = ConflictPolicy.OVERWRITE;
    private volatile Consumer<QueueSnapshot> listener = snap -> { };
    private volatile Runnable onBatchIdle = () -> { };

    public BatchTransferManager(RemoteFileBackend backend, int concurrency) {
        this.backend = backend;
        this.concurrency = Math.max(1, Math.min(4, concurrency));
        AtomicInteger idx = new AtomicInteger(1);
        this.pool = Executors.newFixedThreadPool(this.concurrency, r -> {
            Thread t = new Thread(r, "batch-xfer-" + idx.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
        this.scanner = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "batch-xfer-scan");
            t.setDaemon(true);
            return t;
        });
    }

    public int concurrency() {
        return concurrency;
    }

    public ConflictPolicy conflictPolicy() {
        return conflictPolicy;
    }

    public void setConflictPolicy(ConflictPolicy policy) {
        if (policy != null) {
            this.conflictPolicy = policy;
        }
    }

    public void setListener(Consumer<QueueSnapshot> listener) {
        this.listener = listener != null ? listener : snap -> { };
    }

    public void setOnBatchIdle(Runnable onBatchIdle) {
        this.onBatchIdle = onBatchIdle != null ? onBatchIdle : () -> { };
    }

    /**
     * 批量上传本地文件与文件夹（递归保留目录层级）。
     */
    public void enqueueUpload(List<Path> localItems, String remoteTargetDir) {
        if (localItems == null || localItems.isEmpty() || closed.get()) {
            return;
        }
        cancelled.set(false);
        resetSpeedWindowIfIdle();
        List<Path> itemsCopy = List.copyOf(localItems);
        scanner.execute(() -> {
            try {
                Set<String> createdDirs = new HashSet<>();
                Map<String, Set<String>> existingByDir = new HashMap<>();
                for (Path item : itemsCopy) {
                    if (cancelled.get() || closed.get()) {
                        return;
                    }
                    if (!Files.exists(item)) {
                        continue;
                    }
                    if (Files.isDirectory(item)) {
                        walkAndEnqueueUploadDir(item, remoteTargetDir, createdDirs, existingByDir);
                    } else {
                        long size = safeSize(item);
                        String fileName = item.getFileName().toString();
                        enqueueUploadSingle(item, remoteTargetDir, fileName, fileName, size, existingByDir);
                    }
                }
            } catch (Exception ex) {
                log.warn("enqueueUpload scan failed: {}", ex.toString());
            }
        });
    }

    private void walkAndEnqueueUploadDir(Path rootDir, String remoteBaseDir,
                                         Set<String> createdDirs, Map<String, Set<String>> existingByDir)
            throws IOException {
        String rootName = rootDir.getFileName().toString();
        boolean flatCompanion = isFlatVirtualDir(remoteBaseDir);
        String remoteRoot = flatCompanion ? remoteBaseDir : joinRemote(remoteBaseDir, rootName);
        if (!flatCompanion && createdDirs.add(remoteRoot)) {
            tryMkdir(remoteBaseDir, rootName);
        }

        try (Stream<Path> walk = Files.walk(rootDir)) {
            List<Path> all = walk.sorted().toList();
            for (Path p : all) {
                if (cancelled.get() || closed.get()) {
                    return;
                }
                if (p.equals(rootDir)) {
                    continue;
                }
                Path rel = rootDir.relativize(p);
                if (Files.isDirectory(p)) {
                    if (!flatCompanion) {
                        String relUnix = toUnixRelative(rel);
                        String target = joinRemote(remoteRoot, relUnix);
                        if (createdDirs.add(target)) {
                            String parent = parentUnix(target);
                            String leaf = p.getFileName().toString();
                            tryMkdir(parent, leaf);
                        }
                    }
                } else if (Files.isRegularFile(p)) {
                    String name = p.getFileName().toString();
                    if (name.equals(".DS_Store") || name.equals("Thumbs.db")) {
                        continue;
                    }
                    String targetDir;
                    if (flatCompanion) {
                        targetDir = remoteBaseDir;
                    } else {
                        Path relParent = rel.getParent();
                        targetDir = relParent == null
                                ? remoteRoot
                                : joinRemote(remoteRoot, toUnixRelative(relParent));
                    }
                    String display = rootName + "/" + toUnixRelative(rel);
                    enqueueUploadSingle(p, targetDir, name, display, safeSize(p), existingByDir);
                }
            }
        }
    }

    private void enqueueUploadSingle(Path localFile, String targetDir, String name, String display,
                                     long size, Map<String, Set<String>> existingByDir) {
        ConflictPolicy policy = this.conflictPolicy;
        if (policy == ConflictPolicy.SKIP || policy == ConflictPolicy.RENAME) {
            Set<String> existing = existingByDir.computeIfAbsent(targetDir, this::safeRemoteNames);
            if (existing.contains(name)) {
                if (policy == ConflictPolicy.SKIP) {
                    MutableTask skipped = new MutableTask(idSeq.getAndIncrement(), name, display,
                            Direction.UPLOAD, size, localFile, targetDir, null, null);
                    skipped.status = TaskStatus.SKIPPED;
                    skipped.progress = 1.0;
                    skipped.message = "已存在 · 跳过";
                    tasks.add(skipped);
                    emitSnapshot();
                    return;
                }
                // RENAME: 预占位
                String unique = uniqueName(name, existing);
                existing.add(unique);
                MutableTask renamed = new MutableTask(idSeq.getAndIncrement(), unique, display,
                        Direction.UPLOAD, size, localFile, targetDir, null, null);
                tasks.add(renamed);
                emitSnapshot();
                submitTask(renamed, unique);
                return;
            }
            existing.add(name);
        }
        MutableTask task = new MutableTask(idSeq.getAndIncrement(), name, display,
                Direction.UPLOAD, size, localFile, targetDir, null, null);
        tasks.add(task);
        emitSnapshot();
        submitTask(task, null);
    }

    /**
     * 批量下载远端文件与文件夹（递归保留目录层级）。
     */
    public void enqueueDownload(List<RemoteFileEntry> entries, Path localDestDir) {
        if (entries == null || entries.isEmpty() || localDestDir == null || closed.get()) {
            return;
        }
        cancelled.set(false);
        resetSpeedWindowIfIdle();
        List<RemoteFileEntry> entriesCopy = List.copyOf(entries);
        scanner.execute(() -> {
            try {
                Files.createDirectories(localDestDir);
                for (RemoteFileEntry entry : entriesCopy) {
                    if (cancelled.get() || closed.get()) {
                        return;
                    }
                    if (entry.directory()) {
                        walkAndEnqueueDownloadDir(entry, localDestDir.resolve(entry.name()), entry.name());
                    } else {
                        enqueueDownloadSingle(entry, localDestDir, entry.name());
                    }
                }
            } catch (Exception ex) {
                log.warn("enqueueDownload scan failed: {}", ex.toString());
            }
        });
    }

    private void walkAndEnqueueDownloadDir(RemoteFileEntry dirEntry, Path localDir, String displayPrefix) {
        try {
            Files.createDirectories(localDir);
            List<RemoteFileEntry> children = backend.list(dirEntry.path());
            for (RemoteFileEntry child : children) {
                if (cancelled.get() || closed.get()) {
                    return;
                }
                String childDisplay = displayPrefix + "/" + child.name();
                if (child.directory()) {
                    walkAndEnqueueDownloadDir(child, localDir.resolve(child.name()), childDisplay);
                } else {
                    enqueueDownloadSingle(child, localDir, childDisplay);
                }
            }
        } catch (Exception ex) {
            MutableTask failed = new MutableTask(idSeq.getAndIncrement(), dirEntry.name(), displayPrefix,
                    Direction.DOWNLOAD, 0L, null, null, dirEntry, localDir);
            failed.status = TaskStatus.FAILED;
            failed.message = "目录扫描失败: " + ex.getMessage();
            tasks.add(failed);
            emitSnapshot();
        }
    }

    private void enqueueDownloadSingle(RemoteFileEntry entry, Path localDir, String displayPath) {
        MutableTask task = new MutableTask(idSeq.getAndIncrement(), entry.name(), displayPath,
                Direction.DOWNLOAD, Math.max(0L, entry.sizeBytes()), null, null, entry, localDir);
        tasks.add(task);
        emitSnapshot();
        submitTask(task, null);
    }

    private void submitTask(MutableTask task, String uploadOverrideName) {
        pool.execute(() -> {
            if (cancelled.get() || closed.get()) {
                task.status = TaskStatus.CANCELLED;
                task.message = "已取消";
                emitSnapshot();
                return;
            }
            task.status = TaskStatus.RUNNING;
            task.progress = 0.15;
            task.message = task.direction == Direction.UPLOAD ? "上传中…" : "下载中…";
            emitSnapshot();

            long t0 = System.nanoTime();
            try {
                if (task.direction == Direction.UPLOAD) {
                    executeUpload(task, uploadOverrideName);
                } else {
                    executeDownload(task);
                }
                if (task.status == TaskStatus.RUNNING) {
                    long elapsedNs = Math.max(1_000_000L, System.nanoTime() - t0);
                    double mbps = (task.sizeBytes / (1024.0 * 1024.0)) / (elapsedNs / 1e9);
                    task.status = TaskStatus.DONE;
                    task.progress = 1.0;
                    task.message = task.sizeBytes >= 100 * 1024
                            ? String.format("已完成 · %.1f MB/s", mbps) : "已完成";
                    batchWindowBytes.addAndGet(task.sizeBytes);
                }
            } catch (Exception ex) {
                task.status = TaskStatus.FAILED;
                task.progress = 0.0;
                task.message = ex.getMessage() != null ? ex.getMessage() : ex.toString();
                log.warn("batch {} failed ({}): {}", task.direction, task.detailPath, ex.toString());
            }
            QueueSnapshot snap = emitSnapshot();
            if (!snap.isBusy()) {
                try {
                    onBatchIdle.run();
                } catch (RuntimeException ignored) {
                }
            }
        });
    }

    private void executeUpload(MutableTask task, String overrideName) throws IOException {
        if (overrideName == null || overrideName.equals(task.localPath.getFileName().toString())) {
            backend.upload(task.localPath, task.remoteTargetDir);
            return;
        }
        // RENAME 策略：用临时目录硬链接/复制出重命名副本上传后再清理
        Path tmpDir = Files.createTempDirectory("unilink-rename-");
        Path renamed = tmpDir.resolve(overrideName);
        try {
            try {
                Files.createLink(renamed, task.localPath);
            } catch (Exception ex) {
                Files.copy(task.localPath, renamed);
            }
            backend.upload(renamed, task.remoteTargetDir);
        } finally {
            try {
                Files.deleteIfExists(renamed);
                Files.deleteIfExists(tmpDir);
            } catch (IOException ignored) {
            }
        }
    }

    private void executeDownload(MutableTask task) throws IOException {
        Files.createDirectories(task.localDestDir);
        Path target = task.localDestDir.resolve(task.remoteEntry.name());
        ConflictPolicy policy = this.conflictPolicy;
        if (Files.exists(target)) {
            if (policy == ConflictPolicy.SKIP) {
                task.status = TaskStatus.SKIPPED;
                task.progress = 1.0;
                task.message = "本地已存在 · 跳过";
                return;
            }
            if (policy == ConflictPolicy.RENAME) {
                target = resolveUniqueLocalPath(target);
            }
        }
        backend.download(task.remoteEntry, target);
    }

    public void retryFailed() {
        if (closed.get()) {
            return;
        }
        cancelled.set(false);
        resetSpeedWindowIfIdle();
        for (MutableTask task : tasks) {
            if (task.status == TaskStatus.FAILED || task.status == TaskStatus.CANCELLED) {
                if (task.direction == Direction.UPLOAD && task.localPath == null) {
                    continue;
                }
                if (task.direction == Direction.DOWNLOAD && (task.remoteEntry == null || task.remoteEntry.directory())) {
                    continue;
                }
                task.status = TaskStatus.QUEUED;
                task.progress = 0.0;
                task.message = "重试排队中";
                submitTask(task, null);
            }
        }
        emitSnapshot();
    }

    public void cancelPending() {
        cancelled.set(true);
        for (MutableTask task : tasks) {
            if (task.status == TaskStatus.QUEUED) {
                task.status = TaskStatus.CANCELLED;
                task.message = "已取消";
            }
        }
        emitSnapshot();
    }

    public void clearFinished() {
        tasks.removeIf(t -> t.status == TaskStatus.DONE
                || t.status == TaskStatus.SKIPPED
                || t.status == TaskStatus.CANCELLED);
        if (tasks.isEmpty()) {
            batchWindowStartNs.set(0);
            batchWindowBytes.set(0);
        }
        emitSnapshot();
    }

    public QueueSnapshot snapshot() {
        List<TaskView> views = new ArrayList<>(tasks.size());
        int active = 0;
        int queued = 0;
        int done = 0;
        int skipped = 0;
        int failed = 0;
        long totalBytes = 0;
        long doneBytes = 0;

        for (MutableTask t : tasks) {
            TaskView v = t.snapshot();
            views.add(v);
            totalBytes += v.sizeBytes();
            switch (v.status()) {
                case RUNNING -> {
                    active++;
                    doneBytes += (long) (v.sizeBytes() * v.progress());
                }
                case QUEUED -> queued++;
                case DONE -> {
                    done++;
                    doneBytes += v.sizeBytes();
                }
                case SKIPPED -> {
                    skipped++;
                    doneBytes += v.sizeBytes();
                }
                case FAILED -> failed++;
                case CANCELLED -> { }
            }
        }
        // 最新任务排在最前，便于队列卡片查看
        Collections.reverse(views);

        double speedBps = 0.0;
        long startNs = batchWindowStartNs.get();
        long windowBytes = batchWindowBytes.get();
        if (startNs > 0 && windowBytes > 0) {
            double sec = Math.max(0.15, (System.nanoTime() - startNs) / 1e9);
            speedBps = windowBytes / sec;
        }
        return new QueueSnapshot(views, active, queued, done, skipped, failed,
                tasks.size(), doneBytes, totalBytes, speedBps, concurrency);
    }

    private QueueSnapshot emitSnapshot() {
        QueueSnapshot snap = snapshot();
        try {
            listener.accept(snap);
        } catch (RuntimeException ignored) {
        }
        return snap;
    }

    private void resetSpeedWindowIfIdle() {
        boolean anyRunning = tasks.stream()
                .anyMatch(t -> t.status == TaskStatus.RUNNING || t.status == TaskStatus.QUEUED);
        if (!anyRunning) {
            batchWindowStartNs.set(System.nanoTime());
            batchWindowBytes.set(0);
        }
    }

    private void tryMkdir(String parent, String leaf) {
        try {
            backend.mkdir(parent, leaf);
        } catch (Exception ex) {
            log.debug("mkdir {}/{} ignored: {}", parent, leaf, ex.toString());
        }
    }

    private Set<String> safeRemoteNames(String remoteDir) {
        Set<String> names = new HashSet<>();
        try {
            for (RemoteFileEntry e : backend.list(remoteDir)) {
                names.add(e.name());
            }
        } catch (Exception ignored) {
        }
        return names;
    }

    static Path resolveUniqueLocalPath(Path original) {
        if (!Files.exists(original)) {
            return original;
        }
        String fileName = original.getFileName().toString();
        String base = fileName;
        String ext = "";
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) {
            base = fileName.substring(0, dot);
            ext = fileName.substring(dot);
        }
        Path parent = original.getParent();
        for (int i = 1; i < 10_000; i++) {
            Path candidate = parent.resolve(base + " (" + i + ")" + ext);
            if (!Files.exists(candidate)) {
                return candidate;
            }
        }
        return parent.resolve(base + "_" + System.currentTimeMillis() + ext);
    }

    static String uniqueName(String fileName, Set<String> existing) {
        if (!existing.contains(fileName)) {
            return fileName;
        }
        String base = fileName;
        String ext = "";
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) {
            base = fileName.substring(0, dot);
            ext = fileName.substring(dot);
        }
        for (int i = 1; i < 10_000; i++) {
            String candidate = base + " (" + i + ")" + ext;
            if (!existing.contains(candidate)) {
                return candidate;
            }
        }
        return base + "_" + System.currentTimeMillis() + ext;
    }

    private static boolean isFlatVirtualDir(String dir) {
        return dir != null && (dir.startsWith("companion://") || dir.startsWith("mac://"));
    }

    private static String joinRemote(String base, String rel) {
        if (base == null || base.isEmpty() || "/".equals(base)) {
            return "/" + rel;
        }
        String b = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        String r = rel.startsWith("/") ? rel.substring(1) : rel;
        return b + "/" + r;
    }

    private static String parentUnix(String path) {
        if (path == null || path.isEmpty() || "/".equals(path)) {
            return "/";
        }
        int idx = path.lastIndexOf('/');
        return idx <= 0 ? "/" : path.substring(0, idx);
    }

    private static String toUnixRelative(Path rel) {
        return rel.toString().replace('\\', '/');
    }

    private static long safeSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 0L;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        cancelled.set(true);
        scanner.shutdownNow();
        pool.shutdownNow();
    }
}
