package com.hnscrcpy.ui;

import javafx.application.Platform;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Sensei / Linear 风格高对比自适应实时曲线图：
 * 支持暗黑 / 极光双主题实时切换、三次贝塞尔平滑插值、最新采样点微光锚点与 120 点滚动历史。
 */
public final class RealtimeChartCanvas extends StackPane {

    public record SeriesSpec(String label, Color color, String unit) {
    }

    private static final int MAX_POINTS = 120;

    private final Canvas canvas = new Canvas(340, 162);
    private final String title;
    private final double minY;
    private final double maxY;
    private final boolean autoMax;
    private final List<SeriesSpec> specs;
    private final List<Deque<Double>> buffers = new ArrayList<>();

    public RealtimeChartCanvas(String title, double minY, double maxY, boolean autoMax,
                               SeriesSpec... seriesSpecs) {
        this.title = title;
        this.minY = minY;
        this.maxY = maxY;
        this.autoMax = autoMax;
        this.specs = List.of(seriesSpecs);
        for (int i = 0; i < specs.size(); i++) {
            buffers.add(new ArrayDeque<>(MAX_POINTS + 1));
        }

        getChildren().add(canvas);
        getStyleClass().add("wb-card");
        setMinSize(0, 172);
        setPrefSize(0, 182);
        setMaxWidth(Double.MAX_VALUE);

        WorkbenchStyles.addThemeListener(dark -> Platform.runLater(this::redraw));
        redraw();
    }

    @Override
    protected double computeMinWidth(double height) {
        return 0;
    }

    @Override
    protected double computePrefWidth(double height) {
        return 260;
    }

    @Override
    protected void layoutChildren() {
        var ins = getInsets();
        double availW = Math.max(120, getWidth() - ins.getLeft() - ins.getRight());
        double availH = Math.max(110, getHeight() - ins.getTop() - ins.getBottom());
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
        redraw();
    }

    public void clear() {
        for (Deque<Double> buf : buffers) {
            buf.clear();
        }
        redraw();
    }

