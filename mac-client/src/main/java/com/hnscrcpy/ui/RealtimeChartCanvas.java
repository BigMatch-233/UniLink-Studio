package com.hnscrcpy.ui;

import javafx.application.Platform;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Orion 风格流光分层实时曲线画布：
 * <ul>
 *   <li>Catmull-Rom 三次贝塞尔平滑插值 + 多层霓虹柔光描边 + 半透明渐变流光面积填充；</li>
 *   <li>极细垂直虚线时间网格 + 实时滚动时间戳 + 右下角极简图例；</li>
 *   <li>高对比悬浮深色数值胶囊（自动避让防重叠）+ 鼠标悬停十字准星即时读数；</li>
 *   <li>严格有界布局高度，暗黑（Orion Obsidian）与浅色（Porcelain Light）双主题无缝自适应。</li>
 * </ul>
 */
public final class RealtimeChartCanvas extends StackPane {

    public record SeriesSpec(String label, Color color, Color glowColor, String unit,
                             double minY, double maxY, boolean showPeakCallout) {
        public SeriesSpec(String label, Color color, String unit) {
            this(label, color, color, unit, 0, 100, false);
        }
    }

    private static final int MAX_POINTS = 72;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Canvas canvas = new Canvas(680, 240);
    private final String title;
    private final boolean embedded;
    private final List<SeriesSpec> specs;
    private final List<Deque<Double>> buffers = new ArrayList<>();
    private final Deque<LocalTime> timestamps = new ArrayDeque<>(MAX_POINTS + 1);

    private String rightBadgeText = "";
    private double hoverX = -1;

    public RealtimeChartCanvas(String title, double minY, double maxY, boolean autoMax,
                               SeriesSpec... seriesSpecs) {
        this(title, false, seriesSpecs);
    }

    public RealtimeChartCanvas(String title, boolean embedded, SeriesSpec... seriesSpecs) {
        this.title = title == null ? "" : title;
        this.embedded = embedded;
        this.specs = List.of(seriesSpecs);
        for (int i = 0; i < specs.size(); i++) {
            buffers.add(new ArrayDeque<>(MAX_POINTS + 1));
        }

        getChildren().add(canvas);
        if (!embedded) {
            getStyleClass().add("wb-card");
        }
        setMinSize(0, embedded ? 228 : 196);
        setPrefSize(0, embedded ? 248 : 212);
        setMaxHeight(embedded ? 268 : 230);
        setMaxWidth(Double.MAX_VALUE);

        canvas.setOnMouseMoved(e -> {
            hoverX = e.getX();
            redraw();
        });
        canvas.setOnMouseExited(e -> {
            if (hoverX >= 0) {
                hoverX = -1;
                redraw();
            }
        });

        WorkbenchStyles.addThemeListener(dark -> Platform.runLater(this::redraw));
        redraw();
    }

    public void setRightBadgeText(String text) {
        String next = text == null ? "" : text.trim();
        if (!next.equals(this.rightBadgeText)) {
            this.rightBadgeText = next;
            redraw();
        }
    }

    @Override
    protected double computeMinWidth(double height) {
        return 0;
    }

    @Override
    protected double computePrefWidth(double height) {
        return 360;
    }

    @Override
    protected void layoutChildren() {
        var ins = getInsets();
        double availW = Math.max(160, getWidth() - ins.getLeft() - ins.getRight());
        double availH = Math.max(140, getHeight() - ins.getTop() - ins.getBottom());
        boolean resized = Math.abs(canvas.getWidth() - availW) > 0.5
                || Math.abs(canvas.getHeight() - availH) > 0.5;
        if (resized) {
            canvas.setWidth(availW);
            canvas.setHeight(availH);
        }
        canvas.relocate(ins.getLeft(), ins.getTop());
        if (resized) {
            redraw();
        }
    }

