package com.hnscrcpy.device;

import com.hnscrcpy.util.QrCodeGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Android 11+ 无线调试 mDNS 自动发现与「二维码扫码配对」服务。
 * 复用内置 {@code adb mdns services}（Mac / Windows 零额外依赖全跨平台）。
 */
public final class AdbMdnsDiscovery {

    private static final Logger log = LoggerFactory.getLogger(AdbMdnsDiscovery.class);
    private static final String SERVICE_CONNECT = "_adb-tls-connect._tcp";
    private static final String SERVICE_PAIRING = "_adb-tls-pairing._tcp";
    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
    private static final SecureRandom RNG = new SecureRandom();

    public enum ServiceKind { CONNECT, PAIRING }

    public record DiscoveredService(String instanceName, ServiceKind kind, String address) {
        public String host() {
            return LanScanner.extractHost(address);
        }

        public int port() {
            return LanScanner.extractPort(address);
        }
    }

    /** 一次二维码扫码配对会话凭证。 */
    public record QrPairingSession(String serviceName, String password, String qrPayload) {
        public static QrPairingSession createNew() {
            String svc = "ADB_WIFI_UniLink_" + randomToken(6);
            String pass = randomToken(8);
            return new QrPairingSession(svc, pass, QrCodeGenerator.androidPairingPayload(svc, pass));
        }

        private static String randomToken(int len) {
            StringBuilder sb = new StringBuilder(len);
            for (int i = 0; i < len; i++) {
                sb.append(CODE_CHARS.charAt(RNG.nextInt(CODE_CHARS.length())));
            }
            return sb.toString();
        }
    }

    private AdbMdnsDiscovery() {
    }

    /** 解析 {@code adb mdns services} 原始输出。 */
    public static List<DiscoveredService> parseMdnsServices(String output) {
        List<DiscoveredService> list = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return list;
        }
        Map<String, DiscoveredService> dedup = new LinkedHashMap<>();
        for (String raw : output.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("List of") || line.startsWith("*")) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length < 3) {
                continue;
            }
            String name = parts[0].trim();
            String regType = parts[1].trim();
            String addr = parts[2].trim();
            if (!addr.contains(":") || addr.startsWith("127.")) {
                continue;
            }
            ServiceKind kind;
            if (regType.startsWith(SERVICE_CONNECT)) {
                kind = ServiceKind.CONNECT;
            } else if (regType.startsWith(SERVICE_PAIRING)) {
                kind = ServiceKind.PAIRING;
            } else {
                continue;
            }
            dedup.put(kind.name() + ":" + addr, new DiscoveredService(name, kind, addr));
        }
        list.addAll(dedup.values());
        return list;
    }

    /** 列出当前局域网所有可直连的已配对 Android 无线调试设备。 */
    public static List<DiscoveredService> discoverConnectable(AdbClient adb) {
        if (adb == null) {
            return List.of();
        }
        return parseMdnsServices(adb.mdnsServices()).stream()
                .filter(s -> s.kind() == ServiceKind.CONNECT)
                .toList();
    }

    /** 扫描正在等待二维码/配对码握手的 Android 配对服务。 */
    public static Optional<DiscoveredService> findPairingMatch(AdbClient adb, String expectedServiceName) {
        if (adb == null || expectedServiceName == null || expectedServiceName.isBlank()) {
            return Optional.empty();
        }
        return parseMdnsServices(adb.mdnsServices()).stream()
                .filter(s -> s.kind() == ServiceKind.PAIRING
                        && expectedServiceName.equalsIgnoreCase(s.instanceName()))
                .findFirst();
    }

    /**
     * 启动二维码扫码配对轮询器：手机扫描二维码后自动完成 {@code adb pair} 并尝试自动 {@code adb connect}。
     */
    public static AutoCloseable startQrPairingWatcher(AdbClient adb,
                                                      QrPairingSession session,
                                                      Consumer<String> statusCallback,
                                                      Consumer<String> onConnectedAddr) {
        AtomicBoolean stopped = new AtomicBoolean(false);
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "adb-qr-pair-watch");
            t.setDaemon(true);
            return t;
        });
        exec.scheduleWithFixedDelay(() -> {
            if (stopped.get()) {
                return;
            }
            try {
                var match = findPairingMatch(adb, session.serviceName());
                if (match.isEmpty()) {
                    return;
                }
                String pairAddr = match.get().address();
                statusCallback.accept("📱 检测到扫码 (" + pairAddr + ")，正在自动配对…");
                AdbClient.AdbResult pairRes = adb.pair(pairAddr, session.password());
                if (!pairRes.ok()) {
                    statusCallback.accept("扫码配对失败: " + pairRes.message());
                    return;
                }
                stopped.set(true);
                statusCallback.accept("✅ 二维码配对成功！正在自动发现连接端口…");

                String host = match.get().host();
                String connectedAddr = null;
                for (int i = 0; i < 6; i++) {
                    var connectSvc = discoverConnectable(adb).stream()
                            .filter(s -> host.equals(s.host()))
                            .findFirst();
                    if (connectSvc.isPresent()) {
                        String addr = connectSvc.get().address();
                        AdbClient.AdbResult connRes = adb.connect(addr);
                        if (connRes.ok() || adb.isOnline(addr)) {
                            connectedAddr = addr;
                            break;
                        }
                    }
                    Thread.sleep(600);
                }
                if (connectedAddr != null) {
                    statusCallback.accept("🎉 扫码配对并已自动连接 " + connectedAddr);
                    onConnectedAddr.accept(connectedAddr);
                } else {
                    statusCallback.accept("✅ 扫码配对成功！请在左侧点「扫端口」或等待局域网自动发现");
                    onConnectedAddr.accept(host);
                }
                exec.shutdownNow();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.debug("qr pairing watcher poll error: {}", e.toString());
            }
        }, 500, 1100, TimeUnit.MILLISECONDS);

        return () -> {
            stopped.set(true);
            exec.shutdownNow();
        };
    }
}
