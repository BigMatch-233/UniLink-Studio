package com.hnscrcpy.ui;

import javafx.scene.Group;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.Shape;

/**
 * 图标工厂：Material 风格 24dp 矢量路径 + 导航键线框图形。
 * 所有图标按内容包围盒归一化缩放到目标边长，保证视觉尺寸一致。
 */
public final class ToolIcons {

    public static final Color ICON_COLOR = Color.web("#cbd5e1");
    public static final Color ACTIVE_GREEN = Color.web("#34d399");
    public static final Color ACTIVE_BLUE = Color.web("#818cf8");
    public static final Color ACTIVE_RED = Color.web("#f87171");

    // ---- 24dp 路径数据（Material Design） ----
    public static final String CLOSE =
            "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19"
                    + " 19 17.59 13.41 12z";
    public static final String MENU =
            "M3 18h18v-2H3v2zm0-5h18v-2H3v2zm0-7v2h18V6H3z";
    public static final String CAMERA = "M9 3L7.17 5H4a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h16a2 2 0 0 0"
            + " 2-2V7a2 2 0 0 0-2-2h-3.17L15 3H9zM12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z";
    public static final String RECORD_VIDEO = "M17 10.5V7c0-.55-.45-1-1-1H4c-.55 0-1 .45-1 1v10c0 .55.45 1 1 1h12"
            + "c.55 0 1-.45 1-1v-3.5l4 4v-11l-4 4z";
    public static final String RECORD_GIF = "M11.5 9H13v6h-1.5zM9 9H6c-.6 0-1 .5-1 1v4c0 .5.4 1 1 1h3"
            + "c.6 0 1-.5 1-1v-2H8.5v1.5h-2v-3H10V10c0-.5-.4-1-1-1zm10 1.5V9h-4.5v6H16v-2h2v-1.5h-2v-1z";
    public static final String ROTATE =
            "M12 5V2L7 6l5 4V7a5 5 0 1 1-5 5H5a7 7 0 1 0 7-7z";
    public static final String POWER = "M13 3h-2v10h2V3zm4.83 2.17l-1.42 1.42C17.99 7.87 19 9.83 19"
            + " 12c0 3.87-3.13 7-7 7s-7-3.13-7-7c0-2.17 1.01-4.13 2.58-5.42L6.17 5.17C4.29 6.85 3 9.27 3"
            + " 12c0 4.97 4.03 9 9 9s9-4.03 9-9c0-2.73-1.29-5.15-3.17-6.83z";
    public static final String VOL_UP = "M3 9v6h4l5 5V4L7 9H3zm13.5 3A4.5 4.5 0 0 0 14 7.97v8.05A4.5"
            + " 4.5 0 0 0 16.5 12zM14 3.23v2.06A7 7 0 0 1 19 12a7 7 0 0 1-5 6.71v2.06A9 9 0 0 0 21 12a9 9"
            + " 0 0 0-7-8.77z";
    public static final String VOL_DOWN = "M16.5 12A4.5 4.5 0 0 0 14 7.97v8.05A4.5 4.5 0 0 0 16.5"
            + " 12zM3 9v6h4l5 5V4L7 9H3z";
    public static final String VOL_MUTE = "M16.5 12A4.5 4.5 0 0 0 14 7.97v2.21l2.45 2.45c.03-.2.05-.41.05-.63z"
            + "m2.5 0c0 .94-.2 1.82-.54 2.64l1.51 1.51A8.796 8.796 0 0 0 21 12c0-4.28-2.99-7.86-7-8.77v2.06"
            + "c2.89.86 5 3.54 5 6.71zM4.27 3L3 4.27 7.73 9H3v6h4l5 5v-6.73l4.25 4.25c-.67.52-1.42.93-2.25 1.18"
            + "v2.06a8.99 8.99 0 0 0 3.69-1.81L19.73 21 21 19.73l-9-9L4.27 3zM12 4L9.91 6.09 12 8.18V4z";
    public static final String HEADSET = "M12 1a9 9 0 0 0-9 9v7c0 1.66 1.34 3 3 3h3v-8H5v-2c0-3.87"
            + " 3.13-7 7-7s7 3.13 7 7v2h-4v8h3c1.66 0 3-1.34 3-3v-7a9 9 0 0 0-9-9z";
    public static final String HEADSET_OFF = "M12 1c-2.61 0-4.96 1.11-6.6 2.88l1.43 1.43A6.96 6.96"
            + " 0 0 1 12 3c3.87 0 7 3.13 7 7v2h-2.17l6 6c.11-.31.17-.65.17-1v-7a9 9 0 0 0-9-9zM3.27"
            + " 2L2 3.27l2.06 2.06A8.94 8.94 0 0 0 3 10v7c0 1.66 1.34 3 3 3h3v-8H5v-2c0-1.19.3-2.31"
            + ".82-3.3L15 15.88V20h2.12l2.61 2.61L21 21.34 3.27 2z";
    public static final String PLAY_PAUSE =
            "M4 6v12l8.5-6L4 6zm10 0v12h2V6h-2zm4 0v12h2V6h-2z";
    public static final String SKIP_PREV =
            "M6 6h2v12H6zm3.5 6l8.5 6V6z";
    public static final String SKIP_NEXT =
            "M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z";
    public static final String DEVICES =
            "M4 6h18V4H4c-1.1 0-2 .9-2 2v11H0v3h14v-3H4V6zm19 2h-6c-.55 0-1 .45-1 1v10"
                    + "c0 .55.45 1 1 1h6c.55 0 1-.45 1-1V9c0-.55-.45-1-1-1zm-1 9h-4v-7h4v7z";
    public static final String FOLDER_HAP = "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1"
            + " 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z";
    public static final String PIN = "M16 9V4h1a1 1 0 0 0 0-2H7a1 1 0 0 0 0 2h1v5a4 4 0 0 1-2 3.44V15h6v6l1"
            + " 2 1-2v-6h6v-2.56A4 4 0 0 1 16 9z";
    public static final String INFO =
            "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z";
    public static final String PASTE =
            "M19 2h-4.18C14.4.84 13.3 0 12 0c-1.3 0-2.4.84-2.82 2H5c-1.1 0-2 .9-2 2v16c0 1.1.9 2"
                    + " 2 2h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-7 0c.55 0 1 .45 1 1s-.45 1-1 1-1-.45-1-1"
                    + " .45-1 1-1zm7 18H5V4h2v3h10V4h2v16z";
    public static final String KEYBOARD =
            "M20 5H4c-1.1 0-1.99.9-1.99 2L2 17c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm-9"
                    + " 3h2v2h-2V8zm0 3h2v2h-2v-2zM8 8h2v2H8V8zm0 3h2v2H8v-2zm-1 2H5v-2h2v2zm0-3H5V8h2v2zm9"
                    + " 7H8v-2h8v2zm0-4h-2v-2h2v2zm0-3h-2V8h2v2zm3 3h-2v-2h2v2zm0-3h-2V8h2v2z";
    public static final String DISPLAY_OFF =
            "M12 7c2.76 0 5 2.24 5 5 0 .65-.13 1.26-.36 1.83l2.92 2.92c1.51-1.26 2.7-2.89 3.43-4.75"
                    + "-1.73-4.39-6-7.5-11-7.5-1.4 0-2.74.25-3.98.7l2.16 2.16C10.74 7.13 11.35 7 12 7zM2 4.27"
                    + "l2.28 2.28.46.46A11.804 11.804 0 0 0 1 12c1.73 4.39 6 7.5 11 7.5 1.55 0 3.03-.3 4.38-.84"
                    + "l.42.42L19.73 22 21 20.73 3.27 3 2 4.27zM7.53 9.8l1.55 1.55c-.05.21-.08.43-.08.65 0 1.66"
                    + " 1.34 3 3 3 .22 0 .44-.03.65-.08l1.55 1.55c-.67.33-1.41.53-2.2.53-2.76 0-5-2.24-5-5"
                    + " 0-.79.2-1.53.53-2.2zm4.31-.78l3.15 3.15.02-.16c0-1.66-1.34-3-3-3l-.17.01z";

