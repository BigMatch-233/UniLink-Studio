package com.hnscrcpy.monitor;

import com.hnscrcpy.device.DevicePlatform;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class HardwareMonitorServiceTest {

    @Test
    @DisplayName("parseAndroidSnapshot parses per-core CPU, GPU gpubusy/VRAM, thermal, battery, and SurfaceFlinger FPS")
    void parseAndroidSnapshot_extractsRealMetrics() {
        Map<String, long[]> prevCpu = HardwareMonitorService.parseProcStat("""
                cpu  1000 0 500 8500 0 0 0 0 0 0
                cpu0 200 0 100 1700 0 0 0 0 0 0
                cpu1 200 0 100 1700 0 0 0 0 0 0
                """);

        String shellOut = """
                @@SOC@@
                SM8475|taro|arm64-v8a
                @@STAT@@
                cpu  1300 0 700 9000 0 0 0 0 0 0
                cpu0 350 0 150 2000 0 0 0 0 0 0
                cpu1 220 0 120 2160 0 0 0 0 0 0
                @@FREQ@@
                0:1804800:1804800
                1:2496000:2995200
                @@MEM@@
                MemTotal:       11432144 kB
                MemFree:          103356 kB
                MemAvailable:    4251600 kB
                @@GPU@@
                BUSY= 150000 1000000
                PCT=
                CLK=587
                Global total: 1404882944
                @@THERMAL@@
                cpuss-0=41400
                cpu-1-5=43200
                gpuss-0=38200
                battery=35700
                @@BATTERY@@
                Current Battery Service state:
                  AC powered: true
                  USB powered: false
                  Wireless powered: false
                  Max charging current: 5000000
                  Max charging voltage: 9000000
                  status: 2
                  level: 68
                  voltage: 4120
                  temperature: 365
                SYS_CURR=4500000
                SYS_VOLT=4120000
                @@FPS@@
                8333333
                LAYER=com.demo/Main#1
                0 100000000000 0
                0 100016666666 0
                0 100033333333 0
                0 100050000000 0
                0 100066666666 0
                0 100083333333 0
                0 100100000000 0
                """;

        HardwareSnapshot s = HardwareMonitorService.parseAndroidSnapshot("dev-1", shellOut, prevCpu);
        assertThat(s.platform()).isEqualTo(DevicePlatform.ANDROID);
        assertThat(s.socInfo()).contains("SM8475");
        assertThat(s.totalCpuPercent()).isCloseTo(50.0, within(0.1));
        assertThat(s.cores()).hasSize(2);
        assertThat(s.cores().get(0).usagePercent()).isCloseTo(40.0, within(0.1));
        assertThat(s.cores().get(0).curFreqKhz()).isEqualTo(1804800);
        assertThat(s.cores().get(1).maxFreqKhz()).isEqualTo(2995200);
        assertThat(s.gpuPercent()).isCloseTo(15.0, within(0.1));
        assertThat(s.gpuFreqMhz()).isEqualTo(587);
        assertThat(s.gpuMemBytes()).isEqualTo(1404882944L);
        assertThat(s.cpuTempC()).isCloseTo(43.2, within(0.1));
        assertThat(s.gpuTempC()).isCloseTo(38.2, within(0.1));
        assertThat(s.batteryLevel()).isEqualTo(68);
        assertThat(s.batteryTempC()).isCloseTo(36.5, within(0.1));
        assertThat(s.charging()).isTrue();
        assertThat(s.powerWatts()).isCloseTo(18.54, within(0.1));
        assertThat(s.chargeStateLabel()).isEqualTo("快充中");
        assertThat(s.refreshRateHz()).isEqualTo(120);
        assertThat(s.fps()).isCloseTo(60.0, within(1.0));
    }

    @Test
    @DisplayName("parseHarmonySnapshot parses HarmonyOS hidumper battery, voltage/current wattage, memory, and per-core CPU")
    void parseHarmonySnapshot_extractsRealMetrics() {
        Map<String, long[]> prevCpu = HardwareMonitorService.parseProcStat("""
                cpu  1000 0 1000 8000 0 0 0 0 0 0
                cpu0 500 0 500 4000 0 0 0 0 0 0
                """);

        String shellOut = """
                @@SOC@@
                SLY-AL00|OpenHarmony-7.0.0.111
                @@STAT@@
                cpu  1200 0 1100 8700 0 0 0 0 0 0
                cpu0 600 0 600 4800 0 0 0 0 0 0
                @@MEM@@
                MemTotal:       11920176 kB
                MemFree:          394364 kB
                MemAvailable:    2774016 kB
                @@BATTERY@@
                capacity: 85
                chargingStatus: 1
                pluggedType: 1
                voltage: 4250000
                nowCurrent: 5200
                temperature: 280
                """;

        HardwareSnapshot s = HardwareMonitorService.parseHarmonySnapshot("192.168.2.4:34569", shellOut, prevCpu);
        assertThat(s.platform()).isEqualTo(DevicePlatform.HARMONY);
        assertThat(s.socInfo()).contains("SLY-AL00");
        assertThat(s.totalCpuPercent()).isCloseTo(30.0, within(0.1));
        assertThat(s.cores()).hasSize(1);
        assertThat(s.batteryLevel()).isEqualTo(85);
        assertThat(s.batteryTempC()).isCloseTo(28.0, within(0.1));
        assertThat(s.voltageV()).isCloseTo(4.25, within(0.01));
        assertThat(s.powerWatts()).isCloseTo(22.1, within(0.1));
        assertThat(s.chargeStateLabel()).isEqualTo("快充中");
        assertThat(s.memTotalKb()).isEqualTo(11920176L);
    }

    @Test
    @DisplayName("clampRefreshHz and formatSleepSeconds safely bound custom refresh rates between 0.5 and 20 Hz")
    void refreshRateBounds_clampedProperly() {
        assertThat(HardwareMonitorService.clampRefreshHz(0.1)).isEqualTo(0.5);
        assertThat(HardwareMonitorService.clampRefreshHz(5.0)).isEqualTo(5.0);
        assertThat(HardwareMonitorService.clampRefreshHz(50.0)).isEqualTo(20.0);
        assertThat(HardwareMonitorService.clampRefreshHz(-3.0)).isEqualTo(5.0);
        assertThat(HardwareMonitorService.formatSleepSeconds(1.0)).isEqualTo("0.994");
        assertThat(HardwareMonitorService.formatSleepSeconds(10.0)).isEqualTo("0.094");
    }
}
