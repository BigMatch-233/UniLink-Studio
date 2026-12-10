package com.hnscrcpy.session;

import com.hnscrcpy.control.CoordinateMapper;
import com.hnscrcpy.control.RemoteController;
import com.hnscrcpy.control.TextInputTarget;
import com.hnscrcpy.decode.VideoFrame;
import javafx.scene.image.ImageView;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 统一跨平台投屏会话契约（鸿蒙 {@link MirrorSession} 与安卓 {@link com.hnscrcpy.android.AndroidMirrorSession} 共用）。
 */
public interface RemoteMirrorSession extends AutoCloseable {

    void start();

    @Override
    void close();

    ImageView getView();

    RemoteController controller();

    TextInputTarget textInput();

    CoordinateMapper mapper();

    void noteInputActivity();

    ExecutorService controlExecutor();

    Path saveScreenshot() throws IOException;

    void setReconnectedListener(Runnable listener);

    void setEndpointChangedListener(Consumer<String> listener);

    void setAutoReconnectPolicy(BooleanSupplier policy);

    /** 会话是否内置管理音频流（Android scrcpy 音频内置返回 true；鸿蒙走独立 AudioSyncService 返回 false）。 */
    default boolean handlesAudioInternally() {
        return false;
    }

    default boolean isAudioActive() {
        return false;
    }

    default void setAudioEnabled(boolean enabled) {
    }

    default void setAudioStatusListener(Consumer<String> listener) {
    }

    default void setAudioStateListener(Consumer<Boolean> listener) {
    }

    default void setPlaybackSignalListener(Consumer<Boolean> listener) {
    }

    /** 是否支持真息屏投屏（Android 独有能力）。 */
    default boolean supportsDisplayPower() {
        return controller() != null && controller().supportsDisplayPower();
    }

    default boolean isDisplayPowerOff() {
        return false;
    }

    default void setDisplayPowerOff(boolean off) {
        if (controller() != null) {
            controller().setDisplayPower(!off);
        }
    }

    /** 当前最新解码帧（用于 GIF 录制与截图）。 */
    default VideoFrame latestFrame() {
        return null;
    }

    /** 最近一次 H.264 参数集（SPS/PPS，用于 MP4 无损直存封装）。 */
    default byte[] latestH264ParamSets() {
        return null;
    }

    /** 注册原始 H.264 Annex B 码流旁路（供 Mac 端 60FPS 无损录屏使用）。 */
    default void setH264Tap(Consumer<byte[]> tap) {
    }

    /** 注册 48kHz S16LE Stereo PCM 音频旁路（供 Mac 端录屏同步录音使用）。 */
    default void setPcmAudioTap(BiConsumer<byte[], Integer> tap) {
    }

    /** 主动请求设备立即发出一帧 IDR 关键帧（缩短录屏起手等待）。 */
    default void requestKeyFrame() {
    }
}
