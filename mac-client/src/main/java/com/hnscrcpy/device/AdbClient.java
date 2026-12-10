package com.hnscrcpy.device;

import com.hnscrcpy.util.ProcessRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Android ADB 命令封装（支持纯无线配对/连接与有线 USB 备选）。
 * 解析逻辑拆为包可见静态方法，便于单测。
 */
public class AdbClient {

    private static final Logger log = LoggerFactory.getLogger(AdbClient.class);
    private static final Pattern WM_OVERRIDE = Pattern.compile("Override size:\\s*(\\d+)x(\\d+)");
    private static final Pattern WM_PHYSICAL = Pattern.compile("Physical size:\\s*(\\d+)x(\\d+)");
    private static final Pattern IP_SRC = Pattern.compile("src\\s+(\\d+\\.\\d+\\.\\d+\\.\\d+)");

    @FunctionalInterface
    public interface CommandRunner {
        ProcessRunner.Result run(List<String> command, long timeoutSec);
    }

    public record AdbResult(boolean ok, String message) { }

    private final Path adb;
    private final CommandRunner runner;

    public AdbClient(Path adb) {
        this(adb, (cmd, timeoutSec) -> ProcessRunner.run(cmd, timeoutSec, TimeUnit.SECONDS));
    }

    public AdbClient(Path adb, CommandRunner runner) {
        this.adb = adb;
        this.runner = runner;
    }

    /** 尝试创建默认 AdbClient；若当前平台无内置也无系统 adb 返回 empty。 */
    public static Optional<AdbClient> createDefault() {
        return AdbLocator.locateAdb().map(AdbClient::new);
    }