    private ToolIcons() {
    }

    public static Group svg(String pathData, double size, boolean evenOdd) {
        return svg(pathData, size, evenOdd, ICON_COLOR);
    }

    public static Group svg(String pathData, double size, boolean evenOdd, Color color) {
        SVGPath p = new SVGPath();
        p.setContent(pathData);
        p.setFill(color);
        if (evenOdd) {
            p.setFillRule(javafx.scene.shape.FillRule.EVEN_ODD);
        }
        normalize(p, size);
        return new Group(p);
    }

    public static Group svg(String pathData, double size) {
        return svg(pathData, size, false, ICON_COLOR);
    }

    public static Group svgColored(String pathData, double size, Color color) {
        return svg(pathData, size, false, color);
    }

    /** 返回键：左指三角形线框。 */
    public static Group navBack(double size) {
        Polygon tri = new Polygon(4, -7, 4, 7, -6, 0);
        return outline(tri, size);
    }

    /** 主页键：圆形线框。 */
    public static Group navHome(double size) {
        return outline(new Circle(0, 0, 6.5), size);
    }

    /** 最近任务键：圆角方形线框。 */
    public static Group navRecent(double size) {
        Rectangle r = new Rectangle(-6, -6, 12, 12);
        r.setArcWidth(4);
        r.setArcHeight(4);
        return outline(r, size);
    }

    private static Group outline(Shape shape, double size) {
        shape.setFill(Color.TRANSPARENT);
        shape.setStroke(ICON_COLOR);
        shape.setStrokeWidth(1.7);
        normalize(shape, size);
        return new Group(shape);
    }

    private static void normalize(Shape shape, double size) {
        var b = shape.getBoundsInLocal();
        double s = size / Math.max(b.getWidth(), b.getHeight());
        shape.setScaleX(s);
        shape.setScaleY(s);
    }
}
