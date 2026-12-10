package com.hnscrcpy.device;

import com.hnscrcpy.util.ProcessRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * hdc 命令封装。所有设备交互（shell / fport / 文件传输）经过这里。
 * 解析逻辑拆为包可见静态方法，便于单测。
 *
 * @Author: taxiao
 * WeChat：他晓
 * CSDN:http://blog.csdn.net/yin13753884368/article
 * Github:https://github.com/taxiao213
 */

public class HdcClient {

    private static final Logger log = LoggerFactory.getLogger(HdcClient.class);
    private static final Pattern SCREEN_SIZE = Pattern.compile("activeMode:\\s*(\\d+)x(\\d+)");
    private static final Pattern REFRESH_RATE = Pattern.compile("refresh[Rr]ate[=:]\\s*(\\d+)");

    /** 命令执行 seam：测试注入脚本化实现。 */
    @FunctionalInterface
    interface CommandRunner {
        ProcessRunner.Result run(List<String> command, long timeoutSec);
    }

    private final Path hdc;
    private final CommandRunner runner;

    public HdcClient(Path hdc) {
        this(hdc, (cmd, timeoutSec) -> ProcessRunner.run(cmd, timeoutSec, TimeUnit.SECONDS));
    }

    HdcClient(Path hdc, CommandRunner runner) {
        this.hdc = hdc;
        this.runner = runner;
    }

    public HdcClient() {
        this(HdcLocator.locate());
    }

    /** hdc list targets 原始输出 → 序列号列表。 */
    static List<String> parseTargets(String output) {
        List<String> serials = new ArrayList<>();
        for (String line : output.split("\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.contains("[Empty]") || s.equalsIgnoreCase("empty")) {
                continue;
            }
            serials.add(s);
        }
        return serials;
    }

