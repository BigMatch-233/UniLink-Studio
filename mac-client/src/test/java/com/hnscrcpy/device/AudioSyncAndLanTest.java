package com.hnscrcpy.device;

import com.hnscrcpy.audio.AudioStreamProtocol;
import com.hnscrcpy.audio.AudioSyncService;
import com.hnscrcpy.audio.PcmAudioOutput;
import com.hnscrcpy.util.AppConfig;
import com.hnscrcpy.util.ProcessRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class AudioSyncAndLanTest {

    @Test
    @DisplayName("AudioSyncService establishes rport, receives PCM stream, and stops companion without changing phone volume")
    void audioSync_fullLifecycle(@TempDir Path dir) throws Exception {
        List<String> executed = new CopyOnWriteArrayList<>();
        AtomicInteger capturedLocalPort = new AtomicInteger(-1);
        CountDownLatch startedAbility = new CountDownLatch(1);
        CountDownLatch pcmReceived = new CountDownLatch(1);

        HdcClient hdc = new HdcClient(Path.of("/opt/hdc"), (cmd, timeout) -> {
            String joined = String.join(" ", cmd);
            executed.add(joined);
            if (joined.contains("bm dump -n com.unilink.companion")) {
                return new ProcessRunner.Result(0, "{\"bundleName\":\"com.unilink.companion\"}", "", false, 5);
            }
            if (joined.contains(" rport tcp:19960 tcp:")) {
                String last = cmd.get(cmd.size() - 1);
                capturedLocalPort.set(Integer.parseInt(last.substring("tcp:".length())));
                return new ProcessRunner.Result(0, "Forwardport result:OK\n", "", false, 5);
            }
            if (joined.contains("--ps unilinkAction startAudio")) {
                startedAbility.countDown();
                return new ProcessRunner.Result(0, "start ability successfully.\n", "", false, 5);
            }
            return new ProcessRunner.Result(0, "", "", false, 5);
        });

        ByteArrayOutputStream playedPcm = new ByteArrayOutputStream();
        PcmAudioOutput fakeOutput = new PcmAudioOutput() {
            @Override
            public void open(AudioStreamProtocol.AudioMeta meta) {
                assertThat(meta.sampleRate()).isEqualTo(48000);
                assertThat(meta.channels()).isEqualTo(2);
            }

            @Override
            public void write(byte[] pcm, int len) {
                playedPcm.write(pcm, 0, len);
                pcmReceived.countDown();
            }

            @Override
            public int availableBufferBytes() {
                return 8192;
            }

            @Override
            public void close() {
            }
        };

        AppConfig cfg = AppConfig.load(dir.resolve("config.properties"));
        cfg.setRestoreVolume(6);

        try (AudioSyncService svc = new AudioSyncService("192.168.1.50:38888", hdc, cfg,
                () -> fakeOutput, s -> { }, b -> { })) {
            svc.startAsync();
            assertThat(startedAbility.await(5, TimeUnit.SECONDS)).isTrue();
            int localPort = capturedLocalPort.get();
            assertThat(localPort).isPositive();

            // 模拟鸿蒙手机 UniLink C++ 引擎连入 rport 隧道按 ULKA v1 推流
            try (Socket phoneClient = new Socket("127.0.0.1", localPort)) {
                AudioStreamProtocol.writeHeader(phoneClient.getOutputStream(),
                        new AudioStreamProtocol.AudioMeta(48000, 2, 16));
                assertThat(AudioStreamProtocol.readAck(phoneClient.getInputStream())).isTrue();

                byte[] frame = new byte[]{0x10, 0x20, 0x30, 0x40, 0x50, 0x60, 0x70, 0x01};
                AudioStreamProtocol.writeFrame(phoneClient.getOutputStream(), frame, 0, frame.length);
                assertThat(pcmReceived.await(5, TimeUnit.SECONDS)).isTrue();
            }

            svc.stop();
        }

        assertThat(playedPcm.toByteArray()).containsExactly(0x10, 0x20, 0x30, 0x40, 0x50, 0x60, 0x70, 0x01);
        assertThat(executed).anyMatch(c -> c.contains("aa force-stop com.unilink.companion"));
        assertThat(executed).noneMatch(c -> c.contains("restoreVolume"));
    }

    @Test
    @DisplayName("LanScanner extracts host and probes open TCP port")
    void lanScanner_probesOpenPort() throws Exception {
        assertThat(LanScanner.extractHost("192.168.1.50:41234")).isEqualTo("192.168.1.50");
        assertThat(LanScanner.extractHost("192.168.1.50")).isEqualTo("192.168.1.50");

        try (ServerSocket ss = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
            int openPort = ss.getLocalPort();
            int closedPort = openPort == 65000 ? 65001 : openPort + 1;
            List<Integer> found = LanScanner.findOpenTcpPorts(
                    "127.0.0.1", List.of(openPort, closedPort), 200);
            assertThat(found).contains(openPort);
        }
    }
}
