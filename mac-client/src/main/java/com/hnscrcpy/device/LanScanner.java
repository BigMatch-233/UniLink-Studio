package com.hnscrcpy.device;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 鸿蒙 6.0 局域网无线调试端口扫描器。
 * 手机开启「无线调试」后 IP 通常在路由器 DHCP 下固定，但每次开关无线调试或重启手机后
 * 端口号会在高位随机变化（常见为 30000–49999 或 5555 / 10000–65535）。
 * 本工具对指定 IP 高并发探测开放 TCP 端口并尝试 {@code hdc tconn} 握手验证，免去手动查填端口。
 */
public final class LanScanner {

    private static final Logger log = LoggerFactory.getLogger(LanScanner.class);
    private static final int CONNECT_TIMEOUT_MS = 120;
    private static final int CONCURRENCY = 192;
    /** 当手机回到局域网但旧端口已关闭时，自动全端口扫描的最小冷却间隔，避免无线调试关闭时频繁扫描。 */
    private static final long AUTO_SCAN_COOLDOWN_MS = 12_000L;

    /** 单端口轻量探测结果：区分「原端口开放」「手机已回 Wi-Fi 但换了随机端口」「手机不在局域网」。 */
    public enum ProbeStatus {
        OPEN,
        HOST_ALIVE_PORT_CLOSED,
        UNREACHABLE
    }

    private LanScanner() {
    }

    /** 从 "192.168.1.50:38123" 或 "192.168.1.50" 提取纯主机部分。 */
    public static String extractHost(String addrOrHost) {
        if (addrOrHost == null) {
            return "";
        }
        String trimmed = addrOrHost.trim();
        int idx = trimmed.lastIndexOf(':');
        return idx > 0 ? trimmed.substring(0, idx).trim() : trimmed;
    }

