package com.hnscrcpy.device;

/**
 * 一台已连接设备（统一支持鸿蒙 HDC 与安卓 ADB）。
 * type 由序列号前缀推断：127.0.* 为模拟器。
 */
public record DeviceInfo(String serial, String model, String osVersion, DevicePlatform platform) {

    public enum Type { REAL, EMULATOR }

    /** 兼容旧 3 参数构造（默认鸿蒙平台）。 */
    public DeviceInfo(String serial, String model, String osVersion) {
        this(serial, model, osVersion, DevicePlatform.HARMONY);
    }

    public DeviceInfo {
        if (platform == null) {
            platform = DevicePlatform.HARMONY;
        }
    }

    public Type type() {
        return serial != null && serial.startsWith("127.0.") ? Type.EMULATOR : Type.REAL;
    }

    public boolean isWireless() {
        return serial != null && serial.contains(":");
    }

    public boolean isAndroid() {
        return platform == DevicePlatform.ANDROID;
    }

    public boolean isHarmony() {
        return platform == DevicePlatform.HARMONY;
    }

    /** 列表展示文本：型号 (序列号)；型号未知时只显示序列号。 */
    public String displayName() {
        if (model == null || model.isBlank()) {
            return serial;
        }
        return model + "  (" + serial + ")";
    }

    /** 带平台与连接方式简短说明的副标题。 */
    public String subtitle() {
        String conn = isWireless() ? "无线" : "USB";
        String os = (osVersion == null || osVersion.isBlank()) ? platform.label() : osVersion;
        return conn + " · " + os + " · " + serial;
    }
}
