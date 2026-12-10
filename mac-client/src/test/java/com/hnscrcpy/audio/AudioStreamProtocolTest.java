package com.hnscrcpy.audio;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AudioStreamProtocolTest {

    @Test
    @DisplayName("header write and read round-trip with valid magic")
    void header_roundTrips() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        var expected = new AudioStreamProtocol.AudioMeta(48000, 2, 16);
        AudioStreamProtocol.writeHeader(out, expected);
        assertThat(out.size()).isEqualTo(AudioStreamProtocol.METADATA_SIZE);

        var actual = AudioStreamProtocol.readHeader(new ByteArrayInputStream(out.toByteArray()));
        assertThat(actual).isEqualTo(expected);
        assertThat(actual.bytesPerFrame()).isEqualTo(4);
        assertThat(actual.bytesPerSecond()).isEqualTo(192_000);
    }

    @Test
    @DisplayName("invalid magic number or unsupported version throws IOException")
    void header_rejectsInvalidMagic() {
        ByteBuffer bb = ByteBuffer.allocate(AudioStreamProtocol.METADATA_SIZE).order(ByteOrder.BIG_ENDIAN);
        bb.putInt(0x12345678).putShort((short) 1).putShort((short) 0).putInt(48000).putInt(2).putInt(16);
        assertThatThrownBy(() -> AudioStreamProtocol.readHeader(new ByteArrayInputStream(bb.array())))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("魔数");

        ByteBuffer badVer = ByteBuffer.allocate(AudioStreamProtocol.METADATA_SIZE).order(ByteOrder.BIG_ENDIAN);
        badVer.putInt(AudioStreamProtocol.MAGIC_NUMBER).putShort((short) 99).putShort((short) 0)
                .putInt(48000).putInt(2).putInt(16);
        assertThatThrownBy(() -> AudioStreamProtocol.readHeader(new ByteArrayInputStream(badVer.array())))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("版本");
    }

    @Test
    @DisplayName("PCM frame write/read skips heartbeats, round-trips payloads, and returns -1 on clean EOF")
    void frame_roundTripsAndEof() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] sample1 = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
        byte[] sample2 = new byte[]{10, 20, 30, 40};
        AudioStreamProtocol.writeHeartbeat(out);
        AudioStreamProtocol.writeFrame(out, sample1, 0, sample1.length);
        AudioStreamProtocol.writeHeartbeat(out);
        AudioStreamProtocol.writeFrame(out, sample2, 0, sample2.length);

        ByteArrayInputStream in = new ByteArrayInputStream(out.toByteArray());
        byte[][] holder = new byte[1][];

        int len1 = AudioStreamProtocol.readFrame(in, holder);
        assertThat(len1).isEqualTo(8);
        assertThat(java.util.Arrays.copyOf(holder[0], len1)).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);

        int len2 = AudioStreamProtocol.readFrame(in, holder);
        assertThat(len2).isEqualTo(4);
        assertThat(java.util.Arrays.copyOf(holder[0], len2)).containsExactly(10, 20, 30, 40);

        assertThat(AudioStreamProtocol.readFrame(in, holder)).isEqualTo(-1);
    }

    @Test
    @DisplayName("applyGainS16LE scales, mutes, and clamps without overflow")
    void gain_scalesAndClamps() {
        ByteBuffer bb = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN);
        bb.putShort((short) 1000).putShort((short) 30000).putShort((short) -30000);
        byte[] pcm = bb.array();

        AudioStreamProtocol.applyGainS16LE(pcm, pcm.length, 1.5f);
        ByteBuffer res = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(res.getShort()).isEqualTo((short) 1500);
        assertThat(res.getShort()).isEqualTo(Short.MAX_VALUE);
        assertThat(res.getShort()).isEqualTo(Short.MIN_VALUE);

        AudioStreamProtocol.applyGainS16LE(pcm, pcm.length, 0.0f);
        assertThat(pcm).containsOnly((byte) 0);
    }

    @Test
    @DisplayName("HapMetadata extracts bundleName from .hap zip and ignores unsigned packages")
    void hapMetadata_extractsBundleAndFiltersUnsigned(@TempDir Path dir) throws Exception {
        Path unsignedHap = dir.resolve("entry-default-unsigned.hap");
        Files.writeString(unsignedHap, "dummy");

        Path signedHap = dir.resolve("entry-default-signed.hap");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(signedHap))) {
            zos.putNextEntry(new ZipEntry("module.json"));
            String json = "{\"app\":{\"bundleName\":\"com.custom.myaudio\",\"versionCode\":1}}";
            zos.write(json.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        assertThat(HapMetadata.readBundleName(signedHap)).contains("com.custom.myaudio");
        assertThat(HapMetadata.findSignedHapInDir(dir)).contains(signedHap);
    }
}
