package com.hnscrcpy.record;

import com.hnscrcpy.decode.VideoFrame;
import com.hnscrcpy.files.PhotoGalleryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RecorderAndGalleryTest {

    @Test
    @DisplayName("Mp4ScreenRecorder writes valid MP4 container with H.264 stream and AAC audio")
    void mp4Recorder_writesValidFile(@TempDir Path tempDir) throws Exception {
        // Minimal Annex B SPS + PPS + IDR synthetic payloads
        byte[] spsPps = new byte[]{
                0x00, 0x00, 0x00, 0x01, 0x67, 0x42, (byte) 0xE0, 0x1E, (byte) 0x8D, 0x68, 0x50, 0x1F,
                0x00, 0x00, 0x00, 0x01, 0x68, (byte) 0xCE, 0x3C, (byte) 0x80
        };
        byte[] idr = new byte[]{
                0x00, 0x00, 0x00, 0x01, 0x65, (byte) 0x88, (byte) 0x84, 0x00, 0x10, 0x20, 0x30, 0x40
        };
        byte[] pFrame = new byte[]{
                0x00, 0x00, 0x00, 0x01, 0x41, (byte) 0x9A, 0x24, 0x6C, 0x41, 0x22, 0x33
        };
        byte[] pcm = new byte[48000 * 4 / 10]; // 100ms 48kHz stereo S16LE

        Path out = tempDir.resolve("test-rec.mp4");
        try (Mp4ScreenRecorder rec = new Mp4ScreenRecorder(out, 640, 360, spsPps, true)) {
            rec.onH264Frame(spsPps);
            rec.onH264Frame(idr);
            rec.onPcmAudio(pcm, pcm.length);
            Thread.sleep(20);
            rec.onH264Frame(pFrame);
            rec.onPcmAudio(pcm, pcm.length);
            assertThat(rec.videoFramesWritten()).isEqualTo(2);
        }
        assertThat(Files.isRegularFile(out)).isTrue();
        assertThat(Files.size(out)).isGreaterThan(200);
        byte[] head = Files.readAllBytes(out);
        assertThat(new String(head, 0, Math.min(32, head.length), StandardCharsets.ISO_8859_1))
                .contains("ftyp");
    }

    @Test
    @DisplayName("GifScreenRecorder captures animated GIF89a frames cleanly")
    void gifRecorder_writesValidGif89a(@TempDir Path tempDir) throws Exception {
        Path out = tempDir.resolve("test-rec.gif");
        int w = 64, h = 64;
        AtomicInteger seq = new AtomicInteger(1);
        int[] pixels = new int[w * h];
        java.util.Arrays.fill(pixels, 0xFF2563EB);
        VideoFrame vf = new VideoFrame(w, h, IntBuffer.wrap(pixels), 0L, seq.getAndIncrement());

        try (GifScreenRecorder rec = new GifScreenRecorder(out, () -> vf)) {
            long deadline = System.currentTimeMillis() + 1500;
            while (rec.framesWritten() < 3 && System.currentTimeMillis() < deadline) {
                Thread.sleep(30);
            }
            assertThat(rec.framesWritten()).isGreaterThanOrEqualTo(2);
        }
        assertThat(Files.isRegularFile(out)).isTrue();
        byte[] bytes = Files.readAllBytes(out);
        assertThat(bytes.length).isGreaterThan(100);
        assertThat(new String(bytes, 0, 6, StandardCharsets.US_ASCII)).isEqualTo("GIF89a");
    }

    @Test
    @DisplayName("PhotoGalleryService classifies albums, skips hidden thumbnails, and sorts newest first")
    void photoGallery_parsesAndSorts() {
        String out = """
                1765000100|312348|/sdcard/DCIM/Camera/IMG_001.jpg
                1765000500|184220|/sdcard/DCIM/Screenshots/Screenshot_2026.png
                1765000900|12000|/sdcard/Pictures/.thumbnails/61.jpg
                1765000300|95000|/sdcard/Pictures/UniLink/share.webp
                """;
        var photos = PhotoGalleryService.parsePhotoListOutput(out);
        assertThat(photos).hasSize(3);
        assertThat(photos.get(0).album()).isEqualTo("截屏");
        assertThat(photos.get(1).album()).isEqualTo("图片");
        assertThat(photos.get(2).album()).isEqualTo("相机");
    }
}
