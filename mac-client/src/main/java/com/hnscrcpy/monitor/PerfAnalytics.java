package com.hnscrcpy.monitor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 专业性能评测统计引擎：
 * 计算 Avg FPS、1% Low FPS、0.1% Low FPS、帧率方差、稳帧评分、Jank/BigJank 卡顿统计、
 * 每瓦能效（FPS/W）、累计能耗（Wh/mAh）、温控降频占比，以及两份测试报告的 A/B 横向对比。
 */
public final class PerfAnalytics {

    public record PerfSummary(
            double durationSec,
            int sampleCount,
            double avgFps,
            double minFps,
            double maxFps,
            double fps1PercentLow,
            double fps01PercentLow,
            double fpsVariance,
            double stabilityScore,
            double avgFrameTimeMs,
            double p99FrameTimeMs,
            int jankCount,
            int bigJankCount,
            double stutterRatePercent,
            double avgPowerWatts,
            double peakPowerWatts,
            double fpsPerWatt,
            double estimatedEnergyWh,
            double estimatedEnergyMah,
            int batteryDropPercent,
            double avgCpuPct,
            double peakCpuPct,
            double avgGpuPct,
            double peakGpuPct,
            double avgCpuTempC,
            double peakCpuTempC,
            double peakBattTempC,
            int throttleEventsCount,
            double throttleTimePercent,
            double avgAppPssMb,
            double peakAppPssMb,
            double totalNetRxMb,
            double totalNetTxMb,
            String grade,
            String verdict
    ) {
    }

    public record MetricDelta(
            String metricName,
            String unit,
            double valueA,
            double valueB,
            double delta,
            double deltaPercent,
            boolean higherIsBetter,
            boolean improved
    ) {
        public String formattedDelta() {
            if (Double.isNaN(valueA) || Double.isNaN(valueB)) {
                return "—";
            }
            String sign = delta > 0 ? "+" : "";
            String pct = Double.isNaN(deltaPercent) ? "" : String.format(" (%s%.1f%%)", sign, deltaPercent);
            return String.format("%s%.1f%s%s", sign, delta, unit, pct);
        }
    }

    public record CompareResult(
            PerfSession sessionA,
            PerfSession sessionB,
            PerfSummary summaryA,
            PerfSummary summaryB,
            List<MetricDelta> deltas,
            String headlineVerdict
    ) {
    }

    private PerfAnalytics() {
    }

