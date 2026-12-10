package com.hnscrcpy.control;

/**
 * 跨平台远控抽象（鸿蒙 uitest/uinput 与安卓 scrcpy 二进制控制通道共用）。
 */
public interface RemoteController {

    void touchDown(int x, int y);

    void touchMove(int x, int y);

    void touchUp(int x, int y);

    void mouseDown(String button, int x, int y);

    void mouseMove(String button, int x, int y);

    void mouseUp(String button, int x, int y);

    void mouseWheelUp(int x, int y);

    void mouseWheelDown(int x, int y);

    void mouseWheelStop(int x, int y);

    void keyHome();

    void keyBack();

    void keyRecentTasks();

    void keyPower();

    void keyVolumeUp();

    void keyVolumeDown();

    void keyMediaPlayPause();

    void keyMediaNext();

    void keyMediaPrevious();

    void keyMediaStop();

    void keyEnter();

    void keyBackspace();

    void keyTab();

    void keyEscape();

    void keyDpadUp();

    void keyDpadDown();

    void keyDpadLeft();

    void keyDpadRight();

    void setRotationHorizontal();

    void setRotationVertical();

    boolean typeKeyChar(char c);

    /** 是否支持真息屏投屏（Android scrcpy 支持关闭物理屏幕但继续画面流与远控）。 */
    default boolean supportsDisplayPower() {
        return false;
    }

    /** 开关设备物理屏幕显示电源（仅在 {@link #supportsDisplayPower()} 为 true 时生效）。 */
    default void setDisplayPower(boolean on) {
    }
}