    /** 解析 {@code adb devices} 输出，仅保留状态为 {@code device} 的在线设备。 */
    public static List<String> parseDevices(String output) {
        List<String> serials = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return serials;
        }
        for (String line : output.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()
                    || trimmed.startsWith("List of devices")
                    || trimmed.startsWith("*")) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length >= 2 && "device".equals(parts[1])) {
                serials.add(parts[0]);
            }
        }
        return serials;
    }

    /** 解析 {@code wm size} 输出（优先 Override size，其次 Physical size）。 */
    public static Optional<int[]> parseScreenSize(String output) {
        if (output == null) {
            return Optional.empty();
        }
        Matcher ov = WM_OVERRIDE.matcher(output);
        if (ov.find()) {
            return Optional.of(new int[]{Integer.parseInt(ov.group(1)), Integer.parseInt(ov.group(2))});
        }
        Matcher ph = WM_PHYSICAL.matcher(output);
        if (ph.find()) {
            return Optional.of(new int[]{Integer.parseInt(ph.group(1)), Integer.parseInt(ph.group(2))});
        }
        return Optional.empty();
    }

    public List<String> listTargets() {
        ProcessRunner.Result r = runner.run(List.of(adb.toString(), "devices"), 15);
        if (!r.ok()) {
            log.debug("adb devices failed: {}", r.output().trim());
            return List.of();
        }
        return parseDevices(r.stdout());
    }

    /** 列出当前局域网内通过 mDNS 发现的 Android 11+ 无线调试/配对服务。 */
    public String mdnsServices() {
        ProcessRunner.Result r = runner.run(List.of(adb.toString(), "mdns", "services"), 6);
        return r.ok() ? r.stdout() : "";
    }

    public boolean isOnline(String sn) {
        return listTargets().contains(sn);
    }

    /** Android 11+ 无线调试 6 位配对码配对：{@code adb pair ip:pairPort code}。 */
    public AdbResult pair(String addr, String pairingCode) {
        ProcessRunner.Result r = runner.run(
                List.of(adb.toString(), "pair", addr.trim(), pairingCode.trim()), 20);
        String out = r.output().trim();
        boolean ok = r.ok() && out.toLowerCase().contains("successfully paired");
        String msg = out.isEmpty() ? (ok ? "配对成功" : "配对失败") : out;
        log.info("adb pair {}: ok={}, msg={}", addr, ok, msg);
        return new AdbResult(ok, msg);
    }

    /** 无线 ADB 连接：{@code adb connect ip:port}。 */
    public AdbResult connect(String addr) {
        ProcessRunner.Result r = runner.run(List.of(adb.toString(), "connect", addr.trim()), 15);
        String out = r.output().trim();
        String lower = out.toLowerCase();
        boolean ok = r.ok()
                && (lower.contains("connected to") || lower.contains("already connected"))
                && !lower.contains("cannot connect")
                && !lower.contains("failed to connect")
                && !lower.contains("unable to connect");
        String msg = out.isEmpty() ? (ok ? "已连接" : "连接失败") : out;
        log.info("adb connect {}: ok={}, msg={}", addr, ok, msg);
        return new AdbResult(ok, msg);
    }

    /** 断开无线 ADB：{@code adb disconnect ip:port}。 */
    public AdbResult disconnect(String addr) {
        ProcessRunner.Result r = runner.run(List.of(adb.toString(), "disconnect", addr.trim()), 10);
        String out = r.output().trim();
        String msg = out.isEmpty() ? (r.ok() ? "已断开" : "断开失败") : out;
        log.info("adb disconnect {}: {}", addr, msg);
        return new AdbResult(r.ok(), msg);
    }

    /** 有线转无线辅助：{@code adb -s <sn> tcpip <port>}。 */
    public AdbResult tcpip(String sn, int port) {
        ProcessRunner.Result r = runner.run(
                List.of(adb.toString(), "-s", sn, "tcpip", String.valueOf(port)), 15);
        String out = r.output().trim();
        boolean ok = r.ok() && !out.toLowerCase().contains("error:");
        return new AdbResult(ok, out.isEmpty() ? (ok ? "已切换至 TCP/IP " + port : "切换失败") : out);
    }

    public String shell(String sn, String command) {
        return shell(sn, command, 30);
    }

    public String shell(String sn, String command, long timeoutSec) {
        ProcessRunner.Result r = runner.run(
                List.of(adb.toString(), "-s", sn, "shell", command), timeoutSec);
        return r.output().trim();
    }

    public ProcessRunner.Result shellResult(String sn, String command, long timeoutSec) {
        return runner.run(List.of(adb.toString(), "-s", sn, "shell", command), timeoutSec);
    }

    public String getProp(String sn, String prop) {
        return shell(sn, "getprop " + prop, 8).trim();
    }

    public DeviceInfo describe(String sn) {
        String market = getProp(sn, "ro.product.marketname");
        String model = !market.isBlank() ? market : getProp(sn, "ro.product.model");
        String brand = getProp(sn, "ro.product.brand");
        if (!brand.isBlank() && !model.isBlank()
                && !model.toLowerCase().startsWith(brand.toLowerCase())) {
            model = capitalize(brand) + " " + model;
        }
        String rel = getProp(sn, "ro.build.version.release");
        String os = rel.isBlank() ? "Android" : "Android " + rel;
        return new DeviceInfo(sn, model, os, DevicePlatform.ANDROID);
    }

    public Optional<int[]> screenSize(String sn) {
        return parseScreenSize(shell(sn, "wm size", 8));
    }

    public Optional<String> deviceLanIp(String sn) {
        String out = shell(sn, "ip route get 1.1.1.1 2>/dev/null || ip addr show wlan0", 8);
        Matcher m = IP_SRC.matcher(out);
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    public boolean forward(String sn, int localPort, String remote) {
        ProcessRunner.Result r = runner.run(
                List.of(adb.toString(), "-s", sn, "forward", "tcp:" + localPort, remote), 15);
        if (!r.ok()) {
            log.warn("adb forward tcp:{} -> {} failed: {}", localPort, remote, r.output().trim());
        }
        return r.ok();
    }

    public void forwardRemove(String sn, int localPort) {
        runner.run(List.of(adb.toString(), "-s", sn, "forward", "--remove", "tcp:" + localPort), 5);
    }

    public AdbResult push(String sn, Path local, String remotePath) {
        return push(sn, local, remotePath, 120);
    }

    public AdbResult push(String sn, Path local, String remotePath, long timeoutSec) {
        ProcessRunner.Result r = runner.run(
                List.of(adb.toString(), "-s", sn, "push", local.toString(), remotePath), timeoutSec);
        String out = r.output().trim();
        if (!r.ok()) {
            log.warn("adb push {} -> {} failed: {}", local, remotePath, out);
        }
        return new AdbResult(r.ok(), out);
    }

    public AdbResult pull(String sn, String remotePath, Path local) {
        return pull(sn, remotePath, local, 120);
    }

    public AdbResult pull(String sn, String remotePath, Path local, long timeoutSec) {
        ProcessRunner.Result r = runner.run(
                List.of(adb.toString(), "-s", sn, "pull", remotePath, local.toString()), timeoutSec);
        String out = r.output().trim();
        if (!r.ok()) {
            log.warn("adb pull {} -> {} failed: {}", remotePath, local, out);
        }
        return new AdbResult(r.ok(), out);
    }

    /** 重启设备（mode 为空=常规重启，可选 bootloader / recovery / fastboot / edl）。 */
    public AdbResult reboot(String sn, String mode) {
        List<String> cmd = new ArrayList<>();
        cmd.add(adb.toString());
        cmd.add("-s");
        cmd.add(sn);
        cmd.add("reboot");
        if (mode != null && !mode.isBlank()) {
            cmd.add(mode.trim());
        }
        ProcessRunner.Result r = runner.run(cmd, 15);
        String out = r.output().trim();
        return new AdbResult(r.ok(), out.isEmpty() ? (r.ok() ? "已发送指令" : "执行失败") : out);
    }

    /** 启动长驻的远端 shell 进程（例如运行 scrcpy-server）。 */
    public Process startShellProcess(String sn, String shellCommand) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(adb.toString(), "-s", sn, "shell", shellCommand);
        pb.redirectErrorStream(true);
        return pb.start();
    }

    public Path adbPath() {
        return adb;
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