    public static PerfSummary summarize(PerfSession session) {
        List<PerfSession.SamplePoint> pts = session.samples();
        double durationSec = session.durationSec();
        if (pts.isEmpty()) {
            return new PerfSummary(durationSec, 0,
                    Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0.0,
                    Double.NaN, Double.NaN, 0, 0, 0.0,
                    Double.NaN, Double.NaN, Double.NaN, 0.0, 0.0, 0,
                    0.0, 0.0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                    0, 0.0, Double.NaN, Double.NaN, 0.0, 0.0, "N/A", "无有效采样数据");
        }

        List<Double> validFps = new ArrayList<>();
        double cpuSum = 0, cpuPeak = 0;
        double gpuSum = 0, gpuPeak = 0;
        int gpuCnt = 0;
        double tempSum = 0, tempPeak = Double.NaN;
        int tempCnt = 0;
        double battTempPeak = Double.NaN;
        double powerSum = 0, powerPeak = 0;
        int powerCnt = 0;
        double energyWs = 0.0;
        double pssSum = 0, pssPeak = 0;
        int pssCnt = 0;
        double rxKbTotal = 0.0, txKbTotal = 0.0;
        int totalJank = 0, totalBigJank = 0;
        int throttledSamples = 0;

        for (int i = 0; i < pts.size(); i++) {
            PerfSession.SamplePoint p = pts.get(i);
            double dt = i == 0 ? 0.0 : Math.max(0.0, p.offsetSec() - pts.get(i - 1).offsetSec());

            if (p.fps() > 0) {
                validFps.add(p.fps());
            }
            cpuSum += p.cpuPct();
            if (p.cpuPct() > cpuPeak) cpuPeak = p.cpuPct();

            if (p.gpuPct() >= 0) {
                gpuSum += p.gpuPct();
                gpuCnt++;
                if (p.gpuPct() > gpuPeak) gpuPeak = p.gpuPct();
            }
            if (!Double.isNaN(p.cpuTempC())) {
                tempSum += p.cpuTempC();
                tempCnt++;
                tempPeak = Double.isNaN(tempPeak) ? p.cpuTempC() : Math.max(tempPeak, p.cpuTempC());
            }
            if (!Double.isNaN(p.battTempC())) {
                battTempPeak = Double.isNaN(battTempPeak) ? p.battTempC() : Math.max(battTempPeak, p.battTempC());
            }
            if (!Double.isNaN(p.powerWatts()) && p.powerWatts() > 0) {
                powerSum += p.powerWatts();
                powerCnt++;
                if (p.powerWatts() > powerPeak) powerPeak = p.powerWatts();
                energyWs += p.powerWatts() * dt;
            }
            if (p.appPssMb() > 0) {
                pssSum += p.appPssMb();
                pssCnt++;
                if (p.appPssMb() > pssPeak) pssPeak = p.appPssMb();
            }
            if (p.netRxKbps() >= 0) rxKbTotal += p.netRxKbps() * dt;
            if (p.netTxKbps() >= 0) txKbTotal += p.netTxKbps() * dt;

            totalJank += Math.max(0, p.jankCount());
            totalBigJank += Math.max(0, p.bigJankCount());
            if (p.throttled()) throttledSamples++;
        }

        // FPS 基础统计
        double avgFps = Double.NaN, minFps = Double.NaN, maxFps = Double.NaN, fpsVar = Double.NaN;
        if (!validFps.isEmpty()) {
            double s = 0, mn = Double.MAX_VALUE, mx = 0;
            for (double v : validFps) {
                s += v;
                if (v < mn) mn = v;
                if (v > mx) mx = v;
            }
            avgFps = s / validFps.size();
            minFps = mn;
            maxFps = mx;
            double sq = 0;
            for (double v : validFps) {
                double d = v - avgFps;
                sq += d * d;
            }
            fpsVar = sq / validFps.size();
        }

        // 1% Low / 0.1% Low FPS & FrameTime 统计（优先采用真实逐帧耗时，降级采用 FPS 分位数）
        double low1 = computeLowPercentFps(session.allFrameTimesMs(), validFps, 0.01);
        double low01 = computeLowPercentFps(session.allFrameTimesMs(), validFps, 0.001);
        double avgFtMs = Double.NaN;
        double p99FtMs = Double.NaN;
        double stutterRatePct = 0.0;
        if (!session.allFrameTimesMs().isEmpty()) {
            List<Double> sortedFt = new ArrayList<>(session.allFrameTimesMs());
            sortedFt.sort(Comparator.naturalOrder());
            double ftSum = 0;
            for (double ft : sortedFt) ftSum += ft;
            avgFtMs = ftSum / sortedFt.size();
            int p99Idx = Math.min(sortedFt.size() - 1, (int) Math.floor(sortedFt.size() * 0.99));
            p99FtMs = sortedFt.get(p99Idx);
            double stutterThreshold = Math.max(25.0, avgFtMs * 1.5);
            int stutters = 0;
            for (double ft : sortedFt) {
                if (ft > stutterThreshold) stutters++;
            }
            stutterRatePct = (stutters * 100.0) / sortedFt.size();
        } else if (!Double.isNaN(avgFps) && avgFps > 0) {
            avgFtMs = 1000.0 / avgFps;
        }

        double avgPower = powerCnt > 0 ? powerSum / powerCnt : Double.NaN;
        double fpsPerWatt = (!Double.isNaN(avgFps) && !Double.isNaN(avgPower) && avgPower > 0.1)
                ? avgFps / avgPower : Double.NaN;
        double energyWh = energyWs / 3600.0;
        // 标称锂电池 3.85V 换算估算耗电 mAh
        double energyMah = (energyWh / 3.85) * 1000.0;
        int battDrop = (session.startBatteryLevel() >= 0 && session.endBatteryLevel() >= 0)
                ? Math.max(0, session.startBatteryLevel() - session.endBatteryLevel()) : 0;

        int throttleEvents = (int) session.markers().stream().filter(m -> "THROTTLE".equals(m.type())).count();
        double throttleTimePct = (throttledSamples * 100.0) / pts.size();

        double stabilityScore = computeStabilityScore(avgFps, low1, fpsVar, totalBigJank, throttleTimePct);
        String grade = computeGrade(stabilityScore, avgFps, low1, tempPeak);
        String verdict = buildVerdict(avgFps, low1, fpsPerWatt, tempPeak, throttleEvents, totalJank, totalBigJank);

        return new PerfSummary(
                round1(durationSec),
                pts.size(),
                round1(avgFps),
                round1(minFps),
                round1(maxFps),
                round1(low1),
                round1(low01),
                round2(fpsVar),
                round1(stabilityScore),
                round2(avgFtMs),
                round2(p99FtMs),
                totalJank,
                totalBigJank,
                round2(stutterRatePct),
                round2(avgPower),
                round2(powerCnt > 0 ? powerPeak : Double.NaN),
                round2(fpsPerWatt),
                round3(energyWh),
                round1(energyMah),
                battDrop,
                round1(cpuSum / pts.size()),
                round1(cpuPeak),
                gpuCnt > 0 ? round1(gpuSum / gpuCnt) : Double.NaN,
                gpuCnt > 0 ? round1(gpuPeak) : Double.NaN,
                tempCnt > 0 ? round1(tempSum / tempCnt) : Double.NaN,
                round1(tempPeak),
                round1(battTempPeak),
                throttleEvents,
                round1(throttleTimePct),
                pssCnt > 0 ? round1(pssSum / pssCnt) : Double.NaN,
                pssCnt > 0 ? round1(pssPeak) : Double.NaN,
                round2(rxKbTotal / 1024.0),
                round2(txKbTotal / 1024.0),
                grade,
                verdict
        );
    }

