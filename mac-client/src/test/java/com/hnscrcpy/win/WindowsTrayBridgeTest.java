package com.hnscrcpy.win;

import com.hnscrcpy.util.Platform;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class WindowsTrayBridgeTest {

    @Test
    @DisplayName("normalizeLine trims newlines and truncates long notification strings")
    void normalizeLine_sanitizesAndTruncates() {
        assertThat(WindowsTrayBridge.normalizeLine(null, 32)).isEmpty();
        assertThat(WindowsTrayBridge.normalizeLine("  第一行\r\n第二行  ", 32)).isEqualTo("第一行  第二行");
        assertThat(WindowsTrayBridge.normalizeLine("1234567890", 5)).isEqualTo("12345…");
    }

    @Test
    @DisplayName("WindowsTrayBridge methods are safe no-ops on non-Windows and never throw on headless Windows CI")
    void bridgeMethods_neverThrow() {
        assertThatCode(() -> {
            WindowsTrayBridge.init(() -> { }, () -> { });
            WindowsTrayBridge.onMainWindowHidden();
            WindowsTrayBridge.showNotification("UniLink", "通知", "测试消息");
            WindowsTrayBridge.shutdown();
        }).doesNotThrowAnyException();
        // Ensure platform check itself is valid
        assertThat(Platform.os()).isNotNull();
    }
}
