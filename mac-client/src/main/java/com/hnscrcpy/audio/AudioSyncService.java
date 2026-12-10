package com.hnscrcpy.audio;

import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.util.AppConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Mac 端鸿蒙系统内录音频同步服务。
 *
 * <p>完整闭环：
 * <ol>
 *   <li>检测（并在配置了签名 .hap 时自动安装）手机端内录组件</li>
 *   <li>建立 {@code hdc -t <sn> rport tcp:19960 tcp:<localPort>} 反向隧道</li>
 *   <li>通过 {@code aa start -a EntryAbility -b <bundle> --ps unilinkAction startAudio --pi audioPort 19960} 拉起 UniLink 伴侣内录引擎
 *       （用户在投屏画面点击「允许」后手机自动将媒体音量置 0 静音，同时内录满音量数字流发往电脑）</li>
 *   <li>接收 ULKA v1 20B 握手头 + 带类型标签的 S16LE PCM 帧，低延迟实时播放，含积压自动追帧防音画脱节</li>
 *   <li>关闭时调用 {@code --ps unilinkAction restoreVolume --pi volumeLevel <n>} 自动恢复手机原音量并无残留退出后台任务</li>
 * </ol>
 */
public final class AudioSyncService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AudioSyncService.class);
    private static final String PHONE_REMOTE_NODE = "tcp:" + AudioStreamProtocol.PHONE_AUDIO_PORT;
    /** TCP 接收缓冲若积压超过 ~220ms 音频数据，主动丢弃陈旧帧追平实时画面。 */
    private static final int MAX_SOCKET_BACKLOG_MS = 220;
    /** 连续数字静音超过 900ms 才判定手机播放器进入暂停，避免乐句间隙抖动。 */
    private static final long SILENCE_HOLD_NANOS = 900_000_000L;
    private static final int AUDIBLE_SAMPLE_THRESHOLD = 48;

    private final String serial;
    private final HdcClient hdc;
    private final AppConfig config;
    private final Supplier<PcmAudioOutput> outputFactory;
    private final Consumer<String> statusListener;
    private final Consumer<Boolean> activeStateListener;
    private volatile Consumer<Boolean> playbackSignalListener = b -> { };

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean streaming = new AtomicBoolean(false);
    private final Object cleanupStateLock = new Object();
    private volatile ServerSocket serverSocket;
    private volatile Socket clientSocket;
    private volatile PcmAudioOutput activePlayer;
    private volatile Thread workerThread;
    private volatile String activeBundleName;
    private volatile int localPort = -1;
    private volatile float gain = 1.0f;
    private volatile java.util.function.BiConsumer<byte[], Integer> pcmAudioTap = (b, l) -> { };

    public AudioSyncService(String serial, HdcClient hdc, AppConfig config,
                            Consumer<String> statusListener,
                            Consumer<Boolean> activeStateListener) {
        this(serial, hdc, config, JavaSoundPcmOutput::new, statusListener, activeStateListener);
    }

    public AudioSyncService(String serial, HdcClient hdc, AppConfig config,
                            Supplier<PcmAudioOutput> outputFactory,
                            Consumer<String> statusListener,
                            Consumer<Boolean> activeStateListener) {
        this.serial = serial;
        this.hdc = hdc;
        this.config = config;
        this.outputFactory = outputFactory;
        this.statusListener = statusListener != null ? statusListener : s -> { };
        this.activeStateListener = activeStateListener != null ? activeStateListener : b -> { };
        this.gain = config.macAudioGainPercent() / 100.0f;
    }

    public boolean isRunning() {
        return running.get();
    }

    public boolean isStreaming() {
        return streaming.get();
    }

    public void setGain(float gain) {
        this.gain = Math.max(0.0f, Math.min(2.0f, gain));
    }

    public void setPcmAudioTap(java.util.function.BiConsumer<byte[], Integer> tap) {
        this.pcmAudioTap = tap != null ? tap : (b, l) -> { };
    }

    /** 监听内录 PCM 实际出声/静音状态变化（用于同步 macOS 控制中心播放/暂停图标与媒体焦点）。 */
    public void setPlaybackSignalListener(Consumer<Boolean> listener) {
        this.playbackSignalListener = listener != null ? listener : b -> { };
    }

    /** 异步启动音频同步；若已在运行则忽略。 */
    public synchronized void startAsync() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        notifyActive(true);
        Thread t = new Thread(this::runLifecycle, "audio-sync-" + serial);
        t.setDaemon(true);
        this.workerThread = t;
        t.start();
    }

    /** 无线重连成功后重新补建 rport 19960 隧道（手机侧 C++ 引擎自动重连，隧道通了即可无感恢复声音）。 */
    public void rebindTunnelIfNeeded() {
        int port;
        synchronized (cleanupStateLock) {
            port = this.localPort;
        }
        if (!running.get() || streaming.get() || port <= 0) {
            return;
        }
        Thread rebind = new Thread(() -> {
            if (!running.get() || streaming.get()) {
                return;
            }
            boolean ok = hdc.rport(serial, PHONE_REMOTE_NODE, "tcp:" + port);
            log.info("rebound audio rport {} -> tcp:{} after wireless reconnect: ok={}",
                    AudioStreamProtocol.PHONE_AUDIO_PORT, port, ok);
        }, "audio-rebind-" + serial);
        rebind.setDaemon(true);
        rebind.start();
    }

    private void runLifecycle() {
        try {
            Optional<String> bundleOpt = ensureAudioBundleReady();
            if (bundleOpt.isEmpty() || !running.get()) {
                running.set(false);
                notifyActive(false);
                return;
            }
            String bundle = bundleOpt.get();
            synchronized (cleanupStateLock) {
                this.activeBundleName = bundle;
            }

            ServerSocket ss = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
            ss.setSoTimeout(1000);
            this.serverSocket = ss;
            synchronized (cleanupStateLock) {
                this.localPort = ss.getLocalPort();
            }

            // 清理可能残留的旧反向转发再注册新规则
            hdc.rportRemove(serial, PHONE_REMOTE_NODE, null);
            String localNode = "tcp:" + localPort;
            if (!hdc.rport(serial, PHONE_REMOTE_NODE, localNode)) {
                notifyStatus("音频端口转发 (rport " + AudioStreamProtocol.PHONE_AUDIO_PORT + ") 建立失败");
                stopInternal(false);
                return;
            }

            notifyStatus("正在拉起 UniLink 伴侣传声服务，请在投屏画面点击「允许」授权…");
            String startOut = hdc.shell(serial,
                    "aa start -a EntryAbility -b " + bundle
                            + " --ps unilinkAction startAudio --pi audioPort "
                            + AudioStreamProtocol.PHONE_AUDIO_PORT, 12);
            log.info("aa start audio capture ({}): {}", bundle, startOut);
            if (startOut.toLowerCase().contains("error:") || startOut.contains("failed to start")) {
                notifyStatus("拉起手机音频组件失败: " + startOut);
                stopInternal(false);
                return;
            }

            acceptAndPlayLoop(ss);
        } catch (Exception e) {
            if (running.get()) {
                log.warn("audio sync lifecycle failed: {}", e.toString());
                notifyStatus("音频同步异常中断: " + e.getMessage());
            }
        } finally {
            if (running.get()) {
                stopInternal(true);
            }
        }
    }

    private Optional<String> ensureAudioBundleReady() {
        // 1. 若用户配置或 ~/.hnscrcpy/audio/ 下有已签名 .hap，优先解析其包名
        Path hap = resolveConfiguredHap().orElse(null);
        if (hap != null) {
            HapMetadata.readBundleName(hap).ifPresent(parsed -> {
                if (!parsed.equals(config.audioBundleName())) {
                    config.setAudioBundleName(parsed);
                    config.save();
                }
            });
        }

        String configuredBundle = config.audioBundleName();
        if (hdc.isBundleInstalled(serial, configuredBundle)) {
            return Optional.of(configuredBundle);
        }

        // 2. 自动扫描手机上是否已通过 DevEco Studio 安装了同源传声组件
        Optional<String> discovered = hdc.discoverAudioCaptureBundle(serial);
        if (discovered.isPresent()) {
            config.setAudioBundleName(discovered.get());
            config.save();
            return discovered;
        }

        // 3. 手机尚未安装，尝试自动安装本地已签名的 .hap
        if (hap != null) {
            notifyStatus("正在自动安装手机传声组件 (" + hap.getFileName() + ")…");
            HdcClient.TconnResult res = hdc.installHap(serial, hap);
            if (res.ok()) {
                String installedBundle = HapMetadata.readBundleName(hap)
                        .orElse(config.audioBundleName());
                config.setAudioBundleName(installedBundle);
                config.save();
                return Optional.of(installedBundle);
            }
            String hint = res.message().contains("9568") || res.message().toLowerCase().contains("sign")
                    ? "该 .hap 尚未签名或未包含当前手机 UDID，请用 DevEco Studio 自动签名后再选"
                    : res.message();
            notifyStatus("传声组件安装失败: " + hint);
            return Optional.empty();
        }

        notifyStatus("未检测到手机传声组件：请在右侧菜单「配置传声组件(.hap)…」导入签名包（远控不受影响）");
        return Optional.empty();
    }

    private Optional<Path> resolveConfiguredHap() {
        String p = config.audioHapPath();
        if (p != null && !p.isBlank()) {
            Path candidate = Path.of(p);
            if (Files.isRegularFile(candidate)) {
                return Optional.of(candidate);
            }
        }
        return HapMetadata.findLocalSignedHap();
    }

    private void acceptAndPlayLoop(ServerSocket ss) {
        byte[][] frameBuf = new byte[1][];
        while (running.get() && !ss.isClosed()) {
            Socket sock;
            try {
                sock = ss.accept();
            } catch (SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                if (running.get()) {
                    log.debug("audio server accept ended: {}", e.toString());
                }
                break;
            }
            this.clientSocket = sock;
            try (Socket s = sock; PcmAudioOutput player = outputFactory.get()) {
                this.activePlayer = player;
                s.setTcpNoDelay(true);
                s.setKeepAlive(true);
                InputStream in = s.getInputStream();
                OutputStream out = s.getOutputStream();

                AudioStreamProtocol.AudioMeta meta = AudioStreamProtocol.readHeader(in);
                AudioStreamProtocol.sendAck(out);
                player.open(meta);

                streaming.set(true);
                notifyStatus("🔊 声音同步中（" + meta.sampleRate() / 1000 + "kHz · 手机外放已静音）");
                int maxBacklogBytes = (meta.bytesPerSecond() * MAX_SOCKET_BACKLOG_MS) / 1000;
                boolean lastAudible = false;
                long silentSinceNanos = 0L;

                while (running.get()) {
                    int len = AudioStreamProtocol.readFrame(in, frameBuf);
                    if (len < 0) {
                        break;
                    }
                    boolean hasSignal = AudioStreamProtocol.hasAudibleSignalS16LE(
                            frameBuf[0], len, AUDIBLE_SAMPLE_THRESHOLD);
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
                    // 若网络抖动导致 socket 积压超过阈值，丢弃旧帧保持低延迟音画同步
                    if (in.available() > maxBacklogBytes && player.availableBufferBytes() == 0) {
                        log.debug("audio backlog {}B > {}B, dropping stale frame to catch up",
                                in.available(), maxBacklogBytes);
                        continue;
                    }
                    float g = this.gain;
                    AudioStreamProtocol.applyGainS16LE(frameBuf[0], len, g);
                    player.write(frameBuf[0], len);
                    try {
                        pcmAudioTap.accept(frameBuf[0], len);
                    } catch (RuntimeException ignored) {
                    }
                }
            } catch (Exception e) {
                if (running.get()) {
                    log.info("audio client disconnected, waiting reconnect: {}", e.toString());
                }
            } finally {
                streaming.set(false);
                this.activePlayer = null;
                this.clientSocket = null;
            }
        }
    }

    /** 停止音频同步并恢复手机原音量。无重量级锁，幂等且不阻塞其他调用方。 */
    public void stop() {
        if (!running.get() && localPort < 0 && activeBundleName == null) {
            return;
        }
        stopInternal(true);
        notifyStatus("🔇 已关闭声音同步并恢复手机音量");
    }

    private void stopInternal(boolean restorePhoneVolume) {
        boolean wasRunning = running.getAndSet(false);
        streaming.set(false);
        notifyActive(false);

        PcmAudioOutput ap = this.activePlayer;
        this.activePlayer = null;
        if (ap != null) {
            try {
                ap.close();
            } catch (RuntimeException ignored) {
            }
        }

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

        int port;
        String bundle;
        synchronized (cleanupStateLock) {
            port = this.localPort;
            this.localPort = -1;
            bundle = this.activeBundleName;
            this.activeBundleName = null;
        }

        // 优先恢复手机外放音量（超时收紧为 3s，避免离线断网时拖慢应用退出）
        if (restorePhoneVolume && wasRunning && bundle != null && !bundle.isBlank()) {
            try {
                int targetVol = config.restoreVolume();
                hdc.shell(serial, "aa start -a EntryAbility -b " + bundle
                        + " --ps unilinkAction restoreVolume --pi volumeLevel " + targetVol, 3);
                log.info("restored phone media volume to {} via {}", targetVol, bundle);
            } catch (RuntimeException e) {
                log.debug("restore phone volume failed: {}", e.toString());
            }
        }

        if (port > 0) {
            try {
                hdc.rportRemoveFast(serial, PHONE_REMOTE_NODE, "tcp:" + port, 3);
            } catch (RuntimeException e) {
                log.debug("rportRemoveFast failed: {}", e.toString());
            }
        }
    }

    private void notifyStatus(String msg) {
        statusListener.accept(msg);
    }

    private void notifyActive(boolean active) {
        activeStateListener.accept(active);
    }

    @Override
    public void close() {
        stopInternal(true);
    }
}
