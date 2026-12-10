package com.hnscrcpy.files;

import com.hnscrcpy.device.HdcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Mac 端鸿蒙文件互传中心：通过 {@code hdc -t <sn> rport tcp:9961 tcp:<localPort>}
 * 与手机端「UniLink 伴侣」保持双向长连接，实现相册/文件无线互传与收件箱管理。
 */
public final class HarmonyFileHub implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(HarmonyFileHub.class);
    private static final String REMOTE_NODE = "tcp:" + HarmonyFileProtocol.PHONE_FILE_PORT;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final String serial;
    private final HdcClient hdc;
    private final Path downloadDir;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Object writeLock = new Object();

    private volatile ServerSocket serverSocket;
    private volatile Socket clientSocket;
    private volatile DataOutputStream clientOut;
    private volatile int localPort = -1;
    private volatile boolean companionConnected;

    private volatile Consumer<String> statusListener = s -> { };
    private volatile Consumer<Path> incomingFileListener = p -> { };
    private volatile CompletableFuture<List<RemoteFileEntry>> pendingListFuture;
    private volatile CompletableFuture<String> pendingAckFuture;
    private volatile CompletableFuture<Path> pendingPullFuture;
    private volatile Path pendingPullTarget;

    public HarmonyFileHub(String serial, HdcClient hdc) {
        this(serial, hdc, Path.of(System.getProperty("user.home"), "Downloads", "UniLink"));
    }

    public HarmonyFileHub(String serial, HdcClient hdc, Path downloadDir) {
        this.serial = serial;
        this.hdc = hdc;
        this.downloadDir = downloadDir;
    }

    public void setListeners(Consumer<String> statusListener, Consumer<Path> incomingFileListener) {
        this.statusListener = statusListener != null ? statusListener : s -> { };
        this.incomingFileListener = incomingFileListener != null ? incomingFileListener : p -> { };
    }

    public boolean isConnected() {
        return companionConnected && clientSocket != null && !clientSocket.isClosed();
    }

    public Path downloadDir() {
        return downloadDir;
    }

    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(this::runServer, "harmony-file-hub-" + serial);
        t.setDaemon(true);
        t.start();
    }

    private void runServer() {
        try {
            Files.createDirectories(downloadDir);
            ServerSocket ss = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
            ss.setSoTimeout(1000);
            this.serverSocket = ss;
            this.localPort = ss.getLocalPort();

            hdc.rportRemove(serial, REMOTE_NODE, null);
            boolean ok = hdc.rport(serial, REMOTE_NODE, "tcp:" + localPort);
            if (!ok) {
                log.warn("harmony file hub rport 9961 failed for {}", serial);
                statusListener.accept("伴侣互传隧道建立失败（仍可使用设备临时目录）");
                return;
            }
            log.info("harmony file hub listening on 127.0.0.1:{} (rport 9961)", localPort);

            while (running.get() && !ss.isClosed()) {
                Socket sock;
                try {
                    sock = ss.accept();
                } catch (SocketTimeoutException e) {
                    continue;
                } catch (IOException e) {
                    break;
                }
                handleClient(sock);
            }
        } catch (IOException e) {
            if (running.get()) {
                log.warn("harmony file hub stopped: {}", e.toString());
            }
        }
    }

    private void handleClient(Socket sock) {
        this.clientSocket = sock;
        try (Socket s = sock) {
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            DataInputStream dis = new DataInputStream(new BufferedInputStream(s.getInputStream(), 65536));
            DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 65536));
            this.clientOut = dos;
            this.companionConnected = true;
            statusListener.accept("🟢 UniLink 伴侣已连接 · 可随时在手机发送照片/文件到 Mac");

            while (running.get() && !s.isClosed()) {
                HarmonyFileProtocol.FrameHeader h = HarmonyFileProtocol.readHeader(dis);
                if (h == null) {
                    break;
                }
                switch (h.type()) {
                    case HarmonyFileProtocol.MSG_HELLO -> {
                        if (h.payloadLen() > 0) {
                            HarmonyFileProtocol.readPayloadBytes(dis, h.payloadLen());
                        }
                        statusListener.accept("🟢 UniLink 伴侣已连接 (" + h.name() + ")");
                    }
                    case HarmonyFileProtocol.MSG_FILE_TO_MAC -> receiveFileFromPhone(dis, h);
                    case HarmonyFileProtocol.MSG_ACK -> {
                        if (h.payloadLen() > 0) {
                            HarmonyFileProtocol.readPayloadBytes(dis, h.payloadLen());
                        }
                        CompletableFuture<String> ackF = this.pendingAckFuture;
                        if (ackF != null) {
                            ackF.complete(h.name());
                        }
                    }
                    case HarmonyFileProtocol.MSG_LIST_RESP -> {
                        byte[] raw = HarmonyFileProtocol.readPayloadBytes(dis, h.payloadLen());
                        List<RemoteFileEntry> entries = parseInboxList(
                                new String(raw, StandardCharsets.UTF_8));
                        CompletableFuture<List<RemoteFileEntry>> listF = this.pendingListFuture;
                        if (listF != null) {
                            listF.complete(entries);
                        }
                    }
                    case HarmonyFileProtocol.MSG_PING -> {
                        if (h.payloadLen() > 0) {
                            HarmonyFileProtocol.readPayloadBytes(dis, h.payloadLen());
                        }
                        synchronized (writeLock) {
                            HarmonyFileProtocol.writeControlFrame(dos, HarmonyFileProtocol.MSG_PONG, "", null);
                        }
                    }
                    default -> {
                        if (h.payloadLen() > 0) {
                            HarmonyFileProtocol.readPayloadBytes(dis, h.payloadLen());
                        }
                    }
                }
            }
        } catch (IOException e) {
            log.debug("harmony companion file client disconnected: {}", e.toString());
        } finally {
            this.companionConnected = false;
            this.clientOut = null;
            this.clientSocket = null;
            failPending("UniLink 伴侣连接已断开");
            if (running.get()) {
                statusListener.accept("⚪ 等待手机打开「UniLink 伴侣」连接互传通道…");
            }
        }
    }

    private void receiveFileFromPhone(DataInputStream dis, HarmonyFileProtocol.FrameHeader h) throws IOException {
        String safeName = sanitizeFilename(h.name());
        Path pullDest = this.pendingPullTarget;
        CompletableFuture<Path> pullF = this.pendingPullFuture;
        boolean isPull = pullDest != null && pullF != null;

        Path outFile = isPull ? pullDest : uniqueTarget(downloadDir, safeName);
        Files.createDirectories(outFile.getParent());
        try (OutputStream fos = Files.newOutputStream(outFile)) {
            HarmonyFileProtocol.copyExact(dis, fos, h.payloadLen());
        }
        if (isPull) {
            this.pendingPullTarget = null;
            this.pendingPullFuture = null;
            pullF.complete(outFile);
        } else {
            log.info("received file from HarmonyOS phone: {} ({} bytes)", outFile, h.payloadLen());
            statusListener.accept("✅ 已收到手机发来的文件: " + outFile.getFileName());
            incomingFileListener.accept(outFile);
        }
    }

    /** 请求手机端「UniLink 伴侣」返回其已接收文件收件箱列表。 */
    public List<RemoteFileEntry> listCompanionInbox() throws IOException {
        DataOutputStream dos = requireClientOut();
        CompletableFuture<List<RemoteFileEntry>> future = new CompletableFuture<>();
        this.pendingListFuture = future;
        synchronized (writeLock) {
            HarmonyFileProtocol.writeControlFrame(dos, HarmonyFileProtocol.MSG_LIST_REQ, "", null);
        }
        try {
            return future.get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IOException("获取伴侣收件箱列表超时或失败: " + e.getMessage(), e);
        } finally {
            if (this.pendingListFuture == future) {
                this.pendingListFuture = null;
            }
        }
    }

    /** 无线推送文件到手机端「UniLink 伴侣」收件箱。 */
    public void sendFileToPhone(Path localFile) throws IOException {
        DataOutputStream dos = requireClientOut();
        long size = Files.size(localFile);
        String name = localFile.getFileName().toString();
        CompletableFuture<String> ack = new CompletableFuture<>();
        this.pendingAckFuture = ack;
        try (InputStream in = Files.newInputStream(localFile)) {
            synchronized (writeLock) {
                HarmonyFileProtocol.writeStreamFrame(
                        dos, HarmonyFileProtocol.MSG_FILE_TO_PHONE, name, in, size);
            }
        }
        try {
            ack.get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IOException("等待手机确认接收超时: " + e.getMessage(), e);
        } finally {
            if (this.pendingAckFuture == ack) {
                this.pendingAckFuture = null;
            }
        }
    }

    /** 从手机端「UniLink 伴侣」收件箱下载指定文件到 Mac。 */
    public void pullFileFromPhone(String filename, Path localDest) throws IOException {
        DataOutputStream dos = requireClientOut();
        CompletableFuture<Path> future = new CompletableFuture<>();
        this.pendingPullTarget = localDest;
        this.pendingPullFuture = future;
        synchronized (writeLock) {
            HarmonyFileProtocol.writeControlFrame(dos, HarmonyFileProtocol.MSG_PULL_REQ, filename, null);
        }
        try {
            future.get(60, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IOException("下载伴侣文件失败: " + e.getMessage(), e);
        } finally {
            if (this.pendingPullFuture == future) {
                this.pendingPullFuture = null;
                this.pendingPullTarget = null;
            }
        }
    }

    /** 删除手机端「UniLink 伴侣」收件箱中的指定文件。 */
    public void deleteFromPhone(String filename) throws IOException {
        DataOutputStream dos = requireClientOut();
        CompletableFuture<String> ack = new CompletableFuture<>();
        this.pendingAckFuture = ack;
        synchronized (writeLock) {
            HarmonyFileProtocol.writeControlFrame(dos, HarmonyFileProtocol.MSG_DELETE_REQ, filename, null);
        }
        try {
            ack.get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IOException("删除伴侣文件失败: " + e.getMessage(), e);
        } finally {
            if (this.pendingAckFuture == ack) {
                this.pendingAckFuture = null;
            }
        }
    }

    private DataOutputStream requireClientOut() throws IOException {
        DataOutputStream dos = this.clientOut;
        if (dos == null || !isConnected()) {
            throw new IOException("手机端「UniLink 伴侣」尚未连接，请先点击左侧「唤醒手机伴侣」");
        }
        return dos;
    }

    private void failPending(String reason) {
        IOException ex = new IOException(reason);
        CompletableFuture<List<RemoteFileEntry>> lf = this.pendingListFuture;
        if (lf != null) lf.completeExceptionally(ex);
        CompletableFuture<String> af = this.pendingAckFuture;
        if (af != null) af.completeExceptionally(ex);
        CompletableFuture<Path> pf = this.pendingPullFuture;
        if (pf != null) pf.completeExceptionally(ex);
    }

    static List<RemoteFileEntry> parseInboxList(String text) {
        List<RemoteFileEntry> list = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return list;
        }
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\t");
            String name = parts[0].trim();
            if (name.isEmpty()) {
                continue;
            }
            long size = parts.length >= 2 ? parseLongSafe(parts[1]) : 0;
            long mtimeMs = parts.length >= 3 ? parseLongSafe(parts[2]) : 0;
            String timeStr = mtimeMs > 0 ? TIME_FMT.format(Instant.ofEpochMilli(mtimeMs)) : "—";
            list.add(new RemoteFileEntry(name, "companion://inbox/" + name, false, size, timeStr));
        }
        list.sort(Comparator.comparing(RemoteFileEntry::modifiedDisplay).reversed());
        return list;
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String sanitizeFilename(String raw) {
        if (raw == null || raw.isBlank()) {
            return "file-" + System.currentTimeMillis();
        }
        String base = Path.of(raw.replace('\\', '/')).getFileName().toString();
        return base.replaceAll("[/\\\\:*?\"<>|]", "_");
    }

    private static Path uniqueTarget(Path dir, String filename) {
        Path candidate = dir.resolve(filename);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        int dot = filename.lastIndexOf('.');
        String stem = dot > 0 ? filename.substring(0, dot) : filename;
        String ext = dot > 0 ? filename.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            Path p = dir.resolve(stem + " (" + i + ")" + ext);
            if (!Files.exists(p)) {
                return p;
            }
        }
        return dir.resolve(stem + "-" + System.currentTimeMillis() + ext);
    }

    @Override
    public void close() {
        if (!running.getAndSet(false) && serverSocket == null) {
            return;
        }
        companionConnected = false;
        failPending("文件传输中心已关闭");
        Socket cs = this.clientSocket;
        this.clientSocket = null;
        if (cs != null) {
            try {
                cs.close();
            } catch (IOException ignored) {
            }
        }
        ServerSocket ss = this.serverSocket;
        this.serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
        int port = this.localPort;
        this.localPort = -1;
        if (port > 0) {
            try {
                hdc.rportRemoveFast(serial, REMOTE_NODE, "tcp:" + port, 3);
            } catch (RuntimeException ignored) {
            }
        }
    }
}
