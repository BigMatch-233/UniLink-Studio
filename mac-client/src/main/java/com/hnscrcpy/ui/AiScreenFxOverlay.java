package com.hnscrcpy.ui;

import javafx.animation.AnimationTimer;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 实时手机画面 AI 光效叠层（Apple Intelligence / VisionOS 风格）：
 * - 视觉扫描（截屏/控件树）：流光圆角边缘 + 自上而下极光扫光线 + 顶部磨砂胶囊
 * - 点击/长按：目标精准双环扩散涟漪 + 光点准星 + 微型磨砂浮标
 * - 滑动手势：靛蓝→冰青发光彗星滑动轨迹
 * - 输入文本：翡翠青磨砂粘贴提示胶囊
 * mouseTransparent = true（绝不拦截鼠标点击），无动画时自动停止 AnimationTimer（空闲 0% CPU）。
 */
public final class AiScreenFxOverlay extends Canvas {

    private static final double CORNER_ARC = 22.0;

    private long scanStartNs = 0;
    private long scanDurationNs = 1_350_000_000L;
    private String scanLabel = "✦ 视觉扫描中…";

    private long auraUntilNs = 0;
    private boolean auraActionStyle = false;

    private long toastStartNs = 0;
    private long toastDurationNs = 1_500_000_000L;
    private String toastText = "";

    private static final class TapRipple {
        final double nx, ny; // 归一化坐标 0..1
        final String label;
        final long startNs;
        final long durationNs = 900_000_000L;

        TapRipple(double nx, double ny, String label, long startNs) {
            this.nx = nx;
            this.ny = ny;
            this.label = label;
            this.startNs = startNs;
        }
    }

    private static final class SwipeTrail {
        final double nx1, ny1, nx2, ny2;
        final long startNs;
        final long durationNs = 750_000_000L;

        SwipeTrail(double nx1, double ny1, double nx2, double ny2, long startNs) {
            this.nx1 = nx1;
            this.ny1 = ny1;
            this.nx2 = nx2;
            this.ny2 = ny2;
            this.startNs = startNs;
        }
    }

    private final List<TapRipple> ripples = new ArrayList<>();
    private final List<SwipeTrail> swipes = new ArrayList<>();
    private boolean timerRunning = false;

    private final AnimationTimer timer = new AnimationTimer() {
        @Override
        public void handle(long now) {
            if (!renderFrame(now)) {
                stop();
                timerRunning = false;
                clearCanvas();
            }
        }
    };

    public AiScreenFxOverlay() {
        setMouseTransparent(true);
        setPickOnBounds(false);
    }

    public void triggerScan(String label) {
        long now = System.nanoTime();
        this.scanStartNs = now;
        this.scanLabel = (label == null || label.isBlank()) ? "✦ 视觉扫描中…" : label;
        this.auraUntilNs = Math.max(auraUntilNs, now + scanDurationNs + 250_000_000L);
        this.auraActionStyle = false;
        ensureRunning();
    }

    public void triggerTap(double physX, double physY, int devW, int devH, String label) {
        long now = System.nanoTime();
        double nx = clamp01(devW > 0 ? physX / devW : 0.5);
        double ny = clamp01(devH > 0 ? physY / devH : 0.5);
        ripples.add(new TapRipple(nx, ny, label == null ? "✦ 点击" : label, now));
        this.auraUntilNs = Math.max(auraUntilNs, now + 1_100_000_000L);
        this.auraActionStyle = true;
        ensureRunning();
    }

    public void triggerSwipe(double x1, double y1, double x2, double y2, int devW, int devH) {
        long now = System.nanoTime();
        double w = devW > 0 ? devW : 1080.0;
        double h = devH > 0 ? devH : 2400.0;
        swipes.add(new SwipeTrail(clamp01(x1 / w), clamp01(y1 / h), clamp01(x2 / w), clamp01(y2 / h), now));
        this.auraUntilNs = Math.max(auraUntilNs, now + 950_000_000L);
        this.auraActionStyle = true;
        ensureRunning();
    }