    public void push(double... values) {
        for (int i = 0; i < specs.size(); i++) {
            double v = i < values.length ? values[i] : Double.NaN;
            Deque<Double> buf = buffers.get(i);
            buf.addLast(v);
            while (buf.size() > MAX_POINTS) {
                buf.removeFirst();
            }
        }
        timestamps.addLast(LocalTime.now());
        while (timestamps.size() > MAX_POINTS) {
            timestamps.removeFirst();
        }
        redraw();
    }

    public void clear() {
        for (Deque<Double> buf : buffers) {
            buf.clear();
        }
        timestamps.clear();
        rightBadgeText = "";
        hoverX = -1;
        redraw();
    }

    private void redraw() {
        boolean dark = WorkbenchStyles.isDark();
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        GraphicsContext gc = canvas.getGraphicsContext2D();
        gc.clearRect(0, 0, w, h);

        double padL = 10;
        double padR = 12;
        double padT = title.isEmpty() ? 24 : 36;
        double padB = 44; // 留出底部时间戳 + 极简图例空间
        double plotW = Math.max(80, w - padL - padR);
        double plotH = Math.max(80, h - padT - padB);
        double baseY = padT + plotH;

        if (!title.isEmpty()) {
            gc.setFont(Font.font("System", FontWeight.BOLD, 12.5));
            gc.setFill(dark ? Color.web("#f1f5f9") : Color.web("#0f172a"));
            gc.fillText(title, padL, 14);
        }

        // 1. 垂直虚线时间参考线（5 列，复刻 Orion 质感）
        int vLines = 4; // 5 条线: 0..4
        gc.save();
        gc.setStroke(dark ? Color.web("#1c2231") : Color.web("#e5e9f2"));
        gc.setLineWidth(1.0);
        gc.setLineDashes(3, 5);
        for (int i = 0; i <= vLines; i++) {
            double x = Math.round(padL + plotW * i / (double) vLines) + 0.5;
            gc.strokeLine(x, padT, x, baseY);
        }
        gc.restore();

        // 2. 底部极细基线
        gc.setStroke(dark ? Color.web("#1f2536") : Color.web("#dfe5f0"));
        gc.setLineWidth(1.0);
        gc.strokeLine(padL, Math.round(baseY) + 0.5, padL + plotW, Math.round(baseY) + 0.5);

        // 3. 底部时间刻度
        drawTimeAxis(gc, dark, padL, plotW, baseY + 15, vLines);

        // 4. 逐条绘制流光面积 + 多层柔光描边
        int sampleCount = timestamps.size();
        List<List<SamplePt>> allPoints = new ArrayList<>(specs.size());
        for (int sIdx = 0; sIdx < specs.size(); sIdx++) {
            List<SamplePt> pts = computeSeriesPoints(sIdx, padL, padT, plotW, plotH);
            allPoints.add(pts);
            if (pts.size() >= 2) {
                drawOrionSeries(gc, dark, specs.get(sIdx), pts, padT, baseY);
            }
        }

        // 若尚无数据，绘制柔和占位提示
        if (sampleCount < 2) {
            gc.setFont(Font.font("System", FontWeight.NORMAL, 12));
            String hint = sampleCount == 0 ? "连接设备后将呈现实时流光遥测曲线…" : "正在采集首帧遥测数据…";
            double tw = measureWidth(hint, gc.getFont());
            gc.setFill(dark ? Color.web("#525e75") : Color.web("#94a3b8"));
            gc.fillText(hint, padL + (plotW - tw) / 2.0, padT + plotH * 0.52);
        } else {
            // 5. 悬浮深色数值胶囊（自动防重叠避让）
            drawCallouts(gc, dark, allPoints, padL, padR, padT, plotW, baseY);

            // 6. 鼠标悬停十字准星与精确读数
            if (hoverX >= padL && hoverX <= padL + plotW) {
                drawHoverCrosshair(gc, dark, allPoints, padL, padT, plotW, baseY);
            }
        }

        // 7. 右下角极简图例（Orion 风格方形色块）
        drawBottomLegend(gc, dark, padL + plotW, h - 7);
    }

