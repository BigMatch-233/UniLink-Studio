package com.hnscrcpy.monitor;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class PerfProfilerSuiteTest {

    @Test
    @DisplayName("parseAndroidSnapshot extracts thermal throttling, Jank/BigJank, network speed, FG app PSS, and top processes")
    void parseAndroidSnapshot_proTelemetry() {
        Map<String, long[]> prevCpu = HardwareMonitorService.parseProcStat("""
                cpu  1000 0 500 8500 0 0 0 0 0 0
                cpu0 200 0 100 1700 0 0 0 0 0 0
                cpu7 200 0 100 1700 0 0 0 0 0 0
                """);
        long[] prevNet = new long[]{100_000L, 50_000L, System.currentTimeMillis() - 1000L};

        // 含 1 次 145ms BigJank 掉帧 + Core 7 温控限频 (2100/3000 MHz < 85%)
        String shellOut = """
                @@SOC@@
                SM8475|taro|arm64-v8a
                @@STAT@@
                cpu  1300 0 700 9000 0 0 0 0 0 0
                cpu0 300 0 150 2050 0 0 0 0 0 0
                cpu7 400 0 200 1900 0 0 0 0 0 0
                @@FREQ@@
                0:1804800:1804800:1804800
                7:2100000:3000000:2100000
                @@MEM@@
                MemTotal:       12000000 kB
                MemAvailable:    5000000 kB
                @@NET@@
                  wlan0: 304800 200 0 0 0 0 0 0 152400 120 0 0 0 0 0 0
                @@FPS@@
                8333333
                LAYER=com.miHoYo.Yuanshen/Main#0
                0 100000000000 0
                0 100016670000 0
                0 100033340000 0
                0 100050010000 0
                0 100195010000 0
                0 100211680000 0
                @@FGAPP@@
                PKG=com.miHoYo.Yuanshen
                  Native Heap  412000  380000
                     Graphics:  524000
                  TOTAL PSS:  1845200
                @@TOP@@
                PID   RES   %CPU ARGS
                4321  1.8G  142.5 com.miHoYo.Yuanshen
                1001  210M   18.4 surfaceflinger
                """;

        long[] nextWatermark = new long[1];
        HardwareSnapshot s = HardwareMonitorService.parseAndroidSnapshot(
                "dev-pro", shellOut, prevCpu, prevNet, 0L, nextWatermark);

        assertThat(s.thermalThrottled()).isTrue();
        assertThat(s.thermalThrottleDetail()).contains("Core 7");
        assertThat(s.jankCount()).isEqualTo(1);
        assertThat(s.bigJankCount()).isEqualTo(1);
        assertThat(s.frameTimesMs()).hasSize(5);
        assertThat(s.frameTimeMaxMs()).isCloseTo(145.0, within(0.5));
        assertThat(nextWatermark[0]).isEqualTo(100211680000L);
        assertThat(s.foregroundPackage()).isEqualTo("com.miHoYo.Yuanshen");
        assertThat(s.appPssKb()).isEqualTo(1845200L);
        assertThat(s.appNativeKb()).isEqualTo(412000L);
        assertThat(s.appGraphicsKb()).isEqualTo(524000L);
        assertThat(s.appCpuPercent()).isCloseTo(142.5, within(0.1));
        assertThat(s.netRxKbps()).isGreaterThan(150.0);
        assertThat(s.netTxKbps()).isGreaterThan(80.0);
        assertThat(s.topProcesses()).hasSize(2);
        assertThat(s.topProcesses().get(0).name()).isEqualTo("com.miHoYo.Yuanshen");
    }

    @Test
    @DisplayName("PerfAnalytics computes 1% Low FPS, FPS/W efficiency, and A/B comparison deltas accurately")
    void analytics_and_compare() {
        List<PerfSession.SamplePoint> ptsA = List.of(
                sample(0, 58, 17.2, 48, 52, 43.0, 5.2, 0, 0, false),
                sample(1, 56, 17.8, 55, 60, 46.5, 5.6, 1, 0, true),
                sample(2, 52, 19.2, 62, 65, 49.0, 5.8, 2, 1, true)
        );
        List<Double> framesA = List.of(16.6, 16.7, 16.8, 16.5, 16.9, 17.0, 17.2, 16.6, 16.7, 40.0);
        PerfSession a = new PerfSession("sess-a", "均衡模式", "Redmi K60", "sn1", "ANDROID",
                "SM8475", "com.demo.game", 1_700_000_000_000L, 1_700_000_060_000L,
                1.0, 5.0, 80, 77, ptsA, framesA,
                List.of(new PerfSession.TimelineMarker(1.0, "THROTTLE", "温控降频", "Core 7", "")));

        List<PerfSession.SamplePoint> ptsB = List.of(
                sample(0, 60, 16.6, 44, 48, 39.0, 4.4, 0, 0, false),
                sample(1, 60, 16.6, 46, 50, 40.5, 4.5, 0, 0, false),
                sample(2, 59.8, 16.7, 45, 49, 41.0, 4.6, 0, 0, false)
        );
        List<Double> framesB = List.of(16.6, 16.6, 16.7, 16.6, 16.7, 16.6, 16.8, 16.6, 16.7, 17.5);
        PerfSession b = new PerfSession("sess-b", "散热背夹", "Redmi K60", "sn1", "ANDROID",
                "SM8475", "com.demo.game", 1_700_000_100_000L, 1_700_000_160_000L,
                1.0, 5.0, 77, 75, ptsB, framesB, List.of());

        PerfAnalytics.PerfSummary sumA = PerfAnalytics.summarize(a);
        assertThat(sumA.avgFps()).isCloseTo(55.3, within(0.2));
        assertThat(sumA.fps1PercentLow()).isCloseTo(25.0, within(0.5)); // worst 1% of 10 frames = 40ms -> 25 FPS
        assertThat(sumA.jankCount()).isEqualTo(3);
        assertThat(sumA.bigJankCount()).isEqualTo(1);
        assertThat(sumA.throttleEventsCount()).isEqualTo(1);
        assertThat(sumA.fpsPerWatt()).isGreaterThan(9.0);

        PerfAnalytics.CompareResult cmp = PerfAnalytics.compare(a, b);
        assertThat(cmp.deltas()).isNotEmpty();
        assertThat(cmp.deltas().get(0).improved()).isTrue(); // Avg FPS improved
        assertThat(cmp.headlineVerdict()).contains("平均帧率");
    }

    @Test
    @DisplayName("PerfReportStore persists sessions and PerfReportExporter generates HTML, Compare HTML, PNG, and CSV")
    void storeAndExportAllFormats(@TempDir Path dir) throws Exception {
        PerfReportStore store = new PerfReportStore(dir.resolve("reports"));
        List<PerfSession.SamplePoint> pts = List.of(
                sample(0, 60.0, 16.6, 40, 45, 38.0, 4.2, 0, 0, false),
                sample(1, 59.5, 16.8, 45, 48, 39.2, 4.5, 0, 0, false),
                sample(2, 58.2, 17.1, 50, 52, 40.1, 4.6, 1, 0, false)
        );
        PerfSession session = new PerfSession("perf_test_1", "原神须弥城测试", "Redmi K60", "sn1", "ANDROID",
                "SM8475", "com.miHoYo.Yuanshen", 1_700_000_000_000L, 1_700_000_030_000L,
                2.0, 5.0, 90, 88, pts, List.of(16.6, 16.8, 17.1, 16.7, 16.6, 16.9, 17.0, 16.8, 16.6, 22.0),
                List.of(new PerfSession.TimelineMarker(1.2, "MANUAL", "进入战斗", "须弥城", "")));

        store.save(session);
        List<PerfSession> loadedList = store.listAll();
        assertThat(loadedList).hasSize(1);
        assertThat(loadedList.get(0).title()).isEqualTo("原神须弥城测试");
        assertThat(loadedList.get(0).samples()).hasSize(3);
        assertThat(loadedList.get(0).markers()).hasSize(1);

        Path html = PerfReportExporter.exportHtml(session, dir.resolve("out/report.html"));
        String htmlText = Files.readString(html, StandardCharsets.UTF_8);
        assertThat(htmlText).contains("UniLink Studio").contains("原神须弥城测试").contains("1% Low");

        Path cmpHtml = PerfReportExporter.exportCompareHtml(session, session, dir.resolve("out/compare.html"));
        assertThat(Files.readString(cmpHtml, StandardCharsets.UTF_8)).contains("A/B 性能横向对比报告");

        Path png = PerfReportExporter.exportSummaryPng(session, dir.resolve("out/summary.png"));
        BufferedImage img = ImageIO.read(png.toFile());
        assertThat(img).isNotNull();
        assertThat(img.getWidth()).isEqualTo(1200);
        assertThat(img.getHeight()).isEqualTo(920);

        Path csv = PerfReportExporter.exportCsv(session, dir.resolve("out/raw.csv"));
        String csvText = Files.readString(csv, StandardCharsets.UTF_8);
        assertThat(csvText).startsWith("\uFEFF").contains("offset_sec,fps,frame_time_avg_ms");
    }

    private static PerfSession.SamplePoint sample(double sec, double fps, double ft, double cpu, double gpu,
                                                  double temp, double watts, int jank, int bigJank, boolean throttled) {
        return new PerfSession.SamplePoint(sec, fps, ft, ft * 1.2, cpu, gpu, 650, temp, 34.0, watts,
                6.5, 42.0, 1420.0, 120.0, 30.0, 2400, 2400, 1800, throttled, jank, bigJank);
    }
}
