package com.hnscrcpy.device;

import com.hnscrcpy.util.ProcessRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AdbClientTest {

    @Test
    @DisplayName("parses online devices from adb devices output while skipping offline and unauthorized")
    void parseDevices_filtersOnlyOnlineDevices() {
        String out = """
                * daemon not running; starting now at tcp:5037
                * daemon started successfully
                List of devices attached
                192.168.1.50:38123\tdevice
                R5CX123456A\toffline
                emulator-5554\tunauthorized
                USB987654\tdevice
                """;
        assertThat(AdbClient.parseDevices(out))
                .containsExactly("192.168.1.50:38123", "USB987654");
    }

    @Test
    @DisplayName("parses wm size preferring override size over physical size")
    void parseScreenSize_handlesPhysicalAndOverride() {
        assertThat(AdbClient.parseScreenSize("Physical size: 1440x3200\nOverride size: 1080x2400\n"))
                .isPresent().get().isEqualTo(new int[]{1080, 2400});
        assertThat(AdbClient.parseScreenSize("Physical size: 1220x2712\n"))
                .isPresent().get().isEqualTo(new int[]{1220, 2712});
        assertThat(AdbClient.parseScreenSize("error: device not found")).isEmpty();
    }

    @Test
    @DisplayName("pair, connect and describe invoke expected adb commands and tag DevicePlatform.ANDROID")
    void pairConnectDescribe_workWithRunnerSeam() {
        AdbClient client = new AdbClient(Path.of("/fake/adb"), (cmd, timeout) -> {
            String joined = String.join(" ", cmd);
            if (joined.contains("pair")) {
                return new ProcessRunner.Result(0, "Successfully paired to 192.168.1.50:37123\n", "", false, 10);
            }
            if (joined.contains("connect")) {
                return new ProcessRunner.Result(0, "connected to 192.168.1.50:38999\n", "", false, 10);
            }
            if (joined.contains("ro.product.marketname")) {
                return new ProcessRunner.Result(0, "Xiaomi 15 Pro\n", "", false, 10);
            }
            if (joined.contains("ro.product.brand")) {
                return new ProcessRunner.Result(0, "Xiaomi\n", "", false, 10);
            }
            if (joined.contains("ro.build.version.release")) {
                return new ProcessRunner.Result(0, "15\n", "", false, 10);
            }
            return new ProcessRunner.Result(0, "", "", false, 10);
        });

        assertThat(client.pair("192.168.1.50:37123", "123456").ok()).isTrue();
        assertThat(client.connect("192.168.1.50:38999").ok()).isTrue();

        DeviceInfo info = client.describe("192.168.1.50:38999");
        assertThat(info.platform()).isEqualTo(DevicePlatform.ANDROID);
        assertThat(info.isAndroid()).isTrue();
        assertThat(info.isWireless()).isTrue();
        assertThat(info.model()).isEqualTo("Xiaomi 15 Pro");
        assertThat(info.osVersion()).isEqualTo("Android 15");
    }
}
