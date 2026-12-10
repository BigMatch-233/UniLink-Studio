package com.hnscrcpy.ui;

import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;

/**
 * UniLink Studio 统一几何矢量图标系统（24x24 Lucide / SF Symbols 风格线框与面性图标）。
 * 彻底替代廉价的系统彩色 Emoji，保证全工作台在暗黑 / 极光双主题下的国际大厂级视觉一致性。
 */
public final class UiIcons {

    // ---- 核心导航与设备图标（24x24 坐标系，圆角 1.8px 描边） ----
    public static final String SMARTPHONE =
            "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2zm5 16h.01";
    public static final String LAYERS =
            "M12 2L2 7l10 5 10-5-10-5zM2 17l10 5 10-5M2 12l10 5 10-5";
    public static final String BELL =
            "M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9M13.73 21a2 2 0 0 1-3.46 0";
    public static final String IMAGE =
            "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zm3.5 7a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3zM21 15l-5-5L5 21";
    public static final String ACTIVITY =
            "M22 12h-4l-3 9L9 3l-3 9H2";
    public static final String SLIDERS =
            "M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6";

    // ---- 硬件遥测与状态图标 ----
    public static final String CPU =
            "M6 4h12a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zm3 5h6v6H9V9zm0-7v2m6-2v2M9 20v2m6-2v2M20 9h2m-2 6h2M2 9h2m-2 6h2";
    public static final String GPU =
            "M2 6h20v12H2V6zm4 3v6m4-6v6m4-3h4m-2-2v4";
    public static final String ZAP =
            "M13 2L3 14h9l-1 8 10-12h-9l1-8z";
    public static final String GAUGE =
            "M12 14l4-4M3.34 19a10 10 0 1 1 17.32 0";
    public static final String WIFI =
            "M5 12.55a11 11 0 0 1 14.08 0M1.42 9a16 16 0 0 1 21.16 0M8.53 16.11a6 6 0 0 1 6.95 0M12 20h.01";
    public static final String QR_CODE =
            "M3 3h7v7H3V3zm11 0h7v7h-7V3zM3 14h7v7H3v-7zm11 0h3v3h-3v-3zm4 4h3v3h-3v-3zm0-4h3v1h-3v-1zm-4 4h1v3h-1v-3z";

