package com.hnscrcpy.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AppConfigTest {

    @Test
    @DisplayName("round-trips all fields including audio settings through save/load")
    void saveLoad_roundTrips(@TempDir Path dir) {
        Path file = dir.resolve("config.properties");
        AppConfig cfg = AppConfig.load(file);
        cfg.setLastSerial("SN42");
        cfg.setLastWirelessAddr("192.168.1.88:39001");
        cfg.setBitRateMbps(20);
        cfg.setFps(90);
        cfg.setNoControl(true);
        cfg.setAudioEnabled(false);
        cfg.setAutoReconnect(false);
        cfg.setAudioBundleName("com.example.audiocapture");
        cfg.setAudioHapPath("/tmp/signed.hap");
        cfg.setRestoreVolume(8);
        cfg.setMacAudioGainPercent(125);
        cfg.save();

        AppConfig loaded = AppConfig.load(file);
        assertThat(loaded.lastSerial()).isEqualTo("SN42");
        assertThat(loaded.lastWirelessAddr()).isEqualTo("192.168.1.88:39001");
        assertThat(loaded.bitRateMbps()).isEqualTo(20);
        assertThat(loaded.fps()).isEqualTo(90);
        assertThat(loaded.noControl()).isTrue();
        assertThat(loaded.audioEnabled()).isFalse();
        assertThat(loaded.autoReconnect()).isFalse();
        assertThat(loaded.audioBundleName()).isEqualTo("com.example.audiocapture");
        assertThat(loaded.audioHapPath()).isEqualTo("/tmp/signed.hap");
        assertThat(loaded.restoreVolume()).isEqualTo(8);
        assertThat(loaded.macAudioGainPercent()).isEqualTo(125);
    }

    @Test
    @DisplayName("missing file yields defaults")
    void load_missing_defaults(@TempDir Path dir) {
        AppConfig cfg = AppConfig.load(dir.resolve("nope.properties"));
        assertThat(cfg.lastSerial()).isEmpty();
        assertThat(cfg.bitRateMbps()).isEqualTo(30);
        assertThat(cfg.fps()).isEqualTo(60);
        assertThat(cfg.noControl()).isFalse();
        assertThat(cfg.audioEnabled()).isTrue();
        assertThat(cfg.audioBundleName()).isEqualTo(AppConfig.DEFAULT_AUDIO_BUNDLE);
        assertThat(cfg.restoreVolume()).isEqualTo(5);
        assertThat(cfg.macAudioGainPercent()).isEqualTo(100);
    }

    @Test
    @DisplayName("corrupt values fall back to defaults")
    void load_corrupt_defaults(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("config.properties");
        java.nio.file.Files.writeString(file, "bitRateMbps=abc\nfps=\nrestoreVolume=999\n");
        AppConfig cfg = AppConfig.load(file);
        assertThat(cfg.bitRateMbps()).isEqualTo(30);
        assertThat(cfg.fps()).isEqualTo(60);
        assertThat(cfg.restoreVolume()).isEqualTo(15);
    }
}
