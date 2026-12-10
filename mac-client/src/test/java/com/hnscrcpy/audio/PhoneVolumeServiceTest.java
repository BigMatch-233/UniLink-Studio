package com.hnscrcpy.audio;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PhoneVolumeServiceTest {

    @Test
    @DisplayName("parses Android cmd media_session volume output")
    void parseAndroidVolume_mediaSession() {
        var st = PhoneVolumeService.parseAndroidVolume(
                "[v] will get volume\n[v] Connecting to AudioService\nvolume is 7 in range [0..15]\n");
        assertThat(st).isPresent();
        assertThat(st.get().current()).isEqualTo(7);
        assertThat(st.get().max()).isEqualTo(15);
        assertThat(st.get().muted()).isFalse();
        assertThat(st.get().badgeText()).isEqualTo("📱 手机音量 7/15");

        var zero = PhoneVolumeService.parseAndroidVolume("volume is 0 in range [0..15]");
        assertThat(zero).isPresent();
        assertThat(zero.get().isZero()).isTrue();
        assertThat(zero.get().badgeText()).isEqualTo("🔇 手机静音 0/15");
    }

    @Test
    @DisplayName("parses Android dumpsys audio STREAM_MUSIC fallback")
    void parseAndroidDumpsys_streamMusic() {
        String dump = """
                - STREAM_VOICE_CALL:
                   Muted: false
                   Max: 7
                   Current: 1 (earpiece): 5
                - STREAM_MUSIC:
                   Muted: false
                   Min: 0
                   Max: 15
                   Current: 2 (speaker): 9, 40000000 (default): 9
                - STREAM_RING:
                   Muted: true
                   Max: 7
                """;
        var st = PhoneVolumeService.parseAndroidDumpsys(dump);
        assertThat(st).isPresent();
        assertThat(st.get().current()).isEqualTo(9);
        assertThat(st.get().max()).isEqualTo(15);
        assertThat(st.get().muted()).isFalse();
    }

    @Test
    @DisplayName("parses HarmonyOS hidumper -s 3009 multi-line and single-line STREAM_MUSIC volume formats")
    void parseHarmonyVolume_formats() {
        String block = """
                ------------------ AudioVolumePolicy ------------------
                Stream Volumes:
                  - stream 1 (STREAM_MUSIC):
                      - isMute: 0
                      - volume: 6
                      - minVolume: 0
                      - maxVolume: 15
                  - stream 2 (STREAM_RING):
                      - isMute: 0
                      - volume: 12
                """;
        var st1 = PhoneVolumeService.parseHarmonyVolume(block);
        assertThat(st1).isPresent();
        assertThat(st1.get().current()).isEqualTo(6);
        assertThat(st1.get().max()).isEqualTo(15);
        assertThat(st1.get().muted()).isFalse();

        String singleLine = "STREAM_MUSIC : volume = 0, mute = true, maxVolume = 15";
        var st2 = PhoneVolumeService.parseHarmonyVolume(singleLine);
        assertThat(st2).isPresent();
        assertThat(st2.get().current()).isEqualTo(0);
        assertThat(st2.get().isZero()).isTrue();

        String policyBlock = """
                  - GroupId: 0 (STREAM_MUSIC / MEDIA)
                    - IsMute: false
                    - Volume Level: 11
                    - Max Volume Index: 15
                """;
        var st3 = PhoneVolumeService.parseHarmonyVolume(policyBlock);
        assertThat(st3).isPresent();
        assertThat(st3.get().current()).isEqualTo(11);
        assertThat(st3.get().max()).isEqualTo(15);
    }
}
