package com.hnscrcpy.android;

import com.hnscrcpy.audio.AudioStreamProtocol;
import com.hnscrcpy.audio.JavaSoundPcmOutput;
import com.hnscrcpy.audio.PcmAudioOutput;
import com.hnscrcpy.control.CoordinateMapper;
import com.hnscrcpy.control.RemoteController;
import com.hnscrcpy.control.TextInputTarget;
import com.hnscrcpy.decode.DecoderPump;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.AdbLocator;
import com.hnscrcpy.device.LanScanner;
import com.hnscrcpy.diag.DiagnosticEvent.Type;
import com.hnscrcpy.diag.DiagnosticRegistry;
import com.hnscrcpy.render.FrameRenderer;
import com.hnscrcpy.render.RenderScheduler;
import com.hnscrcpy.session.RemoteMirrorSession;
import com.hnscrcpy.session.SessionException;
import com.hnscrcpy.stream.VideoConfig;
import javafx.scene.image.ImageView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Android 投屏与音频会话：基于内置 adb + scrcpy-server v3.1。
 * 复用现有 FFmpeg H264Decoder / DecoderPump / RenderScheduler 管线 + CoreAudio PCM 播放，
 * 完整支持无线投屏、离开返回自动重连、原声同步（Android 11+）、macOS 媒体键播控与真息屏操控。
 */
public final class AndroidMirrorSession implements RemoteMirrorSession {

    private static final Logger log = LoggerFactory.getLogger(AndroidMirrorSession.class);
    private static final int[] FALLBACK_SCREEN = {1080, 2400};
    private static final int HINT_QUANTUM = 8;
    private static final int MAX_RECONNECT_ATTEMPTS = 4;
    private static final long MAX_RECONNECT_DELAY_MS = 5_000;
    private static final long SLOW_RETRY_MS = 5_000;
    private static final long SILENCE_HOLD_NANOS = 900_000_000L;
    private static final int AUDIBLE_SAMPLE_THRESHOLD = 48;

    private final String serial;
    private final AdbClient adb;
    private final VideoConfig config;
    private final String virtualAppPackage;
    private final String virtualDisplaySpec;
    private final Consumer<String> statusListener;
    private final FrameRenderer renderer;
    private final CoordinateMapper mapper;
    private final ScrcpyController controller;
    private final ExecutorService controlExecutor;
    private final DecoderPump pump;
    private final RenderScheduler renderScheduler;
    private final ScheduledExecutorService reconnectScheduler;

    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean reconnectPending = new AtomicBoolean(false);
    private final AtomicBoolean controlBlockedNotified = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempts = new AtomicInteger(0);
    private final long[] lastPortScanAtMs = new long[1];

    private volatile boolean started;
    private volatile boolean audioRequested;
    private volatile boolean audioPlaying;
    private volatile boolean audioOutputMuted;
    private volatile boolean displayPowerOff;
    private volatile float audioGain = 1.0f;
    private volatile int[] currentHint;

    private volatile Process serverProcess;
    private volatile Socket videoSocket;
    private volatile Socket audioSocket;
    private volatile int forwardedPort = -1;
    private volatile PcmAudioOutput activeAudioPlayer;

    private volatile Runnable reconnectedListener = () -> { };
    private volatile Consumer<String> endpointChangedListener = s -> { };
    private volatile BooleanSupplier autoReconnectPolicy = () -> true;
    private volatile Consumer<String> audioStatusListener = s -> { };
    private volatile Consumer<Boolean> audioStateListener = b -> { };
    private volatile Consumer<Boolean> playbackSignalListener = b -> { };
    private volatile Consumer<String> remoteClipboardListener = s -> { };
    private volatile Consumer<String> controlBlockedListener = s -> { };
    private volatile java.util.function.BiConsumer<byte[], Integer> pcmAudioTap = (b, l) -> { };

    public AndroidMirrorSession(String serial, AdbClient adb, VideoConfig config,
                                boolean audioEnabled, float audioGain,
                                Consumer<String> statusListener, FrameRenderer renderer) {
        this(serial, adb, config, audioEnabled, audioGain, statusListener, renderer, null, null);
    }