    private record SamplePt(int sampleIndex, double x, double y, double rawValue) {
    }

    private List<SamplePt> computeSeriesPoints(int sIdx, double padL, double padT, double plotW, double plotH) {
        Deque<Double> buf = buffers.get(sIdx);
        if (buf.isEmpty()) {
            return List.of();
        }
        SeriesSpec spec = specs.get(sIdx);
        List<Double> vals = new ArrayList<>(buf);
        int n = vals.size();

        double effMin = spec.minY();
        double effMax = spec.maxY();
        for (Double v : vals) {
            if (v != null && !Double.isNaN(v) && v > effMax) {
                effMax = Math.ceil(v / 10.0) * 10.0;
            }
        }

        double stepX = plotW / Math.max(1, MAX_POINTS - 1);
        double startX = padL + plotW - (n - 1) * stepX;

        List<SamplePt> pts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double v = vals.get(i);
            if (Double.isNaN(v) || v < 0) {
                continue;
            }
            double clamped = clamp(v, effMin, effMax);
            double norm = (clamped - effMin) / Math.max(1e-6, effMax - effMin);
            // 保留顶部 12% 给悬浮胶囊、底部 4% 给曲线呼吸感
            double usableH = plotH * 0.84;
            double y = padT + plotH * 0.12 + usableH * (1.0 - norm);
            double x = startX + i * stepX;
            pts.add(new SamplePt(i, x, y, v));
        }
        return pts;
    }

    private void drawOrionSeries(GraphicsContext gc, boolean dark, SeriesSpec spec,
                                 List<SamplePt> pts, double padT, double baseY) {
        Color c = spec.color();
        Color glow = spec.glowColor();

        // 找到该系列最高点，让渐变从最高点顺滑消散到底部
        double topY = baseY;
        for (SamplePt p : pts) {
            if (p.y() < topY) {
                topY = p.y();
            }
        }
        double gradTop = Math.max(padT, topY - 8);

        double a0 = dark ? 0.36 : 0.22;
        double a1 = dark ? 0.14 : 0.08;
        LinearGradient areaFill = new LinearGradient(
                0, gradTop, 0, baseY, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.color(c.getRed(), c.getGreen(), c.getBlue(), a0)),
                new Stop(0.55, Color.color(glow.getRed(), glow.getGreen(), glow.getBlue(), a1)),
                new Stop(1.0, Color.color(glow.getRed(), glow.getGreen(), glow.getBlue(), 0.0)));

        gc.setFill(areaFill);
        gc.beginPath();
        gc.moveTo(pts.get(0).x(), baseY);
        gc.lineTo(pts.get(0).x(), pts.get(0).y());
        traceSmoothCurve(gc, pts, padT + 4, baseY - 1);
        gc.lineTo(pts.get(pts.size() - 1).x(), baseY);
        gc.closePath();
        gc.fill();

        gc.setLineCap(StrokeLineCap.ROUND);
        gc.setLineJoin(StrokeLineJoin.ROUND);

        // 暗黑模式下叠加两层霓虹光晕，营造 Orion 发光丝带感
        if (dark) {
            gc.setStroke(Color.color(glow.getRed(), glow.getGreen(), glow.getBlue(), 0.14));
            gc.setLineWidth(7.5);
            strokeSeriesPath(gc, pts, padT + 4, baseY - 1);

            gc.setStroke(Color.color(glow.getRed(), glow.getGreen(), glow.getBlue(), 0.28));
            gc.setLineWidth(4.0);
            strokeSeriesPath(gc, pts, padT + 4, baseY - 1);
        }

        // 核心高清主曲线（横向微渐变）
        LinearGradient lineGrad = new LinearGradient(
                pts.get(0).x(), 0, pts.get(pts.size() - 1).x(), 0, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, glow),
                new Stop(1.0, c));
        gc.setStroke(lineGrad);
        gc.setLineWidth(2.2);
        strokeSeriesPath(gc, pts, padT + 4, baseY - 1);

        // 右端最新采样点微光圆环
        SamplePt tip = pts.get(pts.size() - 1);
        gc.setFill(Color.color(c.getRed(), c.getGreen(), c.getBlue(), dark ? 0.30 : 0.22));
        gc.fillOval(tip.x() - 6.0, tip.y() - 6.0, 12.0, 12.0);
        gc.setFill(c);
        gc.fillOval(tip.x() - 3.0, tip.y() - 3.0, 6.0, 6.0);
    }

    private void drawCallouts(GraphicsContext gc, boolean dark, List<List<SamplePt>> allPoints,
                              double padL, double padR, double padT, double plotW, double baseY) {
        List<double[]> placedBoxes = new ArrayList<>();
        Font pillFont = Font.font("SF Mono", FontWeight.BOLD, 10.5);

        // 1. 先放最右侧 FPS/刷新率锚点胶囊（复刻 Orion 右侧 "120 FPS"）
        if (!rightBadgeText.isEmpty()) {
            double anchorY = baseY - (baseY - padT) * 0.45;
            for (int i = allPoints.size() - 1; i >= 0; i--) {
                List<SamplePt> pts = allPoints.get(i);
                if (!pts.isEmpty()) {
                    anchorY = pts.get(pts.size() - 1).y();
                    break;
                }
            }
            double[] box = drawValuePill(gc, dark, rightBadgeText, pillFont,
                    padL + plotW - 4, anchorY - 14, padL, padL + plotW, padT, placedBoxes, true);
            if (box != null) {
                placedBoxes.add(box);
            }
        }

        // 2. 为标记 showPeakCallout 的系列绘制峰值光点 + 悬浮数值胶囊
        for (int sIdx = specs.size() - 1; sIdx >= 0; sIdx--) {
            SeriesSpec spec = specs.get(sIdx);
            if (!spec.showPeakCallout()) {
                continue;
            }
            List<SamplePt> pts = allPoints.get(sIdx);
            if (pts.size() < 4) {
                continue;
            }
            // 在中间 12%..88% 区间内找局部峰值，位置更居中舒展
            int lo = Math.max(0, (int) (pts.size() * 0.10));
            int hi = Math.max(lo + 1, (int) (pts.size() * 0.88));
            SamplePt peak = pts.get(lo);
            for (int i = lo + 1; i < hi; i++) {
                if (pts.get(i).rawValue() >= peak.rawValue()) {
                    peak = pts.get(i);
                }
            }

            String text = String.format("%.1f%s", peak.rawValue(), spec.unit());
            double[] box = drawValuePill(gc, dark, text, pillFont,
                    peak.x(), peak.y() - 16, padL, padL + plotW, padT, placedBoxes, false);
            if (box != null) {
                placedBoxes.add(box);
                // 峰值高光圆点
                Color c = spec.color();
                gc.setFill(Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.30));
                gc.fillOval(peak.x() - 7, peak.y() - 7, 14, 14);
                gc.setFill(dark ? Color.web("#0c0f18") : Color.WHITE);
                gc.fillOval(peak.x() - 4.3, peak.y() - 4.3, 8.6, 8.6);
                gc.setFill(c);
                gc.fillOval(peak.x() - 2.9, peak.y() - 2.9, 5.8, 5.8);
            }
        }
    }

    private double[] drawValuePill(GraphicsContext gc, boolean dark, String text, Font font,
                                   double centerX, double anchorBottomY,
                                   double minX, double maxX, double minY,
                                   List<double[]> placed, boolean alignRight) {
        double tw = measureWidth(text, font);
        double pillW = tw + 16;
        double pillH = 21;
        double px = alignRight ? (centerX - pillW) : (centerX - pillW / 2.0);
        px = clamp(px, minX + 2, maxX - pillW - 2);
        double py = Math.max(minY - 14, anchorBottomY - pillH);

        // 与已放置胶囊做简易碰撞检测，避免重叠
        for (double[] other : placed) {
            if (px < other[2] + 6 && px + pillW + 6 > other[0]
                    && py < other[3] + 4 && py + pillH + 4 > other[1]) {
                // 尝试上移或左右偏移
                double shiftedY = other[1] - pillH - 6;
                if (shiftedY >= minY - 16) {
                    py = shiftedY;
                } else {
                    return null;
                }
            }
        }

        gc.setFill(dark ? Color.web("#0c0f18", 0.94) : Color.web("#ffffff", 0.96));
        gc.fillRoundRect(px, py, pillW, pillH, 8, 8);
        gc.setStroke(dark ? Color.web("#2a3248") : Color.web("#d4dce8"));
        gc.setLineWidth(1.0);
        gc.strokeRoundRect(px + 0.5, py + 0.5, pillW - 1, pillH - 1, 8, 8);

        gc.setFont(font);
        gc.setFill(dark ? Color.web("#f8fafc") : Color.web("#0f172a"));
        gc.fillText(text, px + 8, py + 14.5);
        return new double[]{px, py, px + pillW, py + pillH};
    }

    private void drawHoverCrosshair(GraphicsContext gc, boolean dark, List<List<SamplePt>> allPoints,
                                    double padL, double padT, double plotW, double baseY) {
        int n = timestamps.size();
        if (n < 2) {
            return;
        }
        double stepX = plotW / Math.max(1, MAX_POINTS - 1);
        double startX = padL + plotW - (n - 1) * stepX;
        int idx = (int) Math.round((hoverX - startX) / stepX);
        if (idx < 0 || idx >= n) {
            return;
        }
        double snapX = startX + idx * stepX;

        gc.save();
        gc.setStroke(dark ? Color.web("#475569", 0.75) : Color.web("#94a3b8", 0.75));
        gc.setLineWidth(1.0);
        gc.setLineDashes(2, 3);
        gc.strokeLine(snapX, padT, snapX, baseY);
        gc.restore();

        List<LocalTime> times = new ArrayList<>(timestamps);
        StringBuilder tip = new StringBuilder(TIME_FMT.format(times.get(idx)));
        for (int sIdx = 0; sIdx < specs.size(); sIdx++) {
            SeriesSpec spec = specs.get(sIdx);
            for (SamplePt p : allPoints.get(sIdx)) {
                if (p.sampleIndex() == idx) {
                    gc.setFill(spec.color());
                    gc.fillOval(p.x() - 4, p.y() - 4, 8, 8);
                    gc.setStroke(dark ? Color.web("#0a0b0f") : Color.WHITE);
                    gc.setLineWidth(1.5);
                    gc.strokeOval(p.x() - 4, p.y() - 4, 8, 8);
                    tip.append("  ·  ").append(spec.label()).append(" ")
                            .append(String.format("%.1f%s", p.rawValue(), spec.unit()));
                    break;
                }
            }
        }

        Font f = Font.font("SF Mono", FontWeight.SEMI_BOLD, 10.5);
        String text = tip.toString();
        double tw = measureWidth(text, f);
        double bx = clamp(snapX - tw / 2.0 - 10, padL + 4, padL + plotW - tw - 24);
        double by = padT - 18;
        gc.setFill(dark ? Color.web("#111522", 0.96) : Color.web("#ffffff", 0.96));
        gc.fillRoundRect(bx, by, tw + 18, 22, 8, 8);
        gc.setStroke(dark ? Color.web("#6366f1", 0.55) : Color.web("#818cf8", 0.65));
        gc.setLineWidth(1.0);
        gc.strokeRoundRect(bx + 0.5, by + 0.5, tw + 17, 21, 8, 8);
        gc.setFont(f);
        gc.setFill(dark ? Color.web("#f8fafc") : Color.web("#0f172a"));
        gc.fillText(text, bx + 9, by + 14.5);
    }

    private void drawTimeAxis(GraphicsContext gc, boolean dark, double padL, double plotW, double y, int vLines) {
        Font timeFont = Font.font("SF Mono", FontWeight.NORMAL, 10);
        gc.setFont(timeFont);
        gc.setFill(dark ? Color.web("#59647a") : Color.web("#8a94a6"));

        List<LocalTime> times = new ArrayList<>(timestamps);
        LocalTime now = times.isEmpty() ? LocalTime.now() : times.get(times.size() - 1);
        int n = times.size();

        for (int i = 0; i <= vLines; i++) {
            double frac = i / (double) vLines;
            double x = padL + plotW * frac;
            LocalTime t;
            if (n >= 2) {
                int slot = (int) Math.round(frac * (MAX_POINTS - 1));
                int offsetFromStart = slot - (MAX_POINTS - n);
                if (offsetFromStart >= 0 && offsetFromStart < n) {
                    t = times.get(offsetFromStart);
                } else {
                    long secBack = Math.max(1, (long) Math.round((MAX_POINTS - 1 - slot) * 0.5));
                    t = now.minusSeconds(secBack);
                }
            } else {
                t = now.minusSeconds((long) (vLines - i) * 15L);
            }
            String lbl = TIME_FMT.format(t);
            double tw = measureWidth(lbl, timeFont);
            double drawX = i == 0 ? x : (i == vLines ? x - tw : x - tw / 2.0);
            gc.fillText(lbl, drawX, y);
        }
    }

    private void drawBottomLegend(GraphicsContext gc, boolean dark, double rightX, double y) {
        Font legendFont = Font.font("System", FontWeight.SEMI_BOLD, 11);
        gc.setFont(legendFont);

        double curX = rightX;
        for (int i = specs.size() - 1; i >= 0; i--) {
            SeriesSpec s = specs.get(i);
            Double last = buffers.get(i).peekLast();
            String valStr = (last == null || Double.isNaN(last) || last < 0)
                    ? "" : " " + String.format("%.1f%s", last, s.unit());
            String txt = s.label() + valStr;
            double tw = measureWidth(txt, legendFont);
            curX -= tw;
            gc.setFill(dark ? Color.web("#8a94a6") : Color.web("#475569"));
            gc.fillText(txt, curX, y);

            curX -= 13;
            gc.setFill(s.color());
            gc.fillRoundRect(curX, y - 8, 8, 8, 2.5, 2.5);
            curX -= 16;
        }
    }

    private static void strokeSeriesPath(GraphicsContext gc, List<SamplePt> pts, double minY, double maxY) {
        gc.beginPath();
        gc.moveTo(pts.get(0).x(), pts.get(0).y());
        traceSmoothCurve(gc, pts, minY, maxY);
        gc.stroke();
    }

    private static void traceSmoothCurve(GraphicsContext gc, List<SamplePt> pts, double minY, double maxY) {
        int n = pts.size();
        for (int i = 0; i < n - 1; i++) {
            SamplePt p0 = pts.get(Math.max(0, i - 1));
            SamplePt p1 = pts.get(i);
            SamplePt p2 = pts.get(i + 1);
            SamplePt p3 = pts.get(Math.min(n - 1, i + 2));

            double cp1x = p1.x() + (p2.x() - p0.x()) / 6.0;
            double cp1y = clamp(p1.y() + (p2.y() - p0.y()) / 6.0, minY, maxY);
            double cp2x = p2.x() - (p3.x() - p1.x()) / 6.0;
            double cp2y = clamp(p2.y() - (p3.y() - p1.y()) / 6.0, minY, maxY);
            gc.bezierCurveTo(cp1x, cp1y, cp2x, cp2y, p2.x(), p2.y());
        }
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double measureWidth(String text, Font font) {
        Text t = new Text(text);
        t.setFont(font);
        return t.getLayoutBounds().getWidth();
    }
}