    private void redraw() {
        boolean dark = WorkbenchStyles.isDark();
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        GraphicsContext gc = canvas.getGraphicsContext2D();
        gc.clearRect(0, 0, w, h);

        double padL = 32;
        double padR = 10;
        double padT = 42;
        double padB = 10;
        double plotW = Math.max(40, w - padL - padR);
        double plotH = Math.max(40, h - padT - padB);

        // 第一行：标题
        gc.setFont(Font.font("System", FontWeight.BOLD, 12.5));
        gc.setFill(dark ? Color.web("#f1f5f9") : Color.web("#0f172a"));
        gc.fillText(title, 2, 13);

        // 第二行：实时图例胶囊
        Font legendFont = Font.font("System", FontWeight.SEMI_BOLD, 11);
        gc.setFont(legendFont);
        double lx = 2;
        for (int i = 0; i < specs.size(); i++) {
            SeriesSpec s = specs.get(i);
            Double last = buffers.get(i).peekLast();
            String txt = s.label() + " " + (last == null || Double.isNaN(last) || last < 0
                    ? "—" : String.format("%.1f%s", last, s.unit()));
            gc.setFill(s.color());
            gc.fillOval(lx, 22, 7, 7);
            gc.setFill(dark ? Color.web("#94a3b8") : Color.web("#475569"));
            gc.fillText(txt, lx + 11, 29);
            lx += measureWidth(txt, legendFont) + 22;
        }

        double effMax = maxY;
        if (autoMax) {
            for (Deque<Double> buf : buffers) {
                for (Double v : buf) {
                    if (v != null && !Double.isNaN(v) && v > effMax) {
                        effMax = Math.ceil(v / 10.0) * 10.0;
                    }
                }
            }
        }

        // 细微水平参考线与纵轴刻度
        gc.setStroke(dark ? Color.web("#1e2638") : Color.web("#eef2f7"));
        gc.setLineWidth(1.0);
        gc.setFont(Font.font("SF Mono", 9.5));
        gc.setFill(dark ? Color.web("#52607a") : Color.web("#94a3b8"));
        int ticks = 4;
        for (int i = 0; i <= ticks; i++) {
            double frac = (double) i / ticks;
            double y = padT + plotH * (1.0 - frac);
            gc.strokeLine(padL, y, padL + plotW, y);
            double val = minY + (effMax - minY) * frac;
            gc.fillText(String.format("%.0f", val), 2, y + 3);
        }

        // 逐条绘制平滑贝塞尔曲线 + 柔光渐变面积 + 最新点微光圆环
        for (int sIdx = 0; sIdx < specs.size(); sIdx++) {
            Deque<Double> buf = buffers.get(sIdx);
            if (buf.size() < 2) {
                continue;
            }
            SeriesSpec spec = specs.get(sIdx);
            List<Double> pts = new ArrayList<>(buf);
            int n = pts.size();
            double stepX = plotW / Math.max(1, MAX_POINTS - 1);
            double startX = padL + plotW - (n - 1) * stepX;

            List<double[]> valid = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                double v = pts.get(i);
                if (Double.isNaN(v) || v < 0) {
                    continue;
                }
                double clamped = Math.max(minY, Math.min(effMax, v));
                double norm = (clamped - minY) / Math.max(1e-6, effMax - minY);
                double x = startX + i * stepX;
                double y = padT + plotH * (1.0 - norm);
                valid.add(new double[]{x, y});
            }
            if (valid.size() < 2) {
                continue;
            }

            double topAlpha = dark ? 0.28 : 0.20;
            LinearGradient fill = new LinearGradient(
                    0, padT, 0, padT + plotH, false, CycleMethod.NO_CYCLE,
                    new Stop(0, Color.color(spec.color().getRed(), spec.color().getGreen(), spec.color().getBlue(), topAlpha)),
                    new Stop(1, Color.color(spec.color().getRed(), spec.color().getGreen(), spec.color().getBlue(), 0.01)));
            gc.setFill(fill);
            gc.beginPath();
            gc.moveTo(valid.get(0)[0], padT + plotH);
            gc.lineTo(valid.get(0)[0], valid.get(0)[1]);
            traceSmoothCurve(gc, valid, padT, padT + plotH);
            gc.lineTo(valid.get(valid.size() - 1)[0], padT + plotH);
            gc.closePath();
            gc.fill();

            gc.setStroke(spec.color());
            gc.setLineWidth(2.15);
            gc.beginPath();
            gc.moveTo(valid.get(0)[0], valid.get(0)[1]);
            traceSmoothCurve(gc, valid, padT, padT + plotH);
            gc.stroke();

            // 最新采样点发光锚点
            double[] tip = valid.get(valid.size() - 1);
            gc.setFill(Color.color(spec.color().getRed(), spec.color().getGreen(), spec.color().getBlue(), 0.28));
            gc.fillOval(tip[0] - 5.5, tip[1] - 5.5, 11, 11);
            gc.setFill(spec.color());
            gc.fillOval(tip[0] - 2.6, tip[1] - 2.6, 5.2, 5.2);
        }
    }

    private static void traceSmoothCurve(GraphicsContext gc, List<double[]> pts, double minY, double maxY) {
        int n = pts.size();
        for (int i = 0; i < n - 1; i++) {
            double[] p0 = pts.get(Math.max(0, i - 1));
            double[] p1 = pts.get(i);
            double[] p2 = pts.get(i + 1);
            double[] p3 = pts.get(Math.min(n - 1, i + 2));

            double cp1x = p1[0] + (p2[0] - p0[0]) / 6.0;
            double cp1y = clamp(p1[1] + (p2[1] - p0[1]) / 6.0, minY, maxY);
            double cp2x = p2[0] - (p3[0] - p1[0]) / 6.0;
            double cp2y = clamp(p2[1] - (p3[1] - p1[1]) / 6.0, minY, maxY);
            gc.bezierCurveTo(cp1x, cp1y, cp2x, cp2y, p2[0], p2[1]);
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
