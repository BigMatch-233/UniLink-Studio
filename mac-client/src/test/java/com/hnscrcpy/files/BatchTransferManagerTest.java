package com.hnscrcpy.files;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class BatchTransferManagerTest {

    private static final class FakeBackend implements RemoteFileBackend {
        final Map<String, byte[]> remoteFiles = new ConcurrentHashMap<>();
        final List<String> mkdirCalls = new CopyOnWriteArrayList<>();
        final AtomicInteger activeWorkers = new AtomicInteger(0);
        final AtomicInteger maxObservedConcurrency = new AtomicInteger(0);
        volatile long delayMs = 0;
        volatile String failOnName = null;

        @Override
        public List<Bookmark> bookmarks() {
            return List.of(new Bookmark("Storage", "/sdcard"));
        }

        @Override
        public String defaultPath() {
            return "/sdcard";
        }

        @Override
        public List<RemoteFileEntry> list(String dirPath) {
            String prefix = dirPath.endsWith("/") ? dirPath : dirPath + "/";
            List<RemoteFileEntry> result = new ArrayList<>();
            var seenDirs = new java.util.HashSet<String>();
            for (var e : remoteFiles.entrySet()) {
                if (e.getKey().startsWith(prefix)) {
                    String rest = e.getKey().substring(prefix.length());
                    int slash = rest.indexOf('/');
                    if (slash < 0) {
                        result.add(new RemoteFileEntry(rest, e.getKey(), false, e.getValue().length, "2026-12-14 10:00"));
                    } else {
                        String subDir = rest.substring(0, slash);
                        if (seenDirs.add(subDir)) {
                            result.add(new RemoteFileEntry(subDir, prefix + subDir, true, 0, "2026-12-14 10:00"));
                        }
                    }
                }
            }
            return result;
        }

        @Override
        public void upload(Path localFile, String remoteDirPath) throws IOException {
            int cur = activeWorkers.incrementAndGet();
            maxObservedConcurrency.accumulateAndGet(cur, Math::max);
            try {
                if (delayMs > 0) {
                    Thread.sleep(delayMs);
                }
                String name = localFile.getFileName().toString();
                if (name.equals(failOnName)) {
                    throw new IOException("simulated failure for " + name);
                }
                String remote = (remoteDirPath.endsWith("/") ? remoteDirPath : remoteDirPath + "/") + name;
                remoteFiles.put(remote, Files.readAllBytes(localFile));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            } finally {
                activeWorkers.decrementAndGet();
            }
        }

        @Override
        public void download(RemoteFileEntry entry, Path localDestFile) throws IOException {
            byte[] data = remoteFiles.get(entry.path());
            if (data == null) {
                throw new IOException("missing remote file: " + entry.path());
            }
            Files.createDirectories(localDestFile.getParent());
            Files.write(localDestFile, data);
        }

        @Override
        public void mkdir(String parentDir, String folderName) {
            mkdirCalls.add(parentDir + "/" + folderName);
        }

        @Override
        public void delete(RemoteFileEntry entry) {
            remoteFiles.remove(entry.path());
        }

        @Override
        public void rename(RemoteFileEntry entry, String newName) {
        }
    }

    @Test
    @DisplayName("recursively uploads nested folders with 3-way concurrency")
    void recursiveUpload_concurrent(@TempDir Path tempDir) throws Exception {
        Path root = tempDir.resolve("Design_Assets");
        Path sub = root.resolve("icons");
        Files.createDirectories(sub);
        Files.writeString(root.resolve("spec.txt"), "hello-spec");
        Files.writeString(sub.resolve("a.svg"), "<svg>a</svg>");
        Files.writeString(sub.resolve("b.svg"), "<svg>b</svg>");
        Files.writeString(sub.resolve("c.svg"), "<svg>c</svg>");

        FakeBackend backend = new FakeBackend();
        backend.delayMs = 40;
        CountDownLatch idleLatch = new CountDownLatch(1);

        try (BatchTransferManager mgr = new BatchTransferManager(backend, 3)) {
            mgr.setOnBatchIdle(idleLatch::countDown);
            mgr.enqueueUpload(List.of(root), "/sdcard/Work");
            assertThat(idleLatch.await(5, TimeUnit.SECONDS)).isTrue();

            BatchTransferManager.QueueSnapshot snap = mgr.snapshot();
            assertThat(snap.completedCount()).isEqualTo(4);
            assertThat(snap.failedCount()).isZero();
            assertThat(backend.remoteFiles).containsKeys(
                    "/sdcard/Work/Design_Assets/spec.txt",
                    "/sdcard/Work/Design_Assets/icons/a.svg",
                    "/sdcard/Work/Design_Assets/icons/b.svg",
                    "/sdcard/Work/Design_Assets/icons/c.svg");
            assertThat(backend.maxObservedConcurrency.get()).isGreaterThanOrEqualTo(2);
        }
    }

    @Test
    @DisplayName("recursively downloads remote folders and respects SKIP / RENAME conflict policies")
    void recursiveDownload_conflictPolicies(@TempDir Path tempDir) throws Exception {
        FakeBackend backend = new FakeBackend();
        backend.remoteFiles.put("/sdcard/Album/p1.jpg", "img-1".getBytes());
        backend.remoteFiles.put("/sdcard/Album/sub/p2.jpg", "img-2".getBytes());

        Path dest = tempDir.resolve("export");
        Files.createDirectories(dest.resolve("Album"));
        Files.writeString(dest.resolve("Album/p1.jpg"), "existing-local");

        CountDownLatch latch1 = new CountDownLatch(1);
        try (BatchTransferManager mgr = new BatchTransferManager(backend, 2)) {
            mgr.setConflictPolicy(BatchTransferManager.ConflictPolicy.SKIP);
            mgr.setOnBatchIdle(latch1::countDown);
            mgr.enqueueDownload(
                    List.of(new RemoteFileEntry("Album", "/sdcard/Album", true, 0, "2026-12-14 10:00")),
                    dest);
            assertThat(latch1.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(Files.readString(dest.resolve("Album/p1.jpg"))).isEqualTo("existing-local");
            assertThat(Files.readString(dest.resolve("Album/sub/p2.jpg"))).isEqualTo("img-2");
            assertThat(mgr.snapshot().skippedCount()).isEqualTo(1);
            assertThat(mgr.snapshot().completedCount()).isEqualTo(1);

            // Switch to RENAME and download again -> creates p1 (1).jpg
            CountDownLatch latch2 = new CountDownLatch(1);
            mgr.setConflictPolicy(BatchTransferManager.ConflictPolicy.RENAME);
            mgr.setOnBatchIdle(latch2::countDown);
            mgr.enqueueDownload(
                    List.of(new RemoteFileEntry("p1.jpg", "/sdcard/Album/p1.jpg", false, 5, "2026-12-14 10:00")),
                    dest.resolve("Album"));
            assertThat(latch2.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(Files.readString(dest.resolve("Album/p1 (1).jpg"))).isEqualTo("img-1");
        }
    }

    @Test
    @DisplayName("retries failed uploads cleanly after transient error clears")
    void retryFailed_recovers(@TempDir Path tempDir) throws Exception {
        Path f = tempDir.resolve("video.mp4");
        Files.writeString(f, "0123456789");

        FakeBackend backend = new FakeBackend();
        backend.failOnName = "video.mp4";
        CountDownLatch latch1 = new CountDownLatch(1);

        try (BatchTransferManager mgr = new BatchTransferManager(backend, 2)) {
            mgr.setOnBatchIdle(latch1::countDown);
            mgr.enqueueUpload(List.of(f), "/sdcard/Movies");
            assertThat(latch1.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(mgr.snapshot().failedCount()).isEqualTo(1);

            backend.failOnName = null;
            CountDownLatch latch2 = new CountDownLatch(1);
            mgr.setOnBatchIdle(latch2::countDown);
            mgr.retryFailed();
            assertThat(latch2.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(mgr.snapshot().failedCount()).isZero();
            assertThat(mgr.snapshot().completedCount()).isEqualTo(1);
            assertThat(backend.remoteFiles).containsKey("/sdcard/Movies/video.mp4");
        }
    }
}