    /**
     * 行业标准 1% Low / 0.1% Low FPS 计算：
     * 将全部逐帧耗时降序排列，取最差前 p（1% 或 0.1%）帧耗时的平均值 -> 1000.0 / worstAvgMs。
     */
    static double computeLowPercentFps(List<Double> frameTimesMs, List<Double> fpsSamples, double fraction) {
        if (frameTimesMs != null && frameTimesMs.size() >= 10) {
            List<Double> desc = new ArrayList<>(frameTimesMs);
            desc.sort(Comparator.reverseOrder());
            int count = Math.max(1, (int) Math.ceil(desc.size() * fraction));
            double sum = 0.0;
            for (int i = 0; i < count; i++) {
                sum += desc.get(i);
            }
            double worstAvgMs = sum / count;
            return worstAvgMs > 0 ? Math.min(240.0, 1000.0 / worstAvgMs) : Double.NaN;
        }
        if (fpsSamples != null && !fpsSamples.isEmpty()) {
            List<Double> asc = new ArrayList<>(fpsSamples);
            asc.sort(Comparator.naturalOrder());
            int count = Math.max(1, (int) Math.ceil(asc.size() * fraction));
            double sum = 0.0;
            for (int i = 0; i < count; i++) {
                sum += asc.get(i);
            }
            return sum / count;
        }
        return Double.NaN;
    }

    public static CompareResult compare(PerfSession baseline, PerfSession challenger) {
        PerfSummary a = summarize(baseline);
        PerfSummary b = summarize(challenger);

        List<MetricDelta> deltas = List.of(
                delta("平均帧率 (Avg FPS)", " FPS", a.avgFps(), b.avgFps(), true),
                delta("1% Low 帧率", " FPS", a.fps1PercentLow(), b.fps1PercentLow(), true),
                delta("稳帧评分", " 分", a.stabilityScore(), b.stabilityScore(), true),
                delta("严重卡顿 (BigJank)", " 次", a.bigJankCount(), b.bigJankCount(), false),
                delta("平均功耗", " W", a.avgPowerWatts(), b.avgPowerWatts(), false),
                delta("每瓦能效 (FPS/W)", "", a.fpsPerWatt(), b.fpsPerWatt(), true),
                delta("峰值核心温度", " °C", a.peakCpuTempC(), b.peakCpuTempC(), false),
                delta("温控降频占比", " %", a.throttleTimePercent(), b.throttleTimePercent(), false),
                delta("应用峰值内存 (PSS)", " MB", a.peakAppPssMb(), b.peakAppPssMb(), false)
        );

        StringBuilder headline = new StringBuilder();
        if (!Double.isNaN(a.avgFps()) && !Double.isNaN(b.avgFps())) {
            double df = b.avgFps() - a.avgFps();
            headline.append(String.format("方案 B 较基线 A：平均帧率 %s%.1f FPS", df >= 0 ? "+" : "", df));
        }
        if (!Double.isNaN(a.fps1PercentLow()) && !Double.isNaN(b.fps1PercentLow())) {
            double d1 = b.fps1PercentLow() - a.fps1PercentLow();
            if (!headline.isEmpty()) headline.append(" · ");
            headline.append(String.format("1%% Low %s%.1f FPS", d1 >= 0 ? "+" : "", d1));
        }
        if (!Double.isNaN(a.avgPowerWatts()) && !Double.isNaN(b.avgPowerWatts())) {
            double dp = b.avgPowerWatts() - a.avgPowerWatts();
            if (!headline.isEmpty()) headline.append(" · ");
            headline.append(String.format("功耗 %s%.2f W", dp >= 0 ? "+" : "", dp));
        }
        if (headline.isEmpty()) {
            headline.append("已完成两次录制会话的多维度指标横向对比");
        }
        return new CompareResult(baseline, challenger, a, b, deltas, headline.toString());
    }

