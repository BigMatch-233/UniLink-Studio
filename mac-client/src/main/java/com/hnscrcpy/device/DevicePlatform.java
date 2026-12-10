package com.hnscrcpy.device;

/**
 * 已连接手机的系统平台类型。
 */
public enum DevicePlatform {
    HARMONY("鸿蒙"),
    ANDROID("安卓");

    private final String label;

    DevicePlatform(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
