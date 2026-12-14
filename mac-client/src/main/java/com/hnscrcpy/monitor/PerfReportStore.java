package com.hnscrcpy.monitor;

import com.hnscrcpy.agent.MiniJson;
import com.hnscrcpy.util.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 性能评测历史报告本地仓库（默认存于 {@code ~/.hnscrcpy/perf-reports/}，支持单测注入路径）。
 */
public final class PerfReportStore {

    private static final Logger log = LoggerFactory.getLogger(PerfReportStore.class);

    private final Path dir;

    public PerfReportStore() {
        this(Platform.userHomeDir().resolve("perf-reports"));
    }

    public PerfReportStore(Path dir) {
        this.dir = dir;
    }

    public Path directory() {
        return dir;
    }

    public Path save(PerfSession session) throws IOException {
        Files.createDirectories(dir);
        Path file = dir.resolve(sanitizeId(session.id()) + ".json");
        Files.writeString(file, toJson(session), StandardCharsets.UTF_8);
        return file;
    }

    public List<PerfSession> listAll() {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<PerfSession> out = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            for (Path p : stream.toList()) {
                if (p.getFileName().toString().endsWith(".json")) {
                    loadFile(p).ifPresent(out::add);
                }
            }
        } catch (IOException e) {
            log.warn("list perf reports failed: {}", e.toString());
        }
        out.sort(Comparator.comparingLong(PerfSession::startEpochMs).reversed());
        return out;
    }

    public Optional<PerfSession> load(String id) {
        Path file = dir.resolve(sanitizeId(id) + ".json");
        return loadFile(file);
    }

    public boolean delete(String id) {
        try {
            return Files.deleteIfExists(dir.resolve(sanitizeId(id) + ".json"));
        } catch (IOException e) {
            return false;
        }
    }

    private Optional<PerfSession> loadFile(Path file) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            Object parsed = MiniJson.parse(raw);
            if (!(parsed instanceof Map<?, ?> m)) {
                return Optional.empty();
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> root = (Map<String, Object>) m;
            return Optional.of(fromMap(root));
        } catch (Exception e) {
            log.warn("load perf report {} failed: {}", file.getFileName(), e.toString());
            return Optional.empty();
        }
    }

    static String toJson(PerfSession s) {
        StringBuilder sb = new StringBuilder(16_384);
        sb.append("{\n");
        kv(sb, "id", s.id(), true);
        kv(sb, "title", s.title(), true);
        kv(sb, "deviceName", s.deviceName(), true);
        kv(sb, "serial", s.serial(), true);
        kv(sb, "platform", s.platform(), true);
        kv(sb, "socInfo", s.socInfo(), true);
        kv(sb, "targetPackage", s.targetPackage(), true);
        kvNum(sb, "startEpochMs", s.startEpochMs(), true);
        kvNum(sb, "endEpochMs", s.endEpochMs(), true);
        kvNum(sb, "powerMultiplier", s.powerMultiplier(), true);
        kvNum(sb, "sampleHz", s.sampleHz(), true);
        kvNum(sb, "startBatteryLevel", s.startBatteryLevel(), true);
        kvNum(sb, "endBatteryLevel", s.endBatteryLevel(), true);

        sb.append("  \"samples\": [");
        for (int i = 0; i < s.samples().size(); i++) {
            PerfSession.SamplePoint p = s.samples().get(i);
            if (i > 0) sb.append(',');
            sb.append('[')
                    .append(num(p.offsetSec())).append(',')
                    .append(num(p.fps())).append(',')
                    .append(num(p.frameTimeAvgMs())).append(',')
                    .append(num(p.frameTimeMaxMs())).append(',')
                    .append(num(p.cpuPct())).append(',')
                    .append(num(p.gpuPct())).append(',')
                    .append(p.gpuFreqMhz()).append(',')
                    .append(num(p.cpuTempC())).append(',')
                    .append(num(p.battTempC())).append(',')
                    .append(num(p.powerWatts())).append(',')
                    .append(num(p.memUsedGb())).append(',')
                    .append(num(p.appCpuPct())).append(',')
                    .append(num(p.appPssMb())).append(',')
                    .append(num(p.netRxKbps())).append(',')
                    .append(num(p.netTxKbps())).append(',')
                    .append(p.peakCoreMhz()).append(',')
                    .append(p.bigClusterMhz()).append(',')
                    .append(p.littleClusterMhz()).append(',')
                    .append(p.throttled() ? 1 : 0).append(',')
                    .append(p.jankCount()).append(',')
                    .append(p.bigJankCount())
                    .append(']');
        }
        sb.append("],\n");

        sb.append("  \"frameTimesMs\": [");
        for (int i = 0; i < s.allFrameTimesMs().size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(num(s.allFrameTimesMs().get(i)));
        }
        sb.append("],\n");

        sb.append("  \"markers\": [");
        for (int i = 0; i < s.markers().size(); i++) {
            PerfSession.TimelineMarker mk = s.markers().get(i);
            if (i > 0) sb.append(',');
            sb.append('{')
                    .append("\"offsetSec\":").append(num(mk.offsetSec())).append(',')
                    .append("\"type\":").append(str(mk.type())).append(',')
                    .append("\"label\":").append(str(mk.label())).append(',')
                    .append("\"detail\":").append(str(mk.detail())).append(',')
                    .append("\"img\":").append(str(mk.screenshotBase64Jpg()))
                    .append('}');
        }
        sb.append("]\n}\n");
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static PerfSession fromMap(Map<String, Object> m) {
        List<PerfSession.SamplePoint> samples = new ArrayList<>();
        if (m.get("samples") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof List<?> arr && arr.size() >= 21) {
                    samples.add(new PerfSession.SamplePoint(
                            asDouble(arr.get(0), 0),
                            asDouble(arr.get(1), -1),
                            asDouble(arr.get(2), -1),
                            asDouble(arr.get(3), -1),
                            asDouble(arr.get(4), 0),
                            asDouble(arr.get(5), -1),
                            asInt(arr.get(6), -1),
                            asDouble(arr.get(7), Double.NaN),
                            asDouble(arr.get(8), Double.NaN),
                            asDouble(arr.get(9), Double.NaN),
                            asDouble(arr.get(10), 0),
                            asDouble(arr.get(11), -1),
                            asDouble(arr.get(12), -1),
                            asDouble(arr.get(13), -1),
                            asDouble(arr.get(14), -1),
                            asInt(arr.get(15), 0),
                            asInt(arr.get(16), 0),
                            asInt(arr.get(17), 0),
                            asInt(arr.get(18), 0) != 0,
                            asInt(arr.get(19), 0),
                            asInt(arr.get(20), 0)
                    ));
                }
            }
        }
        List<Double> fts = new ArrayList<>();
        if (m.get("frameTimesMs") instanceof List<?> list) {
            for (Object v : list) {
                double d = asDouble(v, -1);
                if (d > 0) fts.add(d);
            }
        }
        List<PerfSession.TimelineMarker> markers = new ArrayList<>();
        if (m.get("markers") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> mm) {
                    Map<String, Object> mk = (Map<String, Object>) mm;
                    markers.add(new PerfSession.TimelineMarker(
                            asDouble(mk.get("offsetSec"), 0),
                            asStr(mk.get("type")),
                            asStr(mk.get("label")),
                            asStr(mk.get("detail")),
                            asStr(mk.get("img"))
                    ));
                }
            }
        }
        return new PerfSession(
                asStr(m.get("id")),
                asStr(m.get("title")),
                asStr(m.get("deviceName")),
                asStr(m.get("serial")),
                asStr(m.get("platform")),
                asStr(m.get("socInfo")),
                asStr(m.get("targetPackage")),
                asLong(m.get("startEpochMs"), 0),
                asLong(m.get("endEpochMs"), 0),
                asDouble(m.get("powerMultiplier"), 1.0),
                asDouble(m.get("sampleHz"), 5.0),
                asInt(m.get("startBatteryLevel"), -1),
                asInt(m.get("endBatteryLevel"), -1),
                samples, fts, markers
        );
    }

    private static void kv(StringBuilder sb, String k, String v, boolean comma) {
        sb.append("  \"").append(k).append("\": ").append(str(v)).append(comma ? ",\n" : "\n");
    }

    private static void kvNum(StringBuilder sb, String k, Number v, boolean comma) {
        sb.append("  \"").append(k).append("\": ").append(v).append(comma ? ",\n" : "\n");
    }

    private static String num(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "null" : String.valueOf(v);
    }

    private static String str(String v) {
        if (v == null) return "\"\"";
        StringBuilder out = new StringBuilder(v.length() + 4);
        out.append('"');
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
        return out.toString();
    }

    private static String asStr(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static double asDouble(Object o, double def) {
        if (o instanceof Number n) return n.doubleValue();
        return def;
    }

    private static long asLong(Object o, long def) {
        if (o instanceof Number n) return n.longValue();
        return def;
    }

    private static int asInt(Object o, int def) {
        if (o instanceof Number n) return n.intValue();
        return def;
    }

    private static String sanitizeId(String id) {
        return id == null ? "session" : id.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