    private static MetricDelta delta(String name, String unit, double a, double b, boolean higherIsBetter) {
        if (Double.isNaN(a) || Double.isNaN(b)) {
            return new MetricDelta(name, unit, a, b, Double.NaN, Double.NaN, higherIsBetter, false);
        }
        double diff = round2(b - a);
        double pct = Math.abs(a) > 1e-4 ? round1((diff / Math.abs(a)) * 100.0) : Double.NaN;
        boolean improved = higherIsBetter ? diff > 0.05 : diff < -0.05;
        return new MetricDelta(name, unit, a, b, diff, pct, higherIsBetter, improved);
    }

    private static double computeStabilityScore(double avgFps, double low1, double fpsVar,
                                                int bigJanks, double throttlePct) {
        if (Double.isNaN(avgFps) || avgFps <= 0) {
            // 鸿蒙等无 FPS 场景按温控稳定性评估
            return Math.max(40.0, 92.0 - throttlePct * 0.4);
        }
        double ratio = (!Double.isNaN(low1) && avgFps > 0) ? Math.min(1.0, low1 / avgFps) : 0.85;
        double score = 100.0 * (0.55 + 0.45 * ratio);
        if (!Double.isNaN(fpsVar)) {
            score -= Math.min(18.0, Math.sqrt(Math.max(0.0, fpsVar)) * 1.1);
        }
        score -= Math.min(20.0, bigJanks * 2.5);
        score -= Math.min(10.0, throttlePct * 0.15);
        return Math.max(0.0, Math.min(100.0, score));
    }

    private static String computeGrade(double score, double avgFps, double low1, double peakTemp) {
        if (Double.isNaN(avgFps)) {
            return score >= 85 ? "A" : "B";
        }
        if (score >= 93 && (Double.isNaN(peakTemp) || peakTemp < 52)) return "S+";
        if (score >= 86) return "S";
        if (score >= 76) return "A";
        if (score >= 62) return "B";
        return "C";
    }

    private static String buildVerdict(double avgFps, double low1, double fpsPerWatt,
                                       double peakTemp, int throttleEvents, int jank, int bigJank) {
        List<String> parts = new ArrayList<>();
        if (!Double.isNaN(avgFps)) {
            String fluency = (!Double.isNaN(low1) && low1 / Math.max(1, avgFps) >= 0.82 && bigJank <= 2)
                    ? "稳帧表现优秀" : (bigJank >= 6 ? "存在明显掉帧卡顿" : "帧率偶有波动");
            parts.add(fluency + String.format("（均帧 %.1f · 1%% Low %.1f FPS）", avgFps, Double.isNaN(low1) ? avgFps : low1));
        }
        if (!Double.isNaN(fpsPerWatt)) {
            parts.add(String.format("能效 %.1f FPS/W", fpsPerWatt));
        }
        if (throttleEvents > 0) {
            parts.add("触发 " + throttleEvents + " 次温控降频");
        } else if (!Double.isNaN(peakTemp)) {
            parts.add(String.format("峰值核心 %.1f°C · 未锁频", peakTemp));
        }
        if (jank > 0 || bigJank > 0) {
            parts.add("Jank " + jank + " / BigJank " + bigJank);
        }
        return parts.isEmpty() ? "已完成全维度硬件遥测录制" : String.join(" · ", parts);
    }

    private static double round1(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? Double.NaN : Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? Double.NaN : Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? Double.NaN : Math.round(v * 1000.0) / 1000.0;
    }
}
