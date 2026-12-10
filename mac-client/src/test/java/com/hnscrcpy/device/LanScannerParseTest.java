package com.hnscrcpy.device;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LanScannerParseTest {

    @Test
    @DisplayName("extractHost and extractPort handle host:port, host-only, and invalid values")
    void parseHostAndPort() {
        assertThat(LanScanner.extractHost("192.168.2.4:34569")).isEqualTo("192.168.2.4");
        assertThat(LanScanner.extractPort("192.168.2.4:34569")).isEqualTo(34569);

        assertThat(LanScanner.extractHost("192.168.2.4")).isEqualTo("192.168.2.4");
        assertThat(LanScanner.extractPort("192.168.2.4")).isEqualTo(-1);

        assertThat(LanScanner.extractPort("192.168.2.4:99999")).isEqualTo(-1);
        assertThat(LanScanner.extractPort("192.168.2.4:abc")).isEqualTo(-1);
        assertThat(LanScanner.extractHost(null)).isEmpty();
        assertThat(LanScanner.extractPort(null)).isEqualTo(-1);
    }
}