    public void triggerInputToast(String text) {
        long now = System.nanoTime();
        String shortTxt = text == null ? "" : (text.length() > 16 ? text.substring(0, 16) + "…" : text);
        this.toastText = "✦ 粘贴输入「" + shortTxt + "」";
        this.toastStartNs = now;
        this.auraUntilNs = Math.max(auraUntilNs, now + 1_500_000_000L);
        this.auraActionStyle = true;
        ensureRunning();
    }

    public void stopAll() {
        scanStartNs = 0;
        auraUntilNs = 0;
        toastStartNs = 0;
        ripples.clear();
        swipes.clear();
        if (timerRunning) {
            timer.stop();
            timerRunning = false;
        }
        clearCanvas();
    }

    private void ensureRunning() {
        if (!timerRunning) {
            timerRunning = true;
            timer.start();
        }
    }

    private void clearCanvas() {
        double w = getWidth();
        double h = getHeight();
        if (w > 0 && h > 0) {
            getGraphicsContext2D().clearRect(0, 0, w, h);
        }
    }

    private boolean renderFrame(long now) {
        double w = getWidth();
        double h = getHeight();
        if (w < 4 || h < 4) return false;
        GraphicsContext g = getGraphicsContext2D();
        g.clearRect(0, 0, w, h);

        boolean active = false;

        // 1. 手机四周 Apple Intelligence 流光边缘
        if (now < auraUntilNs) {
            active = true;
            double remainSec = (auraUntilNs - now) / 1e9;
            double fade = Math.min(1.0, remainSec / 0.35);
            drawPerimeterAura(g, w, h, now, fade, auraActionStyle);
        }

        // 2. 自上而下极光扫光线 + 顶部磨砂胶囊
        if (scanStartNs > 0) {
            double progress = (now - scanStartNs) / (double) scanDurationNs;
            if (progress <= 1.0) {
                active = true;
                drawLaserScan(g, w, h, progress);
            } else {
                scanStartNs = 0;
            }
        }

        // 3. 发光彗星滑动轨迹
        Iterator<SwipeTrail> sit = swipes.iterator();
        while (sit.hasNext()) {
            SwipeTrail s = sit.next();
            double p = (now - s.startNs) / (double) s.durationNs;
            if (p > 1.0) {
                sit.remove();
            } else {
                active = true;
                drawSwipeTrail(g, w, h, s, p);
            }
        }

        // 4. 目标坐标双环扩散涟漪 + 微型磨砂浮标
        Iterator<TapRipple> rit = ripples.iterator();
        while (rit.hasNext()) {
            TapRipple r = rit.next();
            double p = (now - r.startNs) / (double) r.durationNs;
            if (p > 1.0) {
                rit.remove();
            } else {
                active = true;
                drawTapRipple(g, w, h, r, p);
            }
        }

        // 5. 粘贴输入浮标
        if (toastStartNs > 0) {
            double p = (now - toastStartNs) / (double) toastDurationNs;
            if (p <= 1.0) {
                active = true;
                double alpha = p < 0.15 ? p / 0.15 : (p > 0.75 ? (1.0 - p) / 0.25 : 1.0);
                drawFloatingPill(g, w * 0.5, h * 0.14, toastText, alpha, Color.web("#34d399"));
            } else {
                toastStartNs = 0;
            }
        }

        return active;
    }

