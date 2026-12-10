package com.hnscrcpy.android;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ScrcpyProtocolTest {

    @Test
    @DisplayName("server launch command includes scrcpy 3.1 options with h264, raw audio and tunnel_forward")
    void buildServerLaunchCommand_formatsCorrectly() {
        String cmd = ScrcpyProtocol.buildServerLaunchCommand(0x00ab12cd, 16_000_000, 60, true);
        assertThat(cmd)
                .contains("com.genymobile.scrcpy.Server 3.1")
                .contains("scid=00ab12cd")
                .contains("tunnel_forward=true")
                .contains("video_codec=h264")
                .contains("audio=true")
                .contains("audio_codec=raw")
                .contains("video_bit_rate=16000000")
                .contains("max_fps=60");
        assertThat(ScrcpyProtocol.localAbstractSocketName(0x00ab12cd))
                .isEqualTo("localabstract:scrcpy_00ab12cd");

        String audioOnly = ScrcpyProtocol.buildAudioOnlyServerLaunchCommand(0x00112233);
        assertThat(audioOnly)
                .contains("video=false")
                .contains("audio=true")
                .contains("audio_codec=raw")
                .contains("control=true")
                .contains("power_on=false");

        String vd = ScrcpyProtocol.buildVirtualDisplayLaunchCommand(
                0x00445566, 12_000_000, 60, true, "1080x2160/320");
        assertThat(vd)
                .contains("new_display=1080x2160/320")
                .contains("vd_destroy_content=true")
                .contains("vd_system_decorations=true")
                .contains("power_on=false");

        byte[] startApp = ScrcpyProtocol.encodeStartApp("+com.tencent.mm");
        assertThat(startApp[0]).isEqualTo((byte) ScrcpyProtocol.TYPE_START_APP);
        assertThat(startApp[1]).isEqualTo((byte) "+com.tencent.mm".length());
    }

    @Test
    @DisplayName("encodes touch, scroll, keycode, clipboard paste and display power packets byte-exact")
    void controlMessages_encodeByteExact() throws Exception {
        byte[] key = ScrcpyProtocol.encodeKeycode(ScrcpyProtocol.ACTION_DOWN, ScrcpyProtocol.AKEYCODE_HOME, 0, 0);
        assertThat(key).hasSize(14);
        assertThat(key[0]).isEqualTo((byte) ScrcpyProtocol.TYPE_INJECT_KEYCODE);
        assertThat(key[1]).isEqualTo((byte) ScrcpyProtocol.ACTION_DOWN);

        byte[] touch = ScrcpyProtocol.encodeTouchEvent(
                ScrcpyProtocol.ACTION_DOWN, ScrcpyProtocol.POINTER_ID_GENERIC_FINGER,
                540, 1200, 1080, 2400, 1.0f, ScrcpyProtocol.BUTTON_PRIMARY, ScrcpyProtocol.BUTTON_PRIMARY);
        assertThat(touch).hasSize(32);
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(touch))) {
            assertThat(dis.readUnsignedByte()).isEqualTo(ScrcpyProtocol.TYPE_INJECT_TOUCH_EVENT);
            assertThat(dis.readUnsignedByte()).isEqualTo(ScrcpyProtocol.ACTION_DOWN);
            assertThat(dis.readLong()).isEqualTo(ScrcpyProtocol.POINTER_ID_GENERIC_FINGER);
            assertThat(dis.readInt()).isEqualTo(540);
            assertThat(dis.readInt()).isEqualTo(1200);
            assertThat(dis.readUnsignedShort()).isEqualTo(1080);
            assertThat(dis.readUnsignedShort()).isEqualTo(2400);
            assertThat(dis.readUnsignedShort()).isEqualTo(0xFFFF);
            assertThat(dis.readInt()).isEqualTo(1);
            assertThat(dis.readInt()).isEqualTo(1);
        }

        byte[] scroll = ScrcpyProtocol.encodeScrollEvent(500, 600, 1080, 2400, 0.0f, -1.0f, 0);
        assertThat(scroll).hasSize(21);

        byte[] clip = ScrcpyProtocol.encodeSetClipboard(42L, true, "你好UniLink");
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(clip))) {
            assertThat(dis.readUnsignedByte()).isEqualTo(ScrcpyProtocol.TYPE_SET_CLIPBOARD);
            assertThat(dis.readLong()).isEqualTo(42L);
            assertThat(dis.readByte()).isEqualTo((byte) 1);
            int len = dis.readInt();
            byte[] utf8 = new byte[len];
            dis.readFully(utf8);
            assertThat(new String(utf8, StandardCharsets.UTF_8)).isEqualTo("你好UniLink");
        }

        assertThat(ScrcpyProtocol.encodeSetDisplayPower(false))
                .containsExactly(ScrcpyProtocol.TYPE_SET_DISPLAY_POWER, 0);
        assertThat(ScrcpyProtocol.encodeSetDisplayPower(true))
                .containsExactly(ScrcpyProtocol.TYPE_SET_DISPLAY_POWER, 1);
        assertThat(ScrcpyProtocol.encodeRotateDevice())
                .containsExactly(ScrcpyProtocol.TYPE_ROTATE_DEVICE);
    }

    @Test
    @DisplayName("reads 64-byte device meta, 12-byte video codec meta and media packets")
    void metadataAndMediaPacket_parseCorrectly() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        byte[] name = new byte[64];
        byte[] rawName = "Pixel 9 Pro".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(rawName, 0, name, 0, rawName.length);
        dos.write(name);
        dos.writeInt(ScrcpyProtocol.CODEC_H264);
        dos.writeInt(1080);
        dos.writeInt(2400);
        dos.writeLong(ScrcpyProtocol.PACKET_FLAG_CONFIG);
        dos.writeInt(4);
        dos.write(new byte[]{0, 0, 0, 1});
        dos.flush();

        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()));
        assertThat(ScrcpyProtocol.readDeviceMetaName(dis)).isEqualTo("Pixel 9 Pro");
        ScrcpyProtocol.VideoCodecMeta meta = ScrcpyProtocol.readVideoCodecMeta(dis);
        assertThat(meta.codecId()).isEqualTo(ScrcpyProtocol.CODEC_H264);
        assertThat(meta.width()).isEqualTo(1080);
        assertThat(meta.height()).isEqualTo(2400);

        ScrcpyProtocol.MediaPacket pkt = ScrcpyProtocol.readMediaPacket(dis);
        assertThat(pkt).isNotNull();
        assertThat(pkt.isConfig()).isTrue();
        assertThat(pkt.isKeyFrame()).isFalse();
        assertThat(pkt.payload()).containsExactly(0, 0, 0, 1);
        assertThat(ScrcpyProtocol.readMediaPacket(dis)).isNull();
    }
}