    public AndroidMirrorSession(String serial, AdbClient adb, VideoConfig config,
                                boolean audioEnabled, float audioGain,
                                Consumer<String> statusListener, FrameRenderer renderer,
                                String virtualAppPackage, String virtualDisplaySpec) {
        this.serial = serial;
        this.adb = adb;
        this.config = config;
        this.virtualAppPackage = virtualAppPackage;
        this.virtualDisplaySpec = virtualDisplaySpec;
        this.audioRequested = audioEnabled;
        this.audioOutputMuted = !audioEnabled;
        this.audioGain = Math.max(0.0f, Math.min(2.0f, audioGain));
        this.statusListener = statusListener != null ? statusListener : s -> { };
        this.renderer = renderer;

        int[] screen = virtualAppPackage != null
                ? new int[]{1080, 2160}
                : adb.screenSize(serial).orElse(FALLBACK_SCREEN);
        this.mapper = new CoordinateMapper(screen[0], screen[1]);
        this.controller = new ScrcpyController(mapper);
        this.controller.setRemoteClipboardListener(text -> {
            copyAndroidClipboardToMac(text);
            remoteClipboardListener.accept(text);
        });

        this.controlExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "android-control-" + serial);
            t.setDaemon(true);
            return t;
        });
        this.pump = new DecoderPump(serial);
        this.renderScheduler = new RenderScheduler(pump, renderer);
        this.reconnectScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "android-reconnect-" + serial);
            t.setDaemon(true);
            return t;
        });

        DiagnosticRegistry.record(serial, Type.SESSION_STARTED, "Android scrcpy v" + ScrcpyProtocol.SERVER_VERSION);

        renderScheduler.setStatsListener(fps -> status("FPS " + fps
                + " | 解码 " + pump.decodedCount() + " | 丢帧 " + pump.droppedCount()));
        renderScheduler.setFrameHook(() -> {
            var f = pump.latestFrame();
            if (f != null) {
                mapper.setHorizontal(f.width() > f.height());
            }
        });
        renderer.getView().layoutBoundsProperty().addListener((obs, o, b) -> {
            int[] hint = renderer.desiredOutputSize();
            if (hint == null) {
                return;
            }
            int w = hint[0] / HINT_QUANTUM * HINT_QUANTUM;
            int h = hint[1] / HINT_QUANTUM * HINT_QUANTUM;
            int[] cur = currentHint;
            if (cur != null && Math.abs(cur[0] - w) < HINT_QUANTUM
                    && Math.abs(cur[1] - h) < HINT_QUANTUM) {
                return;
            }
            currentHint = new int[]{w, h};
            pump.setOutputSizeHint(currentHint);
        });
    }

    @Override
    public void start() {
        if (closed.get() || started) {
            return;
        }
        started = true;
        status("正在连接 Android 设备…");
        pump.start();
        try {
            connectPipeline();
        } catch (Exception e) {
            if (!closed.get()) {
                status("Android 连接失败: " + e.getMessage());
            }
            cleanupPipeline();
            pump.close();
            if (closed.get()) {
                return;
            }
            throw e instanceof SessionException se ? se : new SessionException(e.getMessage(), e);
        }
        if (closed.get()) {
            cleanupPipeline();
            pump.close();
            return;
        }
        renderScheduler.start();
        status("投屏中 (Android)");
        log.info("android mirror session started for {}", serial);
    }

    private void connectPipeline() throws IOException {
        cleanupPipeline();
        if (closed.get()) {
            return;
        }
        Path serverJar = AdbLocator.locateScrcpyServer();
        AdbClient.AdbResult pushRes = adb.push(serial, serverJar, ScrcpyProtocol.REMOTE_SERVER_PATH, 30);
        if (!pushRes.ok()) {
            throw new SessionException("推送 scrcpy-server 失败: " + pushRes.message());
        }

        int scid = (int) (System.nanoTime() & 0x7FFFFFFF);
        if (scid == 0) {
            scid = 0x12345678;
        }
        int localPort = findFreePort();
        String remoteSocket = ScrcpyProtocol.localAbstractSocketName(scid);
        if (!adb.forward(serial, localPort, remoteSocket)) {
            throw new SessionException("ADB 端口转发建立失败");
        }
        this.forwardedPort = localPort;

        // 默认始终向 Android 11+ 请求音频通道（便于在工具栏随时无闪烁开关听声），Android <11 服务端会自动优雅禁用音频
        int bitRateBps = Math.max(2, Math.min(config.bitRateMbps(), 40)) * 1_000_000;
        String launchCmd = virtualAppPackage != null
                ? ScrcpyProtocol.buildVirtualDisplayLaunchCommand(
                        scid, bitRateBps, config.fps(), true, virtualDisplaySpec)
                : ScrcpyProtocol.buildServerLaunchCommand(scid, bitRateBps, config.fps(), true);
        Process proc = adb.startShellProcess(serial, launchCmd);
        this.serverProcess = proc;
        startServerLogDrainer(proc);

        // 1. Video socket（等待服务端绑定并写出 dummy byte）
        Socket vSock = connectVideoWithRetry(localPort, proc);
        this.videoSocket = vSock;

        // 2. Audio socket（当 audio=true 时紧随 video 之后连接）
        Socket aSock = connectLocalSocket(localPort);
        this.audioSocket = aSock;

        // 3. Control socket
        Socket cSock = connectLocalSocket(localPort);

        // 读取 Video 元数据（64B 设备名 + 12B codec/width/height）
        BufferedInputStream vBuf = new BufferedInputStream(vSock.getInputStream(), 65536);
        String deviceName = ScrcpyProtocol.readDeviceMetaName(vBuf);
        ScrcpyProtocol.VideoCodecMeta vMeta = ScrcpyProtocol.readVideoCodecMeta(vBuf);
        log.info("scrcpy connected: device='{}', codec=0x{}, {}x{}, virtualApp={}",
                deviceName, Integer.toHexString(vMeta.codecId()), vMeta.width(), vMeta.height(), virtualAppPackage);
        if (vMeta.width() > 0 && vMeta.height() > 0) {
            mapper.updateDimensions(vMeta.width(), vMeta.height());
        }

        // 绑定控制通道
        controller.attachSocket(cSock);
        if (virtualAppPackage != null) {
            controller.startApp("+" + virtualAppPackage);
        } else if (displayPowerOff) {
            controller.setDisplayPower(false);
        }
        checkInputInjectionPermissionAsync();

        // 启动视频读取线程
        Thread videoThread = new Thread(() -> runVideoLoop(vSock, vBuf), "scrcpy-video-" + serial);
        videoThread.setDaemon(true);
        videoThread.start();

        // 启动音频读取线程
        Thread audioThread = new Thread(() -> runAudioLoop(aSock), "scrcpy-audio-" + serial);
        audioThread.setDaemon(true);
        audioThread.start();
    }

    private Socket connectVideoWithRetry(int localPort, Process proc) throws IOException {
        long deadline = System.currentTimeMillis() + 9_000;
        IOException lastErr = null;
        while (!closed.get() && System.currentTimeMillis() < deadline) {
            if (!proc.isAlive()) {
                throw new SessionException("Android 端 scrcpy-server 启动后提前退出");
            }
            Socket s = null;
            try {
                s = connectLocalSocket(localPort);
                s.setSoTimeout(1500);
                int dummy = s.getInputStream().read();
                if (dummy >= 0) {
                    s.setSoTimeout(0);
                    return s;
                }
                s.close();
            } catch (IOException e) {
                lastErr = e;
                if (s != null) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                }
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IOException("连接被中断", ie);
            }
        }
        throw new SessionException("等待 Android 投屏服务就绪超时"
                + (lastErr != null ? ": " + lastErr.getMessage() : ""));
    }

    private static Socket connectLocalSocket(int port) throws IOException {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
        return s;
    }

    private void runVideoLoop(Socket sock, BufferedInputStream vBuf) {
        try (DataInputStream dis = new DataInputStream(vBuf)) {
            pump.onStreamReady();
            while (!closed.get() && !sock.isClosed()) {
                ScrcpyProtocol.MediaPacket pkt = ScrcpyProtocol.readMediaPacket(dis);
                if (pkt == null) {
                    break;
                }
                if (pkt.payload().length > 0) {
                    pump.onH264Frame(pkt.payload());
                }
            }
        } catch (Exception e) {
            if (!closed.get()) {
                log.warn("android video stream disconnected: {}", e.toString());
                scheduleReconnect(e);
            }
            return;
        }
        if (!closed.get()) {
            log.info("android video stream ended");
            scheduleReconnect(new IOException("视频流结束"));
        }
    }

    private void runAudioLoop(Socket sock) {
        try (BufferedInputStream aBuf = new BufferedInputStream(sock.getInputStream(), 32768);
             DataInputStream dis = new DataInputStream(aBuf)) {
            int codecId = ScrcpyProtocol.readAudioCodecId(dis);
            if (codecId == 0) {
                log.info("android device disabled audio capture (likely Android < 11)");
                audioPlaying = false;
                notifyAudioState(false);
                notifyAudioStatus("🔇 当前安卓版本不支持系统声音同步（需 Android 11+）");
                return;
            }
            if (codecId != ScrcpyProtocol.CODEC_RAW_AUDIO) {
                log.warn("unexpected scrcpy audio codec id: 0x{}", Integer.toHexString(codecId));
                audioPlaying = false;
                notifyAudioState(false);
                notifyAudioStatus("🔇 安卓音频格式不支持");
                return;
            }

            AudioStreamProtocol.AudioMeta meta = new AudioStreamProtocol.AudioMeta(
                    ScrcpyProtocol.AUDIO_SAMPLE_RATE,
                    ScrcpyProtocol.AUDIO_CHANNELS,
                    ScrcpyProtocol.AUDIO_SAMPLE_BITS);
            PcmAudioOutput player = new JavaSoundPcmOutput();
            this.activeAudioPlayer = player;
            player.open(meta);
            audioPlaying = !audioOutputMuted;
            notifyAudioState(audioPlaying);
            notifyAudioStatus(audioOutputMuted
                    ? "🔇 声音同步已静音 (按 ⌘M 开启)"
                    : "🔊 Android 声音同步中 (48kHz)");

            boolean lastAudible = false;
            long silentSinceNanos = 0L;

            while (!closed.get() && !sock.isClosed()) {
                ScrcpyProtocol.MediaPacket pkt = ScrcpyProtocol.readMediaPacket(dis);
                if (pkt == null) {
                    break;
                }
                if (pkt.isConfig() || pkt.payload().length == 0) {
                    continue;
                }
                byte[] pcm = pkt.payload();
                boolean hasSignal = AudioStreamProtocol.hasAudibleSignalS16LE(
                        pcm, pcm.length, AUDIBLE_SAMPLE_THRESHOLD);
                if (hasSignal) {
                    silentSinceNanos = 0L;
                    if (!lastAudible) {
                        lastAudible = true;
                        playbackSignalListener.accept(true);
                    }
                } else if (lastAudible) {
                    long now = System.nanoTime();
                    if (silentSinceNanos == 0L) {
                        silentSinceNanos = now;
                    } else if (now - silentSinceNanos >= SILENCE_HOLD_NANOS) {
                        lastAudible = false;
                        silentSinceNanos = 0L;
                        playbackSignalListener.accept(false);
                    }
                }
                if (!audioOutputMuted) {
                    AudioStreamProtocol.applyGainS16LE(pcm, pcm.length, audioGain);
                    player.write(pcm, pcm.length);
                }
                try {
                    pcmAudioTap.accept(pcm, pcm.length);
                } catch (RuntimeException ignored) {
                }
            }
        } catch (Exception e) {
            if (!closed.get()) {
                log.debug("android audio stream ended: {}", e.toString());
            }
        } finally {
            audioPlaying = false;
            notifyAudioState(false);
            PcmAudioOutput p = this.activeAudioPlayer;
            this.activeAudioPlayer = null;
            if (p != null) {
                try {
                    p.close();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void scheduleReconnect(Throwable cause) {
        if (closed.get()) {
            return;
        }
        if (!autoReconnectPolicy.getAsBoolean()) {
            status("连接已中断（自动重连已关闭）");
            return;
        }
        if (!reconnectPending.compareAndSet(false, true)) {
            return;
        }
        int attempt = reconnectAttempts.incrementAndGet();
        long delay = attempt <= MAX_RECONNECT_ATTEMPTS
                ? Math.min(1000L << (attempt - 1), MAX_RECONNECT_DELAY_MS)
                : SLOW_RETRY_MS;
        status("连接中断，" + (delay / 1000) + "s 后重连（第 " + attempt + " 次）…");
        if (attempt == 1) {
            DiagnosticRegistry.record(serial, Type.STREAM_ERROR, cause.toString());
            DiagnosticRegistry.record(serial, Type.RECONNECT_SCHEDULED,
                    "Android 第 " + attempt + " 次重连，" + delay + "ms 后");
        }
        try {
            reconnectScheduler.schedule(() -> {
                reconnectPending.set(false);
                reconnect();
            }, delay, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            reconnectPending.set(false);
        }
    }

    private void reconnect() {
        if (closed.get()) {
            return;
        }
        if (!autoReconnectPolicy.getAsBoolean()) {
            status("连接已中断（自动重连已关闭）");
            return;
        }
        try {
            if (serial != null && serial.contains(":")) {
                var resolved = LanScanner.tryReconnectAndroidWireless(
                        serial, adb, lastPortScanAtMs, this::status);
                if (resolved.isEmpty()) {
                    status("🌙 Android 设备暂离局域网，回来连上 Wi‑Fi 后将自动恢复…");
                    throw new SessionException("无线设备暂离局域网 (" + serial + ")");
                }
                String activeAddr = resolved.get();
                if (!activeAddr.equals(serial)) {
                    log.info("android wireless port changed {} -> {}, migrating session", serial, activeAddr);
                    status("🔄 已发现手机新无线端口 " + activeAddr + "，正在无缝切换…");
                    endpointChangedListener.accept(activeAddr);
                    return;
                }
            }
            cleanupPipeline();
            Thread.sleep(600);
            if (closed.get()) {
                return;
            }
            pump.restart();
            connectPipeline();
            if (closed.get()) {
                cleanupPipeline();
                return;
            }
            reconnectAttempts.set(0);
            status("投屏中 (Android)");
            DiagnosticRegistry.record(serial, Type.RECONNECTED, null);
            try {
                reconnectedListener.run();
            } catch (RuntimeException ignored) {
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (!closed.get()) {
                log.debug("android reconnect attempt failed: {}", e.toString());
                scheduleReconnect(e);
            }
        }
    }

    private void startServerLogDrainer(Process proc) {
        Thread t = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.contains("ERROR:") || line.contains("Exception")) {
                        log.warn("[scrcpy-server] {}", line);
                    } else {
                        log.debug("[scrcpy-server] {}", line);
                    }
                    if (line.contains("INJECT_EVENTS")
                            || (line.contains("SecurityException") && line.contains("Injecting input"))) {
                        notifyControlBlocked(
                                "手机拦截了触控注入：小米/红米手机请在「开发者选项」开启「USB 调试（安全设置）」");
                    }
                }
            } catch (IOException ignored) {
            }
        }, "scrcpy-log-" + serial);
        t.setDaemon(true);
        t.start();
    }

    private void checkInputInjectionPermissionAsync() {
        Thread t = new Thread(() -> {
            try {
                String out = adb.shell(serial,
                        "echo $(getprop ro.product.brand)|$(getprop persist.security.adbinput)", 4);
                String[] parts = out.trim().split("\\|", -1);
                String brand = parts.length > 0 ? parts[0].trim().toLowerCase() : "";
                String adbInput = parts.length > 1 ? parts[1].trim() : "";
                if ((brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco"))
                        && !"1".equals(adbInput)) {
                    log.warn("Xiaomi/Redmi device {} has persist.security.adbinput='{}' (USB debugging security settings OFF)",
                            serial, adbInput);
                    notifyControlBlocked(
                            "检测到小米/红米未开启「USB 调试（安全设置）」，画面可见但触控会被系统拦截");
                }
            } catch (Exception ignored) {
            }
        }, "adb-perm-check-" + serial);
        t.setDaemon(true);
        t.start();
    }

    private void notifyControlBlocked(String reason) {
        if (closed.get() || !controlBlockedNotified.compareAndSet(false, true)) {
            return;
        }
        try {
            controlBlockedListener.accept(reason);
        } catch (RuntimeException ignored) {
        }
    }

    private void copyAndroidClipboardToMac(String text) {
        if (text == null || text.isEmpty() || closed.get()) {
            return;
        }
        javafx.application.Platform.runLater(() -> {
            try {
                var cb = javafx.scene.input.Clipboard.getSystemClipboard();
                if (cb != null && !text.equals(cb.getString())) {
                    var content = new javafx.scene.input.ClipboardContent();
                    content.putString(text);
                    cb.setContent(content);
                }
            } catch (Exception ignored) {
            }
        });
    }

    private static int findFreePort() throws IOException {
        try (ServerSocket ss = new ServerSocket(0)) {
            ss.setReuseAddress(true);
            return ss.getLocalPort();
        }
    }

    private void cleanupPipeline() {
        controller.detachSocket();
        closeQuietly(videoSocket);
        videoSocket = null;
        closeQuietly(audioSocket);
        audioSocket = null;
        PcmAudioOutput p = this.activeAudioPlayer;
        this.activeAudioPlayer = null;
        if (p != null) {
            try {
                p.close();
            } catch (RuntimeException ignored) {
            }
        }
        Process proc = this.serverProcess;
        this.serverProcess = null;
        if (proc != null) {
            proc.destroyForcibly();
        }
        int port = this.forwardedPort;
        this.forwardedPort = -1;
        if (port > 0) {
            try {
                adb.forwardRemove(serial, port);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void status(String msg) {
        if (javafx.application.Platform.isFxApplicationThread()) {
            statusListener.accept(msg);
        } else {
            javafx.application.Platform.runLater(() -> statusListener.accept(msg));
        }
    }

    private void notifyAudioStatus(String msg) {
        audioStatusListener.accept(msg);
    }

    private void notifyAudioState(boolean active) {
        audioStateListener.accept(active);
    }

    // ---- RemoteMirrorSession 接口实现 ----

    @Override
    public ImageView getView() {
        return renderer.getView();
    }

    @Override
    public RemoteController controller() {
        return controller;
    }

    @Override
    public TextInputTarget textInput() {
        return controller;
    }

    @Override
    public CoordinateMapper mapper() {
        return mapper;
    }

    @Override
    public void noteInputActivity() {
        // scrcpy 原生流保活稳定，无需额外看门狗触发
    }

    @Override
    public ExecutorService controlExecutor() {
        return controlExecutor;
    }

    @Override
    public Path saveScreenshot() throws IOException {
        var f = pump.latestFrame();
        if (f == null) {
            throw new SessionException("尚无画面可截图");
        }
        Path dir = Path.of(System.getProperty("user.home"), "Pictures", "UniLink");
        java.nio.file.Files.createDirectories(dir);
        String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
        Path out = dir.resolve("screenshot-" + ts + ".png");
        var img = new java.awt.image.BufferedImage(f.width(), f.height(),
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        int[] px = new int[f.width() * f.height()];
        f.pixels().get(px);
        img.setRGB(0, 0, f.width(), f.height(), px, 0, f.width());
        javax.imageio.ImageIO.write(img, "png", out.toFile());
        log.info("android screenshot saved: {}", out);
        return out;
    }

    @Override
    public void setReconnectedListener(Runnable listener) {
        this.reconnectedListener = listener != null ? listener : () -> { };
    }

    @Override
    public void setEndpointChangedListener(Consumer<String> listener) {
        this.endpointChangedListener = listener != null ? listener : s -> { };
    }

    @Override
    public void setAutoReconnectPolicy(BooleanSupplier policy) {
        this.autoReconnectPolicy = policy != null ? policy : () -> true;
    }

    @Override
    public boolean handlesAudioInternally() {
        return true;
    }

    @Override
    public boolean isAudioActive() {
        return audioPlaying && !audioOutputMuted;
    }

    @Override
    public void setAudioEnabled(boolean enabled) {
        this.audioRequested = enabled;
        this.audioOutputMuted = !enabled;
        this.audioPlaying = enabled && activeAudioPlayer != null;
        notifyAudioState(isAudioActive());
        notifyAudioStatus(enabled
                ? (activeAudioPlayer != null ? "🔊 Android 声音同步中 (48kHz)" : "🔊 正在等待 Android 音频…")
                : "🔇 声音同步已静音 (按 ⌘M 开启)");
    }

    @Override
    public void setAudioStatusListener(Consumer<String> listener) {
        this.audioStatusListener = listener != null ? listener : s -> { };
    }

    @Override
    public void setAudioStateListener(Consumer<Boolean> listener) {
        this.audioStateListener = listener != null ? listener : b -> { };
    }

    @Override
    public void setPlaybackSignalListener(Consumer<Boolean> listener) {
        this.playbackSignalListener = listener != null ? listener : b -> { };
    }

    public void setRemoteClipboardListener(Consumer<String> listener) {
        this.remoteClipboardListener = listener != null ? listener : s -> { };
    }

    public void setControlBlockedListener(Consumer<String> listener) {
        this.controlBlockedListener = listener != null ? listener : s -> { };
    }

    /** 静默将 Mac 剪贴板文本推送到该 Android 设备的剪贴板。 */
    public void pushClipboardSilent(String text) {
        if (!closed.get() && text != null && !text.isEmpty()) {
            controlExecutor.execute(() -> controller.setClipboardSilent(text));
        }
    }

    @Override
    public boolean supportsDisplayPower() {
        return true;
    }

    @Override
    public boolean isDisplayPowerOff() {
        return displayPowerOff;
    }

    @Override
    public void setDisplayPowerOff(boolean off) {
        this.displayPowerOff = off;
        controlExecutor.execute(() -> controller.setDisplayPower(!off));
    }

    @Override
    public com.hnscrcpy.decode.VideoFrame latestFrame() {
        return pump.latestFrame();
    }

    @Override
    public byte[] latestH264ParamSets() {
        return pump.latestParamSets();
    }

    @Override
    public void setH264Tap(Consumer<byte[]> tap) {
        pump.setH264Tap(tap);
    }

    @Override
    public void setPcmAudioTap(java.util.function.BiConsumer<byte[], Integer> tap) {
        this.pcmAudioTap = tap != null ? tap : (b, l) -> { };
    }

    @Override
    public void requestKeyFrame() {
        controlExecutor.execute(controller::resetVideo);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        DiagnosticRegistry.record(serial, Type.SESSION_CLOSED, null);
        // 退出时自动点亮物理屏幕，防止手机一直黑屏
        if (displayPowerOff) {
            try {
                controller.setDisplayPower(true);
            } catch (RuntimeException ignored) {
            }
        }
        renderScheduler.stop();
        reconnectScheduler.shutdownNow();
        pump.stop();
        controlExecutor.shutdownNow();
        cleanupPipeline();
        try {
            pump.close();
        } catch (RuntimeException ignored) {
        }
        status("已断开");
        log.info("android mirror session closed: {}", serial);
    }
}
