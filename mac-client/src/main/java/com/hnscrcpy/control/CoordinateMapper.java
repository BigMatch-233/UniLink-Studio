package com.hnscrcpy.control;

/**
 * 视图坐标 → 设备坐标映射。等比缩放 + 居中留边（letterbox），支持横竖屏切换与动态分辨率更新。
 * 设备竖屏 (w&lt;h) 时，视图也竖直放置；horizontal=true 时设备宽高互换。
 */
public final class CoordinateMapper {

    private volatile int deviceWidth;
    private volatile int deviceHeight;
    private volatile boolean horizontal;

    public CoordinateMapper(int deviceWidth, int deviceHeight) {
        this.deviceWidth = Math.max(1, deviceWidth);
        this.deviceHeight = Math.max(1, deviceHeight);
    }

    /** 根据实际解码帧或视频元数据更新逻辑宽高（自动识别横竖屏）。 */
    public void updateDimensions(int width, int height) {
        if (width <= 0 || height <= 0) {
            return;
        }
        if (width > height) {
            this.deviceWidth = height;
            this.deviceHeight = width;
            this.horizontal = true;
        } else {
            this.deviceWidth = width;
            this.deviceHeight = height;
            this.horizontal = false;
        }
    }

    public void setHorizontal(boolean horizontal) {
        this.horizontal = horizontal;
    }

    public boolean isHorizontal() {
        return horizontal;
    }

    public int currentWidth() {
        return displayWidth();
    }

    public int currentHeight() {
        return displayHeight();
    }

    private int displayWidth() {
        return horizontal ? deviceHeight : deviceWidth;
    }

    private int displayHeight() {
        return horizontal ? deviceWidth : deviceHeight;
    }

    /** 视图内画面区域的缩放比与留边偏移。 */
    public double[] fit(double viewWidth, double viewHeight) {
        double scale = Math.min(viewWidth / displayWidth(), viewHeight / displayHeight());
        double offsetX = (viewWidth - displayWidth() * scale) / 2;
        double offsetY = (viewHeight - displayHeight() * scale) / 2;
        return new double[]{scale, offsetX, offsetY};
    }

    /**
     * 视图坐标 → 设备坐标（int[]{deviceX, deviceY}）；超出画面区域时钳制到边缘。
     */
    public int[] toDevice(double viewX, double viewY, double viewWidth, double viewHeight) {
        double[] f = fit(viewWidth, viewHeight);
        double dx = (viewX - f[1]) / f[0];
        double dy = (viewY - f[2]) / f[0];
        dx = clamp(dx, 0, displayWidth() - 1);
        dy = clamp(dy, 0, displayHeight() - 1);
        return new int[]{(int) dx, (int) dy};
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
