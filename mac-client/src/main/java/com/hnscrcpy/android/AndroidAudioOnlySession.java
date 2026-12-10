package com.hnscrcpy.android;

import com.hnscrcpy.audio.AudioStreamProtocol;
import com.hnscrcpy.audio.JavaSoundPcmOutput;
import com.hnscrcpy.audio.PcmAudioOutput;
import com.hnscrcpy.control.CoordinateMapper;
import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.AdbLocator;
import com.hnscrcpy.device.LanScanner;
import com.hnscrcpy.session.SessionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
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
 * Android 纯声音流转会话（无视频流、零解码开销）：
 * 基于 scrcpy v3.1 {@code video=false audio=true audio_codec=raw control=true}，
 * 保留低延迟 48kHz 原声播放、控制通道媒体键（播放/暂停/上下曲/音量）与离开返回自动重连。
 */
public final class AndroidAudioOnlySession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AndroidAudioOnlySession.class);
    private static final long SILENCE_HOLD_NANOS = 900_000_000L;
    private static final int AUDIBLE_SAMPLE_THRESHOLD = 48;
    private static final int MAX_RECONNECT_ATTEMPTS = 4;
    private static final long MAX_RECONNECT_DELAY_MS = 5_000;
    private static final long SLOW_RETRY_MS = 5_000;

    private final String serial;
    private final AdbClient adb;
    private final Consumer<String> statusListener;
    private final Consumer<Boolean> playbackSignalListener;
    private final Consumer<String> endpointChangedListener;
    private final BooleanSupplier autoReconnectPolicy;
    private final ScrcpyController controller = new ScrcpyController(new CoordinateMapper(1080, 2400));
    private final ExecutorService controlExecutor;
    private final ScheduledExecutorService reconnectScheduler;

    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean reconnectPending = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempts = new AtomicInteger(0);
    private final long[] lastPortScanAtMs = new long[1];

    private volatile float gain;
    private volatile boolean muted;
    private volatile Process serverProcess;
    private volatile Socket audioSocket;
    private volatile int forwardedPort = -1;
    private volatile PcmAudioOutput activePlayer;

    public AndroidAudioOnlySession(String serial, AdbClient adb, float gain,
                                   Consumer<String> statusListener,
                                   Consumer<Boolean> playbackSignalListener,
                                   Consumer<String> endpointChangedListener,
                                   BooleanSupplier autoReconnectPolicy) {
        this.serial = serial;
        this.adb = adb;
        this.gain = Math.max(0.0f, Math.min(2.0f, gain));
        this.statusListener = statusListener != null ? statusListener : s -> { };
        this.playbackSignalListener = playbackSignalListener != null ? playbackSignalListener : b -> { };
        this.endpointChangedListener = endpointChangedListener != null ? endpointChangedListener : s -> { };
        this.autoReconnectPolicy = autoReconnectPolicy != null ? autoReconnectPolicy : () -> true;
        this.controlExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "android-audio-ctrl-" + serial);
            t.setDaemon(true);
            return t;
        });
        this.reconnectScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "android-audio-reconnect-" + serial);
            t.setDaemon(true);
            return t;
        });
    }

    public void startAsync() {
        Thread t = new Thread(() -> {
            try {
                statusListener.accept("正在连接 Android 纯音频通道…");
                connectPipeline();
            } catch (Exception e) {
                if (!closed.get()) {
                    log.warn("android audio-only start failed: {}", e.toString());
                    statusListener.accept("音频连接失败: " + e.getMessage());
                    scheduleReconnect(e);
                }
            }
        }, "android-audio-start-" + serial);
        t.setDaemon(true);
        t.start();
    }

    public void setGain(float gain) {
        this.gain = Math.max(0.0f, Math.min(2.0f, gain));
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
        statusListener.accept(muted ? "🔇 电脑端已静音（音频通道保持连接）" : "🔊 Android 纯音频流转中 (48kHz)");
    }

    public boolean isMuted() {
        return muted;
    }

    public void sendMediaPlayPause() {
        controlExecutor.execute(controller::keyMediaPlayPause);
    }

    public void sendMediaPrevious() {
        controlExecutor.execute(controller::keyMediaPrevious);
    }

    public void sendMediaNext() {
        controlExecutor.execute(controller::keyMediaNext);
    }

    public void sendVolumeUp() {
        controlExecutor.execute(controller::keyVolumeUp);
    }

    public void sendVolumeDown() {
        controlExecutor.execute(controller::keyVolumeDown);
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
            scid = 0x24681357;
        }
        int localPort = findFreePort();
        String remoteSocket = ScrcpyProtocol.localAbstractSocketName(scid);
        if (!adb.forward(serial, localPort, remoteSocket)) {
            throw new SessionException("ADB 端口转发建立失败");
        }
        this.forwardedPort = localPort;

        String cmd = ScrcpyProtocol.buildAudioOnlyServerLaunchCommand(scid);
        Process proc = adb.startShellProcess(serial, cmd);
        this.serverProcess = proc;
        startLogDrainer(proc);

        // video=false 时：第 1 个 socket 为 Audio（先发 1B dummy byte + 64B device meta + 4B audio codec id）
        Socket aSock = connectPrimaryWithRetry(localPort, proc);
        this.audioSocket = aSock;

        // 第 2 个 socket 为 Control（用于播放/暂停/上下曲/音量控制）
        Socket cSock = connectLocalSocket(localPort);
        controller.attachSocket(cSock);

        BufferedInputStream aBuf = new BufferedInputStream(aSock.getInputStream(), 32768);
        String devName = ScrcpyProtocol.readDeviceMetaName(aBuf);
        int codecId = ScrcpyProtocol.readAudioCodecId(aBuf);
        log.info("android audio-only connected: device='{}', audioCodec=0x{}",
                devName, Integer.toHexString(codecId));
        if (codecId == 0) {
            statusListener.accept("🔇 当前安卓设备不支持系统音频捕获（需 Android 11+）");
            return;
        }
        if (codecId != ScrcpyProtocol.CODEC_RAW_AUDIO) {
            throw new SessionException("不支持的音频编码格式: 0x" + Integer.toHexString(codecId));
        }

        Thread reader = new Thread(() -> runAudioLoop(aSock, aBuf), "android-audio-only-loop-" + serial);
        reader.setDaemon(true);
        reader.start();
    }

    private void runAudioLoop(Socket sock, BufferedInputStream aBuf) {
        try (DataInputStream dis = new DataInputStream(aBuf);
             PcmAudioOutput player = new JavaSoundPcmOutput()) {
            this.activePlayer = player;
            AudioStreamProtocol.AudioMeta meta = new AudioStreamProtocol.AudioMeta(
                    ScrcpyProtocol.AUDIO_SAMPLE_RATE,
                    ScrcpyProtocol.AUDIO_CHANNELS,
                    ScrcpyProtocol.AUDIO_SAMPLE_BITS);
            player.open(meta);
            reconnectAttempts.set(0);
            statusListener.accept(muted
                    ? "🔇 电脑端已静音（音频通道保持连接）"
                    : "🔊 Android 纯音频流转中 (48kHz · 零视频开销)");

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
                if (!muted) {
                    AudioStreamProtocol.applyGainS16LE(pcm, pcm.length, gain);
                    player.write(pcm, pcm.length);
                }
            }
        } catch (Exception e) {
            if (!closed.get()) {
                log.info("android audio-only stream disconnected: {}", e.toString());
                scheduleReconnect(e);
            }
            return;
        } finally {
            this.activePlayer = null;
        }
        if (!closed.get()) {
            scheduleReconnect(new IOException("音频流结束"));
        }
    }

    private void scheduleReconnect(Throwable cause) {
        if (closed.get() || !autoReconnectPolicy.getAsBoolean()) {
            if (!closed.get()) {
                statusListener.accept("音频连接已中断（自动重连已关闭）");
            }
            return;
        }
        if (!reconnectPending.compareAndSet(false, true)) {
            return;
        }
        int attempt = reconnectAttempts.incrementAndGet();
        long delay = attempt <= MAX_RECONNECT_ATTEMPTS
                ? Math.min(1000L << (attempt - 1), MAX_RECONNECT_DELAY_MS)
                : SLOW_RETRY_MS;
        statusListener.accept("音频中断，" + (delay / 1000) + "s 后自动重连…");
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
        if (closed.get() || !autoReconnectPolicy.getAsBoolean()) {
            return;
        }
        try {
            if (serial != null && serial.contains(":")) {
                var resolved = LanScanner.tryReconnectAndroidWireless(
                        serial, adb, lastPortScanAtMs, statusListener);
                if (resolved.isEmpty()) {
                    statusListener.accept("🌙 设备暂离局域网，回来连上 Wi‑Fi 后自动恢复声音…");
                    throw new SessionException("无线设备暂离局域网");
                }
                String activeAddr = resolved.get();
                if (!activeAddr.equals(serial)) {
                    endpointChangedListener.accept(activeAddr);
                    return;
                }
            }
            connectPipeline();
        } catch (Exception e) {
            if (!closed.get()) {
                scheduleReconnect(e);
            }
        }
    }

    private Socket connectPrimaryWithRetry(int localPort, Process proc) throws IOException {
        long deadline = System.currentTimeMillis() + 9_000;
        IOException lastErr = null;
        while (!closed.get() && System.currentTimeMillis() < deadline) {
            if (!proc.isAlive()) {
                throw new SessionException("Android 端音频服务启动后提前退出");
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
                throw new IOException("连接中断", ie);
            }
        }
        throw new SessionException("等待 Android 音频服务超时" + (lastErr != null ? ": " + lastErr.getMessage() : ""));
    }

    private static Socket connectLocalSocket(int port) throws IOException {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
        return s;
    }

    private static int findFreePort() throws IOException {
        try (ServerSocket ss = new ServerSocket(0)) {
            ss.setReuseAddress(true);
            return ss.getLocalPort();
        }
    }

    private void startLogDrainer(Process proc) {
        Thread t = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    log.debug("[scrcpy-audio-only] {}", line);
                }
            } catch (IOException ignored) {
            }
        }, "scrcpy-audio-log-" + serial);
        t.setDaemon(true);
        t.start();
    }

    private void cleanupPipeline() {
        controller.detachSocket();
        Socket a = this.audioSocket;
        this.audioSocket = null;
        if (a != null) {
            try {
                a.close();
            } catch (IOException ignored) {
            }
        }
        PcmAudioOutput p = this.activePlayer;
        this.activePlayer = null;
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

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        reconnectScheduler.shutdownNow();
        controlExecutor.shutdownNow();
        cleanupPipeline();
    }
}