    private void drawPerimeterAura(GraphicsContext g, double w, double h, long now, double fade, boolean action) {
        double phase = (now / 1.4e9) % 1.0;
        double x0 = Math.cos(phase * Math.PI * 2) * 0.5 + 0.5;
        double y0 = Math.sin(phase * Math.PI * 2) * 0.5 + 0.5;
        LinearGradient grad = action
                ? new LinearGradient(x0, y0, 1 - x0, 1 - y0, true, CycleMethod.NO_CYCLE,
                        new Stop(0.0, Color.rgb(52, 211, 153, 0.85 * fade)),
                        new Stop(0.5, Color.rgb(56, 189, 248, 0.85 * fade)),
                        new Stop(1.0, Color.rgb(99, 102, 241, 0.85 * fade)))
                : new LinearGradient(x0, y0, 1 - x0, 1 - y0, true, CycleMethod.NO_CYCLE,
                        new Stop(0.0, Color.rgb(56, 189, 248, 0.90 * fade)),
                        new Stop(0.5, Color.rgb(99, 102, 241, 0.92 * fade)),
                        new Stop(1.0, Color.rgb(168, 85, 247, 0.90 * fade)));

        // 外柔光层 + 锐利亮边
        g.save();
        g.setStroke(grad);
        g.setGlobalAlpha(0.28 * fade);
        g.setLineWidth(11);
        g.strokeRoundRect(2, 2, w - 4, h - 4, CORNER_ARC, CORNER_ARC);
        g.setGlobalAlpha(0.55 * fade);
        g.setLineWidth(5);
        g.strokeRoundRect(2, 2, w - 4, h - 4, CORNER_ARC, CORNER_ARC);
        g.setGlobalAlpha(0.95 * fade);
        g.setLineWidth(2.2);
        g.strokeRoundRect(1.5, 1.5, w - 3, h - 3, CORNER_ARC, CORNER_ARC);
        g.restore();
    }

    private void drawLaserScan(GraphicsContext g, double w, double h, double p) {
        double ease = p < 0.5 ? 2 * p * p : 1 - Math.pow(-2 * p + 2, 2) / 2;
        double y = 14 + ease * (h - 28);
        double fade = p < 0.08 ? p / 0.08 : (p > 0.88 ? (1.0 - p) / 0.12 : 1.0);
        double trailH = Math.min(72, y);

        g.save();
        // 渐隐极光尾迹
        LinearGradient trail = new LinearGradient(0, y - trailH, 0, y, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(99, 102, 241, 0.0)),
                new Stop(0.65, Color.rgb(56, 189, 248, 0.16 * fade)),
                new Stop(1.0, Color.rgb(56, 189, 248, 0.34 * fade)));
        g.setFill(trail);
        g.fillRect(3, y - trailH, w - 6, trailH);

