package com.hnscrcpy.lab;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 致命系统核心包保护盾（硬编码不可绕过）：
 * 即使在 3 级高危实验室手动输入「确认」解锁后，任何试图冻结或卸载以下致命系统包的操作
 * 都会被本保护盾直接拒绝，从底层防止卡米/无限重启/无法解锁/丢失调试通道等变砖风险。
 */
public final class SystemPackageShield {

    private static final Set<String> FATAL_EXACT = Set.of(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.phone",
            "com.android.server.telecom",
            "com.android.shell",
            "com.android.providers.settings",
            "com.android.providers.telephony",
            "com.android.providers.contacts",
            "com.android.providers.media",
            "com.android.providers.media.module",
            "com.android.externalstorage",
            "com.android.documentsui",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.keychain",
            "com.android.launcher3",
            "com.android.webview",
            "com.google.android.webview",
            "com.android.bluetooth",
            "com.android.networkstack",
            "com.android.networkstack.tethering",
            "com.android.wifi.resources",
            "com.android.se",
            "com.android.nfc",
            // 小米 / 红米 HyperOS 核心防卡米包
            "com.miui.home",
            "com.miui.securitycenter",
            "com.miui.securitycore",
            "com.miui.packageinstaller",
            "com.miui.powerkeeper",
            "com.miui.rom",
            "com.miui.core",
            "com.miui.system",
            "com.xiaomi.finddevice",
            "com.xiaomi.account",
            "com.lbe.security.miui",
            // OPPO / vivo / 三星 / 华为 核心桌面与安装器
            "com.coloros.launcher",
            "com.bbk.launcher2",
            "com.sec.android.app.launcher",
            "com.huawei.android.launcher",
            "com.ohos.launcher",
            "com.ohos.systemui",
            "com.ohos.settings"
    );

    private static final List<String> FATAL_PREFIXES = List.of(
            "com.android.internal.",
            "com.android.server.",
            "com.android.inputmethod.",
            "com.qualcomm.qti.telephony",
            "com.qualcomm.location",
            "com.mediatek.ims",
            "com.ohos.sceneboard"
    );

    private SystemPackageShield() {
    }

    /** 若该包名属于致命核心系统组件，返回拦截原因；否则返回 empty。 */
    public static Optional<String> checkBlocked(String packageName) {
        if (packageName == null || packageName.isBlank()) {
            return Optional.of("包名不能为空");
        }
        String pkg = packageName.trim();
        if (FATAL_EXACT.contains(pkg)) {
            return Optional.of("核心保护盾已拦截「" + pkg + "」：该组件为系统关键进程，冻结/卸载极易导致无限重启、黑屏或失去桌面/安装器，禁止操作！");
        }
        for (String prefix : FATAL_PREFIXES) {
            if (pkg.startsWith(prefix)) {
                return Optional.of("核心保护盾已拦截「" + pkg + "」：该命名空间属于系统底层关键服务，禁止冻结或卸载！");
            }
        }
        return Optional.empty();
    }

    public static boolean isProtected(String packageName) {
        return checkBlocked(packageName).isPresent();
    }
}
