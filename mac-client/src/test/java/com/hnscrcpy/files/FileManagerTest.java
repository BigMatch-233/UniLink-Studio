package com.hnscrcpy.files;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FileManagerTest {

    @Test
    @DisplayName("UnixLsParser parses toybox ISO and BSD ls -la output with spaces and symlinks")
    void unixLsParser_parsesBothFormats() {
        String out = """
                total 128
                drwxrwx--- 4 u0_a123 media_rw 3488 2026-12-01 10:22 .
                drwxrwx--- 4 u0_a123 media_rw 3488 2026-12-01 10:22 ..
                drwxrwx--- 2 u0_a123 media_rw 4096 2026-12-02 09:15 Camera
                -rw-rw---- 1 u0_a123 media_rw 2097152 2026-12-03 18:30 My Photo 01.jpg
                lrwxrwxrwx 1 root root 11 Dec  1 10:22 sdcard -> /storage/emulated/0
                -rw-r--r-- 1 root root 512 Dec  5 2026 notes.txt
                """;
        List<RemoteFileEntry> entries = UnixLsParser.parse("/sdcard/DCIM", out);
        assertThat(entries).hasSize(4);
        // Directories first, sorted alphabetically
        assertThat(entries.get(0).name()).isEqualTo("Camera");
        assertThat(entries.get(0).directory()).isTrue();
        assertThat(entries.get(0).path()).isEqualTo("/sdcard/DCIM/Camera");

        assertThat(entries.get(1).name()).isEqualTo("sdcard");
        assertThat(entries.get(1).directory()).isTrue();

        assertThat(entries.get(2).name()).isEqualTo("My Photo 01.jpg");
        assertThat(entries.get(2).directory()).isFalse();
        assertThat(entries.get(2).sizeBytes()).isEqualTo(2_097_152L);
        assertThat(entries.get(2).formattedSize()).isEqualTo("2.0 MB");

        assertThat(entries.get(3).name()).isEqualTo("notes.txt");
        assertThat(entries.get(3).formattedSize()).isEqualTo("512 B");
    }

    @Test
    @DisplayName("HarmonyFileProtocol streams binary frames and decodes UTF-8 Chinese filenames accurately")
    void harmonyFileProtocol_roundTrip() throws Exception {
        byte[] content = "Hello UniLink 鸿蒙无线互传!".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            HarmonyFileProtocol.writeStreamFrame(
                    dos,
                    HarmonyFileProtocol.MSG_FILE_TO_PHONE,
                    "测试照片 01.png",
                    new ByteArrayInputStream(content),
                    content.length);
        }

        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()));
        HarmonyFileProtocol.FrameHeader h = HarmonyFileProtocol.readHeader(dis);
        assertThat(h).isNotNull();
        assertThat(h.type()).isEqualTo(HarmonyFileProtocol.MSG_FILE_TO_PHONE);
        assertThat(h.name()).isEqualTo("测试照片 01.png");
        assertThat(h.payloadLen()).isEqualTo(content.length);

        ByteArrayOutputStream received = new ByteArrayOutputStream();
        HarmonyFileProtocol.copyExact(dis, received, h.payloadLen());
        assertThat(received.toByteArray()).isEqualTo(content);
        assertThat(HarmonyFileProtocol.readHeader(dis)).isNull();
    }

    @Test
    @DisplayName("HarmonyFileHub parses companion inbox TSV response")
    void harmonyFileHub_parsesInboxList() {
        List<RemoteFileEntry> items = HarmonyFileHub.parseInboxList(
                "report.pdf\t1048576\t1765000000000\nphoto.jpg\t2048\t1765100000000\n");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).name()).isEqualTo("photo.jpg");
        assertThat(items.get(0).path()).isEqualTo("companion://inbox/photo.jpg");
        assertThat(items.get(1).name()).isEqualTo("report.pdf");
        assertThat(items.get(1).formattedSize()).isEqualTo("1.0 MB");
    }
}