        // 激光核心线
        LinearGradient lineGrad = new LinearGradient(0, 0, w, 0, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(168, 85, 247, 0.25 * fade)),
                new Stop(0.25, Color.rgb(56, 189, 248, 0.95 * fade)),
                new Stop(0.5, Color.rgb(224, 242, 254, 1.0 * fade)),
                new Stop(0.75, Color.rgb(99, 102, 241, 0.95 * fade)),
                new Stop(1.0, Color.rgb(168, 85, 247, 0.25 * fade)));
        g.setStroke(lineGrad);
        g.setLineWidth(2.6);
        g.strokeLine(4, y, w - 4, y);
        g.restore();

        // 顶部磨砂胶囊
        drawFloatingPill(g, w * 0.5, 26, scanLabel, fade, Color.web("#38bdf8"));
    }

    private void drawTapRipple(GraphicsContext g, double w, double h, TapRipple r, double p) {
        double cx = r.nx * w;
        double cy = r.ny * h;
        double ease = 1 - Math.pow(1 - p, 3);
        double alpha = p < 0.7 ? 1.0 : (1.0 - p) / 0.3;

        g.save();
        // 中心径向柔光
        RadialGradient rg = new RadialGradient(0, 0, cx, cy, 24 + ease * 14, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(56, 189, 248, 0.55 * alpha)),
                new Stop(0.6, Color.rgb(99, 102, 241, 0.22 * alpha)),
                new Stop(1.0, Color.rgb(99, 102, 241, 0.0)));
        g.setFill(rg);
        double rad = 24 + ease * 14;
        g.fillOval(cx - rad, cy - rad, rad * 2, rad * 2);

        // 外扩散环
        double r1 = 8 + ease * 26;
        g.setStroke(Color.rgb(56, 189, 248, 0.85 * (1 - p)));
        g.setLineWidth(2.2);
        g.strokeOval(cx - r1, cy - r1, r1 * 2, r1 * 2);

        // 内精致环
        double r2 = 5 + ease * 14;
        g.setStroke(Color.rgb(165, 180, 252, 0.95 * alpha));
        g.setLineWidth(1.6);
        g.strokeOval(cx - r2, cy - r2, r2 * 2, r2 * 2);

        // 亮点中心
        g.setFill(Color.rgb(224, 242, 254, alpha));
        g.fillOval(cx - 3.5, cy - 3.5, 7, 7);
        g.restore();

        // 微型磨砂浮标（自动避让顶部边缘）
        double pillY = cy > 56 ? cy - 30 : cy + 34;
        drawFloatingPill(g, cx, pillY, r.label, alpha, Color.web("#818cf8"));
    }

    private void drawSwipeTrail(GraphicsContext g, double w, double h, SwipeTrail s, double p) {
        double sx = s.nx1 * w, sy = s.ny1 * h;
        double ex = s.nx2 * w, ey = s.ny2 * h;
        double headT = Math.min(1.0, p / 0.55);
        double tailT = Math.max(0.0, (p - 0.15) / 0.85);
        double fade = p < 0.7 ? 1.0 : (1.0 - p) / 0.3;

        double hx = sx + (ex - sx) * headT;
        double hy = sy + (ey - sy) * headT;
        double tx = sx + (ex - sx) * tailT;
        double ty = sy + (ey - sy) * tailT;

        g.save();
        g.setLineCap(StrokeLineCap.ROUND);
        LinearGradient grad = new LinearGradient(tx, ty, hx, hy, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(99, 102, 241, 0.0)),
                new Stop(0.6, Color.rgb(99, 102, 241, 0.65 * fade)),
                new Stop(1.0, Color.rgb(56, 189, 248, 0.98 * fade)));
        g.setStroke(grad);
        g.setLineWidth(8);
        g.setGlobalAlpha(0.35 * fade);
        g.strokeLine(tx, ty, hx, hy);
        g.setLineWidth(3.2);
        g.setGlobalAlpha(0.95 * fade);
        g.strokeLine(tx, ty, hx, hy);

        // 彗星头部光点
        g.setFill(Color.rgb(224, 242, 254, fade));
        g.fillOval(hx - 4.5, hy - 4.5, 9, 9);
        g.restore();
    }

    private void drawFloatingPill(GraphicsContext g, double centerX, double centerY,
                                  String text, double alpha, Color dotColor) {
        if (text == null || text.isBlank() || alpha <= 0.02) return;
        Font font = Font.font("PingFang SC", FontWeight.BOLD, 11);
        Text measure = new Text(text);
        measure.setFont(font);
        double tw = measure.getLayoutBounds().getWidth();
        double pw = tw + 22;
        double ph = 24;
        double px = Math.max(8, Math.min(getWidth() - pw - 8, centerX - pw / 2));
        double py = Math.max(8, Math.min(getHeight() - ph - 8, centerY - ph / 2));

        g.save();
        g.setGlobalAlpha(alpha);
        g.setFill(Color.rgb(15, 20, 32, 0.86));
        g.fillRoundRect(px, py, pw, ph, 12, 12);
        g.setStroke(dotColor.deriveColor(0, 1, 1, 0.55));
        g.setLineWidth(1.0);
        g.strokeRoundRect(px, py, pw, ph, 12, 12);
        g.setFont(font);
        g.setFill(Color.web("#f1f5f9"));
        g.fillText(text, px + 11, py + 16);
        g.restore();
    }

    private static double clamp01(double v) {
        return Math.max(0.02, Math.min(0.98, v));
    }
}
