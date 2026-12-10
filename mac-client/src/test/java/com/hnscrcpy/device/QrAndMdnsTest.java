package com.hnscrcpy.device;

import com.hnscrcpy.util.QrCodeGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QrAndMdnsTest {

    @Test
    @DisplayName("QrCodeGenerator builds valid square matrix with standard finder patterns for Android pairing payload")
    void qrCode_generatesValidMatrixWithFinders() {
        String payload = QrCodeGenerator.androidPairingPayload("ADB_WIFI_UniLink_A1B2C3", "Xy92Kp4M");
        assertThat(payload).isEqualTo("WIFI:T:ADB;S:ADB_WIFI_UniLink_A1B2C3;P:Xy92Kp4M;;");

        boolean[][] m = QrCodeGenerator.encode(payload);
        int n = m.length;
        assertThat(n).isGreaterThanOrEqualTo(29);
        assertThat(m[0].length).isEqualTo(n);
        // Top-left finder pattern center (3,3) and outer ring (0,0) are black; ring (1,1) is white
        assertThat(m[0][0]).isTrue();
        assertThat(m[3][3]).isTrue();
        assertThat(m[1][1]).isFalse();
        // Top-right & bottom-left finder centers are black
        assertThat(m[3][n - 4]).isTrue();
        assertThat(m[n - 4][3]).isTrue();
    }

    @Test
    @DisplayName("AdbMdnsDiscovery parses both _adb-tls-connect and _adb-tls-pairing services cleanly")
    void mdnsServices_parseConnectAndPairing() {
        String out = """
                List of discovered mdns services
                adb-R5CX123456-abcde\t_adb-tls-connect._tcp.\t192.168.1.50:38123
                ADB_WIFI_UniLink_A1B2C3\t_adb-tls-pairing._tcp\t192.168.1.50:37456
                local-loop\t_adb-tls-connect._tcp\t127.0.0.1:5555
                """;
        var parsed = AdbMdnsDiscovery.parseMdnsServices(out);
        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(0).kind()).isEqualTo(AdbMdnsDiscovery.ServiceKind.CONNECT);
        assertThat(parsed.get(0).address()).isEqualTo("192.168.1.50:38123");
        assertThat(parsed.get(0).host()).isEqualTo("192.168.1.50");
        assertThat(parsed.get(0).port()).isEqualTo(38123);

        assertThat(parsed.get(1).kind()).isEqualTo(AdbMdnsDiscovery.ServiceKind.PAIRING);
        assertThat(parsed.get(1).instanceName()).isEqualTo("ADB_WIFI_UniLink_A1B2C3");
    }
}
