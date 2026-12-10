package com.hnscrcpy.lab;

import com.hnscrcpy.ui.HighRiskGateDialog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GeekLabServicesTest {

    @Test
    @DisplayName("SystemPackageShield blocks fatal core Android/MIUI/Harmony packages and permits safe packages")
    void systemPackageShield_blocksFatalPackages() {
        assertThat(SystemPackageShield.isProtected("android")).isTrue();
        assertThat(SystemPackageShield.isProtected("com.android.systemui")).isTrue();
        assertThat(SystemPackageShield.isProtected("com.android.settings")).isTrue();
        assertThat(SystemPackageShield.isProtected("com.miui.home")).isTrue();
        assertThat(SystemPackageShield.isProtected("com.miui.securitycenter")).isTrue();
        assertThat(SystemPackageShield.isProtected("com.android.internal.telephony")).isTrue();
        assertThat(SystemPackageShield.checkBlocked("com.miui.home")).isPresent();

        assertThat(SystemPackageShield.isProtected("com.miui.analytics")).isFalse();
        assertThat(SystemPackageShield.isProtected("com.example.demoapp")).isFalse();
        assertThat(SystemPackageShield.checkBlocked("com.miui.analytics")).isEmpty();
    }

    @Test
    @DisplayName("HighRiskGateDialog strictly requires exact manual input '确认'")
    void highRiskGate_requiresExactConfirmPhrase() {
        assertThat(HighRiskGateDialog.isValidConfirmPhrase("确认")).isTrue();
        assertThat(HighRiskGateDialog.isValidConfirmPhrase(" 确认 ")).isTrue();
        assertThat(HighRiskGateDialog.isValidConfirmPhrase("")).isFalse();
        assertThat(HighRiskGateDialog.isValidConfirmPhrase("确定")).isFalse();
        assertThat(HighRiskGateDialog.isValidConfirmPhrase("confirm")).isFalse();
        assertThat(HighRiskGateDialog.isValidConfirmPhrase("确认1")).isFalse();
        assertThat(HighRiskGateDialog.isValidConfirmPhrase(null)).isFalse();
    }

    @Test
    @DisplayName("LabOperationLog persists operations and returns newest entries first with undo commands")
    void operationLog_persistsAndLoads(@TempDir Path dir) {
        LabOperationLog log = new LabOperationLog(dir.resolve("history.tsv"));
        log.record("sn-1", "1级", "动画缩放 0.5x", "anim=0.5", "settings put global window_animation_scale 1.0");
        log.record("sn-1", "3级高危", "冻结系统应用", "com.miui.analytics", "pm enable 'com.miui.analytics'");

        var entries = log.loadRecent(10);
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).riskLevel()).isEqualTo("3级高危");
        assertThat(entries.get(0).target()).isEqualTo("com.miui.analytics");
        assertThat(entries.get(0).hasUndo()).isTrue();
        assertThat(entries.get(1).title()).isEqualTo("动画缩放 0.5x");

        log.clear();
        assertThat(log.loadRecent(10)).isEmpty();
    }

    @Test
    @DisplayName("DeviceTweaksService parses managed packages, base APK path, and wm display metrics")
    void deviceTweaks_parsesOutputsAndEnforcesShield(@TempDir Path dir) {
        String pmOut = """
                @@USER@@
                package:com.tencent.mm
                @@SYS@@
                package:com.android.settings
                package:com.miui.analytics
                @@DIS@@
                package:com.miui.analytics
                """;
        var apps = DeviceTweaksService.parseManagedPackages(pmOut, Map.of("com.tencent.mm", "微信"));
        assertThat(apps).hasSize(3);
        // 已冻结优先排最前，其次第三方用户应用，再系统应用
        assertThat(apps.get(0).packageName()).isEqualTo("com.miui.analytics");
        assertThat(apps.get(0).disabled()).isTrue();
        assertThat(apps.get(1).packageName()).isEqualTo("com.tencent.mm");
        assertThat(apps.get(1).label()).isEqualTo("微信");
        assertThat(apps.get(1).systemApp()).isFalse();
        assertThat(apps.get(2).packageName()).isEqualTo("com.android.settings");
        assertThat(apps.get(2).systemApp()).isTrue();

        String pmPath = """
                package:/data/app/~~abc/com.demo/split_config.arm64_v8a.apk
                package:/data/app/~~abc/com.demo/base.apk
                """;
        assertThat(DeviceTweaksService.parseFirstApkPath(pmPath))
                .isEqualTo("/data/app/~~abc/com.demo/base.apk");

        var metrics = DeviceTweaksService.parseDisplayMetrics("""
                Physical size: 1440x3200
                Override size: 1080x2400
                Physical density: 560
                Override density: 440
                """);
        assertThat(metrics.physicalW()).isEqualTo(1440);
        assertThat(metrics.activeW()).isEqualTo(1080);
        assertThat(metrics.physicalDpi()).isEqualTo(560);
        assertThat(metrics.activeDpi()).isEqualTo(440);

        // 保护盾拦截测试（不依赖真实 adb）
        DeviceTweaksService svc = new DeviceTweaksService(new LabOperationLog(dir.resolve("h.tsv")));
        var blockedRes = svc.freezePackage(null, "sn-1", "com.android.systemui");
        assertThat(blockedRes.ok()).isFalse();
    }

    @Test
    @DisplayName("DeviceTweaksService parses device profiles, focused app, battery details, dp->DPI, and tuning state")
    void deviceTweaks_parsesLab20Outputs() {
        var androidProf = DeviceTweaksService.parseAndroidProfile("""
                brand=Redmi
                market=Redmi K60
                model=23013RK75C
                device=mondrian
                rel=15
                sdk=35
                board=ABC1234567
                abi=arm64-v8a
                fp=Redmi/mondrian/mondrian:15/AQ3A
                kernel=5.10.198-android12
                uptime=90061.4
                storage=/dev/block/dm-0 220G 88G 132G 40% /data
                wm=Physical size: 1440x3200 | Physical density: 560
                bat=  level: 82   temperature: 345
                """);
        assertThat(androidProf.brand()).isEqualTo("Redmi");
        assertThat(androidProf.model()).contains("Redmi K60");
        assertThat(androidProf.osVersion()).isEqualTo("Android 15 (API 35)");
        assertThat(androidProf.displayInfo()).isEqualTo("1440×3200 · 560 DPI");
        assertThat(androidProf.uptime()).contains("1 天 1 小时");

        var harmonyProf = DeviceTweaksService.parseHarmonyProfile(
                "brand=HUAWEI\nmarket=nova 15 Ultra\nmodel=SLY-AL00\nos=SLY-AL00 7.0.0.111\napi=26\nabi=aarch64\nkernel=6.6.0\nuptime=3660.0\n",
                "activeMode: 1320x2856, refreshRate=120",
                "capacity: 77\nvoltage: 4102107\ntemperature: 330\nnowCurrent: -250\nchargingStatus: 0\nhealthState: 1\npluggedType: 0\n");
        assertThat(harmonyProf.model()).contains("nova 15 Ultra");
        assertThat(harmonyProf.displayInfo()).isEqualTo("1320x2856 @ 120Hz");
        assertThat(harmonyProf.batteryInfo()).contains("77%");

        var focus = DeviceTweaksService.parseFocusedApp(
                "mCurrentFocus=Window{a1b2 u0 com.tencent.mm/com.tencent.mm.ui.LauncherUI}");
        assertThat(focus.packageName()).isEqualTo("com.tencent.mm");
        assertThat(focus.activity()).isEqualTo("com.tencent.mm.ui.LauncherUI");

        assertThat(DeviceTweaksService.computeDpiForDp(1080, 2400, 411)).isEqualTo(420);

        var bat = DeviceTweaksService.parseAndroidBattery("""
                AC powered: false
                USB powered: true
                level: 68
                status: 2
                health: 2
                voltage: 4210
                temperature: 356
                @@CUR@@
                1500000
                """);
        assertThat(bat.level()).isEqualTo(68);
        assertThat(bat.tempC()).isEqualTo(35.6);
        assertThat(bat.statusText()).isEqualTo("充电中");
        assertThat(bat.pluggedText()).contains("USB");

        var tuning = DeviceTweaksService.parseTuningState("""
                font=1.15
                win=0.5
                trans=0.5
                anim=0.0
                timeout=300000
                """);
        assertThat(tuning.fontScale()).isEqualTo(1.15);
        assertThat(tuning.animatorScale()).isEqualTo(0.0);
        assertThat(tuning.screenTimeoutSec()).isEqualTo(300);
    }

    @Test
    @DisplayName("LabScriptRunner executes variables, repeat blocks, for /l loops, and prefix stripping")
    void labScriptRunner_executesControlFlow(@TempDir Path dir) {
        LabScriptRunner runner = new LabScriptRunner(dir.resolve("scripts"));
        assertThat(runner.listScripts()).isNotEmpty();

        java.util.List<String> executed = new java.util.ArrayList<>();
        java.util.List<String> logs = new java.util.ArrayList<>();
        String script = """
                @echo off
                # comment line
                set KEY=3
                adb shell input keyevent %KEY%
                repeat 2
                  hdc shell echo iter_%ITER%
                end
                for /l %%i in (1,1,2) do adb shell echo loop_%%i
                """;
        runner.executeWithExecutor(script, cmd -> {
            executed.add(cmd);
            return "ok:" + cmd;
        }, new java.util.concurrent.atomic.AtomicBoolean(false), logs::add);

        assertThat(executed).containsExactly(
                "input keyevent 3",
                "echo iter_1",
                "echo iter_2",
                "echo loop_1",
                "echo loop_2");
        assertThat(logs).anyMatch(l -> l.contains("脚本执行完成"));
    }
}