    // ---- 动作与工具图标 ----
    public static final String CAST =
            "M2 16.1A5 5 0 0 1 5.9 20M2 12.05A9 9 0 0 1 9.95 20M2 8V6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-6M2 20h.01";
    public static final String HEADPHONES =
            "M3 18v-6a9 9 0 0 1 18 0v6M21 19a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3zM3 19a2 2 0 0 0 2 2h1a2 2 0 0 0 2-2v-3a2 2 0 0 0-2-2H3z";
    public static final String FOLDER =
            "M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z";
    public static final String REFRESH =
            "M21 2v6h-6M3 12a9 9 0 0 1 15-6.7L21 8M3 22v-6h6M21 12a9 9 0 0 1-15 6.7L3 16";
    public static final String SEARCH =
            "M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16zm10 2l-4.35-4.35";
    public static final String UPLOAD =
            "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12";
    public static final String DOWNLOAD =
            "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3";
    public static final String PACKAGE =
            "M16.5 9.4l-9-5.19M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16zM3.27 6.96L12 12.01l8.73-5.05M12 22.08V12";
    public static final String SPARKLES =
            "M12 3l1.9 5.8a2 2 0 0 0 1.3 1.3L21 12l-5.8 1.9a2 2 0 0 0-1.3 1.3L12 21l-1.9-5.8a2 2 0 0 0-1.3-1.3L3 12l5.8-1.9a2 2 0 0 0 1.3-1.3L12 3z";
    public static final String SHIELD =
            "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z";
    public static final String ALERT =
            "M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0zM12 9v4m0 4h.01";
    public static final String TERMINAL =
            "M4 17l6-6-6-6M12 19h8";
    public static final String CLIPBOARD =
            "M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2M9 2h6a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1z";
    public static final String SUN =
            "M12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10zm0-15v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32l1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41";
    public static final String MOON =
            "M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z";
    public static final String FILE_TEXT =
            "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M16 13H8m8 4H8m2-8H8";
    public static final String UNDO =
            "M3 7v6h6M21 17a9 9 0 0 0-9-9 9 9 0 0 0-6 2.3L3 13";
    public static final String TRASH =
            "M3 6h18M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2";
    public static final String CHECK =
            "M20 6L9 17l-5-5";
    public static final String PLAY =
            "M5 3l14 9-14 9V3z";
    public static final String PAUSE =
            "M6 4h4v16H6V4zm8 0h4v16h-4V4z";
    public static final String EXTERNAL =
            "M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6M15 3h6v6M10 14L21 3";
    public static final String POWER =
            "M18.36 6.64a9 9 0 1 1-12.73 0M12 2v10";
    public static final String MONITOR =
            "M2 3h20v14H2V3zm6 18h8m-4-4v4";
    public static final String BATTERY =
            "M1 6h18a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H1V6zm22 4v4";
    public static final String CODE =
            "M16 18l6-6-6-6M8 6l-6 6 6 6";
    public static final String LAYOUT_GRID =
            "M3 3h7v7H3V3zm11 0h7v7h-7V3zM14 14h7v7h-7v-7zM3 14h7v7H3v-7z";
    public static final String EYE =
            "M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8zm11 3a3 3 0 1 0 0-6 3 3 0 0 0 0 6z";
    public static final String EYE_OFF =
            "M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19M1 1l22 22";
    public static final String CAMERA =
            "M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2v11zm-11-3a4 4 0 1 0 0-8 4 4 0 0 0 0 8z";
    public static final String BACK_ARROW =
            "M19 12H5m7 7l-7-7 7-7";
    public static final String CIRCLE =
            "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20z";
    public static final String SQUARE =
            "M5 5h14v14H5V5z";
    public static final String LOCK =
            "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2zm2 0V7a5 5 0 0 1 10 0v4";
    public static final String VOLUME_UP =
            "M11 5L6 9H2v6h4l5 4V5zm4.54 3.46a5 5 0 0 1 0 7.07m3.53-10.6a10 10 0 0 1 0 14.14";
    public static final String VOLUME_DOWN =
            "M11 5L6 9H2v6h4l5 4V5zm4.54 3.46a5 5 0 0 1 0 7.07";
    public static final String VOLUME_MUTE =
            "M11 5L6 9H2v6h4l5 4V5zm12 4l-6 6m0-6l6 6";
    public static final String PLUS =
            "M12 5v14M5 12h14";
    public static final String SAVE =
            "M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2zM17 21v-8H7v8M7 3v5h8";
    public static final String STOP_CIRCLE =
            "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20zM9 9h6v6H9V9z";
    public static final String HISTORY =
            "M3 12a9 9 0 1 0 3-6.7L3 8m0-5v5h5M12 7v5l3 2";
    public static final String GLOBE =
            "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20zM2 12h20M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z";
    public static final String BOT =
            "M12 2v4M5 8h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2zm4 6h.01M15 14h.01M9 17h6";
    public static final String SEND =
            "M22 2L11 13M22 2l-7 20-4-9-9-4 20-7z";
    public static final String CLOCK =
            "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20zm0-16v6l4 2";
    public static final String PLUG =
            "M12 22v-5M9 8V2M15 8V2M18 8v5a6 6 0 0 1-12 0V8h12z";
    public static final String SETTINGS =
            "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zm7.4-1.5a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h.08a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v.08a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z";
    public static final String PIN =
            "M12 17v5M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16h14v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 1 1 0 0 0 1-1V4H7v1a1 1 0 0 0 1 1 1 1 0 0 1 1 1v3.76z";
    public static final String MESSAGE_PLUS =
            "M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z";

    private UiIcons() {
    }

    /** 创建标准圆角描边矢量图标（尺寸精准归一化，不随外部拉伸变形）。 */
    public static Node stroke(String svgPath, double size, String hexColor) {
        return stroke(svgPath, size, Color.web(hexColor), 1.85);
    }

    public static Node stroke(String svgPath, double size, Color color, double strokeWidth) {
        SVGPath p = new SVGPath();
        p.setContent(svgPath);
        p.setFill(Color.TRANSPARENT);
        p.setStroke(color);
        p.setStrokeWidth(strokeWidth);
        p.setStrokeLineCap(StrokeLineCap.ROUND);
        p.setStrokeLineJoin(StrokeLineJoin.ROUND);

        var b = p.getBoundsInLocal();
        double maxDim = Math.max(1.0, Math.max(b.getWidth(), b.getHeight()));
        double scale = size / maxDim;
        p.setScaleX(scale);
        p.setScaleY(scale);

        Group g = new Group(p);
        StackPane box = new StackPane(g);
        box.setMinSize(size + 2, size + 2);
        box.setPrefSize(size + 2, size + 2);
        box.setMaxSize(size + 2, size + 2);
        box.setAlignment(Pos.CENTER);
        return box;
    }

    /** 创建带柔和底色圆角矩形容器的精致徽章图标（用于侧边栏、KPI 卡片与设备列表）。 */
    public static StackPane badge(String svgPath, double boxSize, double iconSize,
                                  String iconHex, String bgRgba, double radius) {
        Node glyph = stroke(svgPath, iconSize, iconHex);
        StackPane badge = new StackPane(glyph);
        badge.setMinSize(boxSize, boxSize);
        badge.setPrefSize(boxSize, boxSize);
        badge.setMaxSize(boxSize, boxSize);
        badge.setAlignment(Pos.CENTER);
        badge.setStyle("-fx-background-color: " + bgRgba + "; -fx-background-radius: " + radius + ";");
        return badge;
    }
}