    /** 从 "192.168.1.50:38123" 解析端口号；无端口或非法返回 -1。 */
    public static int extractPort(String addr) {
        if (addr == null) {
            return -1;
        }
        String trimmed = addr.trim();
        int idx = trimmed.lastIndexOf(':');
        if (idx <= 0 || idx == trimmed.length() - 1) {
            return -1;
        }
        try {
            int p = Integer.parseInt(trimmed.substring(idx + 1).trim());
            return (p >= 1 && p <= 65535) ? p : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * 极低开销探测手机是否回到局域网：
     * <ul>
     *   <li>若原端口直接连通 → {@link ProbeStatus#OPEN}</li>
     *   <li>若收到 TCP RST ({@link ConnectException}) 或 ICMP 可达 → 手机已回到 Wi-Fi，只是动态端口变了 → {@link ProbeStatus#HOST_ALIVE_PORT_CLOSED}</li>
     *   <li>若连接超时且不可达 → 手机仍在局域网外 → {@link ProbeStatus#UNREACHABLE}（不触发端口扫描）</li>
     * </ul>
     */
    public static ProbeStatus probeEndpoint(String host, int port, int timeoutMs) {
        if (host == null || host.isBlank()) {
            return ProbeStatus.UNREACHABLE;
        }
        if (port > 0) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(host, port), timeoutMs);
                return ProbeStatus.OPEN;
            } catch (ConnectException rst) {
                // 收到对端 TCP RST 拒绝连接 = 该 IP 设备确定在线，仅原端口不再监听
                return ProbeStatus.HOST_ALIVE_PORT_CLOSED;
            } catch (IOException ignored) {
            }
        }
        try {
            if (InetAddress.getByName(host).isReachable(Math.min(timeoutMs, 300))) {
                return ProbeStatus.HOST_ALIVE_PORT_CLOSED;
            }
        } catch (IOException ignored) {
        }
        return ProbeStatus.UNREACHABLE;
    }

    /**
     * 临时离开返回自动重连核心逻辑：
     * 1. 先探测原 {@code host:port}，若仍开放则直接 {@code hdc tconn} 秒连；
     * 2. 若检测到手机已回到局域网但原端口关闭（Wi-Fi 重连后系统重分了随机端口），自动扫描新端口并连接；
     * 3. 若手机不在局域网内，毫秒级静默返回 empty，不产生扫描流量。
     */
    public static Optional<String> tryReconnectWireless(String lastAddr, HdcClient hdc,
                                                        long[] lastFullScanAtMs,
                                                        Consumer<String> progress) {
        String host = extractHost(lastAddr);
        int port = extractPort(lastAddr);
        if (host.isEmpty()) {
            return Optional.empty();
        }
        ProbeStatus status = probeEndpoint(host, port, 300);
        if (status == ProbeStatus.OPEN && port > 0) {
            String target = host + ":" + port;
            if (hdc.listTargets().contains(target)) {
                return Optional.of(target);
            }
            HdcClient.TconnResult r = hdc.tconn(target);
            if (r.ok() && (r.message().toLowerCase().contains("connect ok")
                    || r.message().toLowerCase().contains("connected")
                    || hdc.listTargets().contains(target))) {
                return Optional.of(target);
            }
        }
        if (status == ProbeStatus.HOST_ALIVE_PORT_CLOSED) {
            long now = System.currentTimeMillis();
            if (lastFullScanAtMs != null && now - lastFullScanAtMs[0] < AUTO_SCAN_COOLDOWN_MS) {
                return Optional.empty();
            }
            if (lastFullScanAtMs != null) {
                lastFullScanAtMs[0] = now;
            }
            log.info("device {} is back on LAN with closed old port {}, scanning new wireless debug port...",
                    host, port);
            notifyProgress(progress, "检测到手机已回到 Wi‑Fi，正在自动匹配新端口…");
            Optional<String> scanned = scanAndConnect(host, hdc, progress);
            if (scanned.isPresent()) {
                String newAddr = scanned.get();
                if (port > 0 && !newAddr.equals(host + ":" + port)) {
                    hdc.tdisconnect(host + ":" + port);
                }
                return Optional.of(newAddr);
            }
        }
        return Optional.empty();
    }

    /**
     * 在给定手机 IP 上自动扫描开放端口并通过 {@code hdc tconn} 验证哪个是鸿蒙无线调试端口。
     * 优先扫常见固定端口 (5555) + 高频动态无线调试段 (30000–49999)，未命中再扫其余高位段。
     */
    public static Optional<String> scanAndConnect(String host, HdcClient hdc, Consumer<String> progress) {
        if (host == null || host.isBlank() || !host.matches("[A-Za-z0-9.\\-]+")) {
            return Optional.empty();
        }
        // 阶段 1：优先测 5555 与 30000..49999（鸿蒙/Android 无线调试最常见动态段）
        notifyProgress(progress, "正在扫描 " + host + " 常用无线调试端口 (30000–49999)…");
        List<Integer> primaryPorts = new ArrayList<>(20005);
        primaryPorts.add(5555);
        for (int p = 30000; p <= 49999; p++) {
            primaryPorts.add(p);
        }
        Optional<String> hit = probeCandidatePorts(host, primaryPorts, hdc, progress);
        if (hit.isPresent()) {
            return hit;
        }

        // 阶段 2：兜底扫 10000..29999 与 50000..65535
        notifyProgress(progress, "正在扩展扫描 " + host + " 其余端口段 (10000–65535)…");
        List<Integer> secondaryPorts = new ArrayList<>(35536);
        for (int p = 10000; p <= 29999; p++) {
            secondaryPorts.add(p);
        }
        for (int p = 50000; p <= 65535; p++) {
            secondaryPorts.add(p);
        }
        return probeCandidatePorts(host, secondaryPorts, hdc, progress);
    }

    static List<Integer> findOpenTcpPorts(String host, List<Integer> ports, int timeoutMs) {
        List<Integer> open = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(
                Math.min(CONCURRENCY, Math.max(1, ports.size())), r -> {
                    Thread t = new Thread(r, "lan-port-probe");
                    t.setDaemon(true);
                    return t;
                });
        try {
            List<Future<?>> futures = new ArrayList<>(ports.size());
            for (int port : ports) {
                futures.add(pool.submit(() -> {
                    try (Socket s = new Socket()) {
                        s.connect(new InetSocketAddress(host, port), timeoutMs);
                        open.add(port);
                    } catch (IOException ignored) {
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get(15, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
        Collections.sort(open);
        return open;
    }

    /** 端口扫描匹配结果：同时标识匹配到的地址与所属系统平台。 */
    public record ScanMatch(String addr, DevicePlatform platform) { }

    /**
     * Android 无线调试临时离开返回自动重连（兼容 Android 11+ 动态端口变动）。
     */
    public static Optional<String> tryReconnectAndroidWireless(String lastAddr, AdbClient adb,
                                                               long[] lastFullScanAtMs,
                                                               Consumer<String> progress) {
        if (adb == null) {
            return Optional.empty();
        }
        String host = extractHost(lastAddr);
        int port = extractPort(lastAddr);
        if (host.isEmpty()) {
            return Optional.empty();
        }
        ProbeStatus status = probeEndpoint(host, port, 300);
        if (status == ProbeStatus.OPEN && port > 0) {
            String target = host + ":" + port;
            if (adb.listTargets().contains(target)) {
                return Optional.of(target);
            }
            AdbClient.AdbResult r = adb.connect(target);
            if (r.ok() || adb.isOnline(target)) {
                return Optional.of(target);
            }
        }
        if (status == ProbeStatus.HOST_ALIVE_PORT_CLOSED) {
            long now = System.currentTimeMillis();
            if (lastFullScanAtMs != null && now - lastFullScanAtMs[0] < AUTO_SCAN_COOLDOWN_MS) {
                return Optional.empty();
            }
            if (lastFullScanAtMs != null) {
                lastFullScanAtMs[0] = now;
            }
            log.info("android device {} is back on LAN with closed old port {}, scanning new port...", host, port);
            notifyProgress(progress, "检测到安卓手机已回到 Wi‑Fi，正在自动匹配新端口…");
            Optional<String> scanned = scanAndConnectAndroid(host, adb, progress);
            if (scanned.isPresent()) {
                String newAddr = scanned.get();
                if (port > 0 && !newAddr.equals(host + ":" + port)) {
                    adb.disconnect(host + ":" + port);
                }
                return Optional.of(newAddr);
            }
        }
        return Optional.empty();
    }

    /** 在给定 IP 上自动扫描 Android 无线调试端口并通过 {@code adb connect} 验证。 */
    public static Optional<String> scanAndConnectAndroid(String host, AdbClient adb, Consumer<String> progress) {
        if (adb == null || host == null || host.isBlank() || !host.matches("[A-Za-z0-9.\\-]+")) {
            return Optional.empty();
        }
        notifyProgress(progress, "正在扫描 " + host + " 常用安卓无线调试端口 (5555 / 30000–49999)…");
        List<Integer> primaryPorts = new ArrayList<>(20005);
        primaryPorts.add(5555);
        for (int p = 30000; p <= 49999; p++) {
            primaryPorts.add(p);
        }
        Optional<String> hit = probeCandidatePortsAdb(host, primaryPorts, adb, progress);
        if (hit.isPresent()) {
            return hit;
        }
        notifyProgress(progress, "正在扩展扫描 " + host + " 其余端口段 (10000–65535)…");
        List<Integer> secondaryPorts = new ArrayList<>(35536);
        for (int p = 10000; p <= 29999; p++) {
            secondaryPorts.add(p);
        }
        for (int p = 50000; p <= 65535; p++) {
            secondaryPorts.add(p);
        }
        return probeCandidatePortsAdb(host, secondaryPorts, adb, progress);
    }

    /**
     * 双协议自动扫端口：只填 IP，自动识别该设备是鸿蒙 HDC 还是安卓 ADB 无线调试端口并连接。
     */
    public static Optional<ScanMatch> scanAndConnectAny(String host, HdcClient hdc, AdbClient adb,
                                                        Consumer<String> progress) {
        if (host == null || host.isBlank() || !host.matches("[A-Za-z0-9.\\-]+")) {
            return Optional.empty();
        }
        notifyProgress(progress, "正在扫描 " + host + " 常用无线调试端口 (5555 / 30000–49999)…");
        List<Integer> primaryPorts = new ArrayList<>(20005);
        primaryPorts.add(5555);
        for (int p = 30000; p <= 49999; p++) {
            primaryPorts.add(p);
        }
        Optional<ScanMatch> hit = probeCandidatePortsAny(host, primaryPorts, hdc, adb, progress);
        if (hit.isPresent()) {
            return hit;
        }
        notifyProgress(progress, "正在扩展扫描 " + host + " 其余端口段 (10000–65535)…");
        List<Integer> secondaryPorts = new ArrayList<>(35536);
        for (int p = 10000; p <= 29999; p++) {
            secondaryPorts.add(p);
        }
        for (int p = 50000; p <= 65535; p++) {
            secondaryPorts.add(p);
        }
        return probeCandidatePortsAny(host, secondaryPorts, hdc, adb, progress);
    }

    private static Optional<String> probeCandidatePortsAdb(String host, List<Integer> ports,
                                                           AdbClient adb, Consumer<String> progress) {
        List<Integer> openPorts = findOpenTcpPorts(host, ports, CONNECT_TIMEOUT_MS);
        log.info("android host {} open candidate ports: {}", host, openPorts);
        for (int port : openPorts) {
            if (port == 8012 || port == 19960 || port == 9961) {
                continue;
            }
            String addr = host + ":" + port;
            notifyProgress(progress, "发现开放端口 " + port + "，正在验证 ADB 握手…");
            AdbClient.AdbResult r = adb.connect(addr);
            if (r.ok() && adb.isOnline(addr)) {
                return Optional.of(addr);
            }
            adb.disconnect(addr);
        }
        return Optional.empty();
    }

    private static Optional<ScanMatch> probeCandidatePortsAny(String host, List<Integer> ports,
                                                              HdcClient hdc, AdbClient adb,
                                                              Consumer<String> progress) {
        List<Integer> openPorts = findOpenTcpPorts(host, ports, CONNECT_TIMEOUT_MS);
        log.info("dual host {} open candidate ports: {}", host, openPorts);
        for (int port : openPorts) {
            if (port == 8012 || port == 19960 || port == 9961) {
                continue;
            }
            String addr = host + ":" + port;
            if (hdc != null) {
                notifyProgress(progress, "发现开放端口 " + port + "，正在探测鸿蒙 HDC / 安卓 ADB…");
                HdcClient.TconnResult hr = hdc.tconn(addr);
                String msg = hr.message().toLowerCase();
                if (hr.ok() && (msg.contains("connect ok") || msg.contains("connected")
                        || hdc.isOnline(addr))) {
                    return Optional.of(new ScanMatch(addr, DevicePlatform.HARMONY));
                }
                hdc.tdisconnect(addr);
            }
            if (adb != null) {
                AdbClient.AdbResult ar = adb.connect(addr);
                if (ar.ok() && adb.isOnline(addr)) {
                    return Optional.of(new ScanMatch(addr, DevicePlatform.ANDROID));
                }
                adb.disconnect(addr);
            }
        }
        return Optional.empty();
    }

    private static Optional<String> probeCandidatePorts(String host, List<Integer> ports,
                                                        HdcClient hdc, Consumer<String> progress) {
        List<Integer> openPorts = findOpenTcpPorts(host, ports, CONNECT_TIMEOUT_MS);
        log.info("host {} open candidate ports: {}", host, openPorts);
        for (int port : openPorts) {
            // 排除手机上常见的非 hdc 端口（如 8012 uitest, 19960 UniLink audio, 9961 file hub）
            if (port == 8012 || port == 19960 || port == 9961) {
                continue;
            }
            String addr = host + ":" + port;
            notifyProgress(progress, "发现开放端口 " + port + "，正在验证 hdc 握手…");
            HdcClient.TconnResult r = hdc.tconn(addr);
            String msg = r.message().toLowerCase();
            if (r.ok() && (msg.contains("connect ok") || msg.contains("connected")
                    || hdc.isOnline(addr))) {
                return Optional.of(addr);
            }
            // 非 hdc 端口清理残留记录
            hdc.tdisconnect(addr);
        }
        return Optional.empty();
    }

    private static void notifyProgress(Consumer<String> progress, String msg) {
        if (progress != null) {
            progress.accept(msg);
        }
    }
}