    /** SP_daemon 屏幕输出 → 分辨率。兼容 activeMode 字段缺失时回落到 refreshrate 行的尺寸。 */
    static Optional<int[]> parseScreenSize(String output) {
        Matcher m = SCREEN_SIZE.matcher(output);
        if (m.find()) {
            return Optional.of(new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))});
        }
        return Optional.empty();
    }

    static Optional<Integer> parseRefreshRate(String output) {
        Matcher m = REFRESH_RATE.matcher(output);
        if (m.find()) {
            return Optional.of(Integer.parseInt(m.group(1)));
        }
        return Optional.empty();
    }

    public List<String> listTargets() {
        ProcessRunner.Result r = runner.run(List.of(hdc.toString(), "list", "targets"), 30);
        if (!r.ok()) {
            log.warn("hdc list targets failed: {}", r.output().trim());
            return List.of();
        }
        return parseTargets(r.stdout());
    }

    /** 在指定设备执行 shell 命令（命令字符串由设备端 shell 解析，支持管道）。 */
    public String shell(String sn, String command) {
        return shell(sn, command, 30);
    }

    public String shell(String sn, String command, long timeoutSec) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "-t", sn, "shell", command), timeoutSec);
        return r.output().trim();
    }

    /** 启动持续运行的设备端 shell 进程（供高频流式监控等场景零重启复用）。 */
    public Process startShellProcess(String sn, String command) throws java.io.IOException {
        return new ProcessBuilder(hdc.toString(), "-t", sn, "shell", command)
                .redirectErrorStream(true)
                .start();
    }

    /** 无线调试连接结果：ok 为 hdc 退出码，message 为输出或兜底提示。 */
    public record TconnResult(boolean ok, String message) { }

    /**
     * 无线调试连接：hdc tconn &lt;ip:port&gt;。
     * 成功后设备会以 ip:port 形式出现在 list targets，由设备轮询自动发现。
     */
    public TconnResult tconn(String addr) {
        ProcessRunner.Result r = runner.run(List.of(hdc.toString(), "tconn", addr), 15);
        String out = r.output().trim();
        String message = out.isEmpty() ? (r.ok() ? "已发起连接" : "连接失败") : out;
        log.info("tconn {}: {}", addr, message);
        return new TconnResult(r.ok(), message);
    }

    /**
     * 无线调试断开：hdc tconn &lt;ip:port&gt; -remove。
     * 实测 hdc 无独立 tdisconnect 子命令（或无效），断开走 tconn -remove。
     */
    public TconnResult tdisconnect(String addr) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "tconn", addr, "-remove"), 15);
        String out = r.output().trim();
        String message = out.isEmpty() ? (r.ok() ? "已断开" : "断开失败") : out;
        log.info("tconn {} -remove: {}", addr, message);
        return new TconnResult(r.ok(), message);
    }

    public boolean fport(String sn, int localPort, String remote) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "-t", sn, "fport", "tcp:" + localPort, remote), 15);
        if (!r.ok()) {
            log.warn("fport tcp:{} -> {} failed: {}", localPort, remote, r.output().trim());
        }
        return r.ok();
    }

    public boolean fportRemove(String sn, int localPort) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "-t", sn, "fport", "rm", "tcp:" + localPort), 15);
        return r.ok();
    }

    /**
     * 建立反向端口转发：hdc -t &lt;sn&gt; rport &lt;remoteNode&gt; &lt;localNode&gt;。
     * 手机端主动连接 127.0.0.1:19960 时流量经 hdc 隧道直达本机 ServerSocket。
     */
    public boolean rport(String sn, String remoteNode, String localNode) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "-t", sn, "rport", remoteNode, localNode), 15);
        String out = r.output().trim();
        boolean ok = r.ok() && !out.contains("[Fail]") && !out.toLowerCase().contains("failed");
        if (!ok) {
            log.warn("rport {} -> {} failed: {}", remoteNode, localNode, out);
        }
        return ok;
    }

    /** 列出当前设备的正向/反向转发任务。 */
    public String fportList(String sn) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "-t", sn, "fport", "ls"), 10);
        return r.ok() ? r.output() : "";
    }

    /** 快速移除已知的反向端口转发（关窗/退出专用，不执行耗时的 fport ls 全量扫描）。 */
    public void rportRemoveFast(String sn, String remoteNode, String localNode, long timeoutSec) {
        if (localNode != null && !localNode.isBlank()) {
            runner.run(List.of(hdc.toString(), "-t", sn, "fport", "rm", remoteNode, localNode), timeoutSec);
        }
    }

    /** 移除反向端口转发（兼容双参数 taskstr 与残留同端口规则清理）。 */
    public void rportRemove(String sn, String remoteNode, String localNode) {
        if (localNode != null && !localNode.isBlank()) {
            runner.run(List.of(hdc.toString(), "-t", sn, "fport", "rm", remoteNode, localNode), 10);
        }
        String ls = fportList(sn);
        for (String line : ls.split("\n")) {
            if (!line.contains(remoteNode)) {
                continue;
            }
            Matcher m = Pattern.compile("(tcp:\\d+)\\s+(tcp:\\d+)").matcher(line);
            if (m.find()) {
                runner.run(List.of(hdc.toString(), "-t", sn, "fport", "rm", m.group(1), m.group(2)), 10);
            }
        }
    }

    /** 安装/覆盖安装已签名的 .hap 包到设备。 */
    public TconnResult installHap(String sn, Path hapFile) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "-t", sn, "install", "-r", hapFile.toString()), 60);
        String out = r.output().trim();
        boolean ok = r.ok() && !out.contains("[Fail]") && !out.toLowerCase().contains("error:");
        String msg = out.isEmpty() ? (ok ? "安装成功" : "安装失败") : out;
        log.info("install {} on {}: ok={}, out={}", hapFile, sn, ok, msg);
        return new TconnResult(ok, msg);
    }

    /** 检查指定包名是否已安装在设备上。 */
    public boolean isBundleInstalled(String sn, String bundleName) {
        if (bundleName == null || bundleName.isBlank()) {
            return false;
        }
        String out = shell(sn, "bm dump -n " + bundleName, 10);
        return out.contains(bundleName)
                && !out.toLowerCase().contains("error:")
                && !out.toLowerCase().contains("not found");
    }

    /** 自动探测设备上已安装的 UniLink 伴侣组件包名（兼容自定义签名包名与默认包名）。 */
    public Optional<String> discoverAudioCaptureBundle(String sn) {
        for (String known : List.of("com.unilink.companion", "com.harmonyremote.audiocapture")) {
            if (isBundleInstalled(sn, known)) {
                return Optional.of(known);
            }
        }
        String all = shell(sn, "bm dump -a", 12);
        for (String line : all.split("\n")) {
            String pkg = line.trim().replaceAll("[,\"\\s]", "");
            if (pkg.endsWith(".unilink.companion") || pkg.endsWith(".companion") || pkg.endsWith(".audiocapture")) {
                if (isBundleInstalled(sn, pkg)) {
                    return Optional.of(pkg);
                }
            }
        }
        return Optional.empty();
    }

    public boolean fileSend(String sn, Path local, String remotePath) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "-t", sn, "file", "send", local.toString(), remotePath), 120);
        if (!r.ok()) {
            log.warn("file send {} -> {} failed: {}", local, remotePath, r.output().trim());
        }
        return r.ok();
    }

    public boolean fileRecv(String sn, String remotePath, Path local) {
        ProcessRunner.Result r = runner.run(
                List.of(hdc.toString(), "-t", sn, "file", "recv", remotePath, local.toString()), 120);
        if (!r.ok()) {
            log.warn("file recv {} -> {} failed: {}", remotePath, local, r.output().trim());
        }
        return r.ok();
    }

    /** 读取设备参数（param get），返回去除换行的值。 */
    public String getParam(String sn, String name) {
        return shell(sn, "param get " + name).trim();
    }

    /** 填充设备详情（型号 / 系统版本）。 */
    public DeviceInfo describe(String sn) {
        String model = getParam(sn, "const.product.name");
        if (model.isBlank() || model.equals("null")) {
            model = getParam(sn, "const.product.model");
        }
        String os = getParam(sn, "const.product.software.version");
        return new DeviceInfo(sn, model, os);
    }

    /**
     * 查询屏幕分辨率与刷新率。SP_daemon 输出格式见 HOS_SCRCPY_PROTOCOL.md。
     * 返回 int[]{width, height, refreshRate}，解析失败返回 empty。
     */
    public Optional<int[]> screenSize(String sn) {
        String out = shell(sn, "SP_daemon -screen");
        Optional<int[]> size = parseScreenSize(out);
        if (size.isEmpty()) {
            log.warn("parse screen size failed for {}: {}", sn, out);
            return Optional.empty();
        }
        int[] wh = size.get();
        int rate = parseRefreshRate(out).orElse(60);
        return Optional.of(new int[]{wh[0], wh[1], rate});
    }

    /** 设备是否在线（带一次重试，规避 hdc 偶发超时）。 */
    public boolean isOnline(String sn) {
        if (listTargets().contains(sn)) {
            return true;
        }
        return listTargets().contains(sn);
    }

    public Path hdcPath() {
        return hdc;
    }
}
