package com.hnscrcpy.mac;

import com.hnscrcpy.audio.AudioStreamProtocol;
import com.hnscrcpy.util.Platform;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class MacNativeBridgeTest {

    @Test
    @DisplayName("MacNativeBridge loads universal dylib on macOS and dispatches JNI callback codes")
    void bridgeLoadsAndDispatchesCallbacks() throws Exception {
        AtomicInteger receivedMedia = new AtomicInteger(-1);
        CountDownLatch mediaLatch = new CountDownLatch(1);
        CountDownLatch showMainLatch = new CountDownLatch(1);

        boolean ok = MacNativeBridge.init(new MacNativeBridge.Listener() {
            @Override
            public void onMediaAction(int actionCode) {
                receivedMedia.set(actionCode);
                mediaLatch.countDown();
            }

            @Override
            public void onShowMainWindow() {
                showMainLatch.countDown();
            }

            @Override
            public void onQuitApp() {
            }

            @Override
            public void onRestoreMirrorFocus() {
            }
        });

        if (Platform.isMac()) {
            assertThat(ok).isTrue();
            assertThat(MacNativeBridge.isAvailable()).isTrue();
        }

        Method callback = MacNativeBridge.class.getDeclaredMethod("onNativeAction", int.class);
        callback.setAccessible(true);
        callback.invoke(null, MacNativeBridge.ACTION_MEDIA_TOGGLE_PLAY_PAUSE);
        callback.invoke(null, MacNativeBridge.ACTION_SHOW_MAIN_WINDOW);

        assertThat(mediaLatch.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(receivedMedia.get()).isEqualTo(MacNativeBridge.ACTION_MEDIA_TOGGLE_PLAY_PAUSE);
        assertThat(showMainLatch.await(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("AudioStreamProtocol.hasAudibleSignalS16LE distinguishes digital silence from playback")
    void audibleSignalDetection() {
        byte[] silence = new byte[160];
        assertThat(AudioStreamProtocol.hasAudibleSignalS16LE(silence, silence.length, 48)).isFalse();

        // 低幅底噪 (sample = 12) 不误判为播放
        silence[10] = 12;
        silence[11] = 0;
        assertThat(AudioStreamProtocol.hasAudibleSignalS16LE(silence, silence.length, 48)).isFalse();

        // 有效声音采样 (sample = 512 = 0x0200 little-endian -> [0x00, 0x02])
        byte[] audible = new byte[160];
        audible[20] = 0x00;
        audible[21] = 0x02;
        assertThat(AudioStreamProtocol.hasAudibleSignalS16LE(audible, audible.length, 48)).isTrue();
    }
}
