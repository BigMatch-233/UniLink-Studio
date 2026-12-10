package com.hnscrcpy.sync;

import com.hnscrcpy.android.AndroidAppCatalog;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.DevicePlatform;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SyncServicesTest {

    @Test
    @DisplayName("OtpExtractor extracts Chinese and English verification codes while rejecting non-OTP numbers")
    void otpExtractor_handlesCommonFormatsAndRejectsNoise() {
        assertThat(OtpExtractor.extract("【微信】验证码：482910，5分钟内有效，请勿泄露。"))
                .contains("482910");
        assertThat(OtpExtractor.extract("您的登录动态码为 7391，如非本人操作请忽略"))
                .contains("7391");
        assertThat(OtpExtractor.extract("883421 is your Google verification code."))
                .contains("883421");
        assertThat(OtpExtractor.extract("Your Apple ID security code: 509124"))
                .contains("509124");
        // Non-OTP messages must NOT match
        assertThat(OtpExtractor.extract("您在2026年消费了1998元，订单号883721已发货")).isEmpty();
        assertThat(OtpExtractor.extract("明天上午1030开会")).isEmpty();
    }

    @Test
    @DisplayName("NotificationSyncService parses Android dumpsys notification records, extracts OTP and filters ongoing noise")
    void parseAndroidNotifications_parsesRecordsAndFiltersSystemNoise() {
        DeviceInfo dev = new DeviceInfo("192.168.1.50:38123", "Xiaomi 15", "Android 15", DevicePlatform.ANDROID);
        String dump = """
                NotificationRecord(0x1234 pkg=com.android.systemui user=UserHandle{0} id=1 key=0|com.android.systemui|1|null|1000)
                  postTime=1765000001000
                  flags=ONGOING_EVENT|NO_CLEAR
                  android.title=String (USB debugging connected)
                  android.text=String (Tap to turn off)
                NotificationRecord(0x2222 pkg=com.xiaomi.mirror user=UserHandle{0} id=4 key=0|com.xiaomi.mirror|4|null|1000)
                  postTime=1765000001500
                  flags=NO_CLEAR|FOREGROUND_SERVICE|CAN_COLORIZE
                  android.title=String (“跨屏协同服务”正在运行)
                  android.text=String (点按即可了解详情或停止应用。)
                NotificationRecord(0x3333 pkg=com.tencent.mm user=UserHandle{0} id=5 key=0|com.tencent.mm|5|null|1002)
                  postTime=1765000001600
                  flags=GROUP_SUMMARY|AUTOGROUP_SUMMARY
                  android.title=String (微信)
                  android.text=String (2条新消息)
                NotificationRecord(0x5678 pkg=com.android.mms user=UserHandle{0} id=2 key=0|com.android.mms|2|null|1001)
                  postTime=1765000002000
                  flags=AUTO_CANCEL|SHOW_LIGHTS
                  android.title=String (10690001)
                  android.text=String (【阿里云】验证码：629401，请于5分钟内输入)
                NotificationRecord(0x9999 pkg=com.tencent.mm user=UserHandle{0} id=3 key=0|com.tencent.mm|3|null|1002)
                  postTime=1765000003000
                  flags=AUTO_CANCEL
                  android.title=String (张三)
                  android.bigText=String (晚上一起吃饭吗？)
                """;
        var list = NotificationSyncService.parseAndroidNotifications(dev, dump);
        assertThat(list).hasSize(2);
        assertThat(list.get(0).packageName()).isEqualTo("com.android.mms");
        assertThat(list.get(0).appName()).isEqualTo("短信");
        assertThat(list.get(0).otpCode()).isEqualTo("629401");
        assertThat(list.get(1).packageName()).isEqualTo("com.tencent.mm");
        assertThat(list.get(1).appName()).isEqualTo("微信");
        assertThat(list.get(1).title()).isEqualTo("张三");
        assertThat(list.get(1).content()).isEqualTo("晚上一起吃饭吗？");
        assertThat(list.get(1).hasOtp()).isFalse();
    }

    @Test
    @DisplayName("AndroidAppCatalog parses scrcpy v3.1 list_apps output (*=system, -=user) with user apps prioritized")
    void androidAppCatalog_parsesScrcpyListApps() {
        String out = """
                 * Settings                        com.android.settings
                 - 微信                             com.tencent.mm
                 - 哔哩哔哩                         tv.danmaku.bili
                """;
        var apps = AndroidAppCatalog.parseScrcpyApps(out);
        assertThat(apps).hasSize(3);
        assertThat(apps.get(0).systemApp()).isFalse();
        assertThat(apps.get(1).systemApp()).isFalse();
        assertThat(apps.get(2).systemApp()).isTrue();
        assertThat(apps.get(2).packageName()).isEqualTo("com.android.settings");
        assertThat(apps.stream().map(AndroidAppCatalog.AppItem::packageName))
                .contains("com.tencent.mm", "tv.danmaku.bili", "com.android.settings");
    }
}
