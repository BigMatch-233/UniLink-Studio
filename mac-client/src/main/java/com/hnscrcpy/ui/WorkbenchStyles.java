package com.hnscrcpy.ui;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * UniLink Studio 3.0 国际旗舰级双主题视觉系统（Inspired by Linear · Raycast · Sensei · Apple Sequoia）。
 * <p>
 * - 默认主题：{@code Obsidian Dark}（深空曜石黑 + 1px 微光边缘 + 电光靛紫渐变，科技感与沉浸感拉满）
 * - 可选主题：{@code Porcelain Light}（苹果 Sequoia 纯净极光白 + 悬浮柔影，一键实时热切换）
 * <p>
 * 彻底接管并重绘 JavaFX 原生 ComboBox / CheckBox / ScrollBar / SplitPane / TextField / ListView，
 * 消灭一切陈旧的 JavaFX Modena 立体灰渐变。
 */
public final class WorkbenchStyles {

    private static volatile boolean dark = true;
    private static final List<Consumer<Boolean>> LISTENERS = new CopyOnWriteArrayList<>();

    private WorkbenchStyles() {
    }

    public static boolean isDark() {
        return dark;
    }

    public static void setDark(boolean darkMode) {
        if (dark != darkMode) {
            dark = darkMode;
        }
        for (Consumer<Boolean> l : LISTENERS) {
            try {
                l.accept(darkMode);
            } catch (RuntimeException ignored) {
            }
        }
    }

    public static void addThemeListener(Consumer<Boolean> listener) {
        if (listener != null) {
            LISTENERS.add(listener);
        }
    }

    public static String stylesheetUrl() {
        return stylesheetUrl(dark);
    }

    public static String stylesheetUrl(boolean darkMode) {
        return UiStyles.dataUrl(darkMode ? DARK_CSS : LIGHT_CSS);
    }

    // ==================== ORION OBSIDIAN DARK (Orion · Linear · Raycast) ====================

    static final String DARK_CSS = """
            .root, .wb-root {
                -fx-background-color: #0a0b0f;
                -fx-font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "SF Pro Text", "PingFang SC", "Segoe UI", "Microsoft YaHei UI", sans-serif;
            }
            .label {
                -fx-text-fill: #e2e8f0;
            }

            /* ---- 左侧导航舱 ---- */
            .wb-sidebar {
                -fx-background-color: #0d0f16;
                -fx-border-color: #1b2030;
                -fx-border-width: 0 1 0 0;
            }
            .wb-logo-box {
                -fx-background-color: linear-gradient(to bottom right, #6366f1, #8b5cf6);
                -fx-background-radius: 10;
                -fx-min-width: 34;
                -fx-min-height: 34;
                -fx-max-width: 34;
                -fx-max-height: 34;
                -fx-alignment: center;
                -fx-effect: dropshadow(gaussian, rgba(99,102,241,0.42), 14, 0, 0, 2);
            }
            .wb-logo-letter {
                -fx-text-fill: #ffffff;
                -fx-font-size: 16.5px;
                -fx-font-weight: 800;
            }
            .wb-brand-title {
                -fx-font-size: 16px;
                -fx-font-weight: 800;
                -fx-text-fill: #f8fafc;
            }
            .wb-brand-ver {
                -fx-background-color: rgba(148,163,184,0.12);
                -fx-text-fill: #94a3b8;
                -fx-border-color: rgba(148,163,184,0.20);
                -fx-border-radius: 5;
                -fx-background-radius: 5;
                -fx-font-size: 9px;
                -fx-font-weight: bold;
                -fx-padding: 1 6 1 6;
            }
            .wb-brand-sub {
                -fx-font-size: 10.5px;
                -fx-text-fill: #647087;
            }
            .wb-theme-btn {
                -fx-background-color: #11131b;
                -fx-border-color: #1e2330;
                -fx-border-radius: 8;
                -fx-background-radius: 8;
                -fx-min-width: 30;
                -fx-min-height: 30;
                -fx-max-width: 30;
                -fx-max-height: 30;
                -fx-cursor: hand;
            }
            .wb-theme-btn:hover {
                -fx-background-color: #181c28;
                -fx-border-color: #6366f1;
            }
            .wb-nav-section {
                -fx-font-size: 9.5px;
                -fx-font-weight: bold;
                -fx-text-fill: #4f596e;
                -fx-padding: 12 0 4 10;
            }
            .wb-nav-btn {
                -fx-background-color: transparent;
                -fx-text-fill: #8a94a6;
                -fx-font-size: 13px;
                -fx-alignment: CENTER_LEFT;
                -fx-background-radius: 10;
                -fx-border-radius: 10;
                -fx-border-color: transparent;
                -fx-border-width: 1;
                -fx-padding: 8 11 8 11;
                -fx-cursor: hand;
            }
            .wb-nav-btn .label {
                -fx-text-fill: #8a94a6;
                -fx-font-size: 13px;
            }
            .wb-nav-btn:hover {
                -fx-background-color: rgba(255,255,255,0.035);
            }
            .wb-nav-btn:hover .label {
                -fx-text-fill: #e2e8f0;
            }
            .wb-nav-btn-active {
                -fx-background-color: linear-gradient(to right, rgba(99,102,241,0.18), rgba(99,102,241,0.06));
                -fx-border-color: rgba(129,140,248,0.24);
            }
            .wb-nav-btn-active .label {
                -fx-text-fill: #f8fafc;
                -fx-font-weight: bold;
            }
            .wb-nav-btn-active:hover {
                -fx-background-color: linear-gradient(to right, rgba(99,102,241,0.22), rgba(99,102,241,0.09));
            }
            .wb-nav-badge {
                -fx-background-color: #6366f1;
                -fx-text-fill: #ffffff;
                -fx-font-size: 10px;
                -fx-font-weight: bold;
                -fx-background-radius: 10;
                -fx-padding: 1 7 1 7;
            }
            .wb-nav-badge-muted {
                -fx-background-color: #161a26;
                -fx-text-fill: #647087;
                -fx-font-size: 9.5px;
                -fx-background-radius: 6;
                -fx-padding: 1 6 1 6;
            }
            .wb-sidebar-footer-card {
                -fx-background-color: #11131b;
                -fx-border-color: #1c212e;
                -fx-border-radius: 12;
                -fx-background-radius: 12;
                -fx-padding: 10;
            }

            /* ---- 页面标题与柔和状态胶囊 ---- */
            .wb-page-title {
                -fx-font-size: 21px;
                -fx-font-weight: 800;
                -fx-text-fill: #f8fafc;
            }
            .wb-page-sub {
                -fx-font-size: 12px;
                -fx-text-fill: #6b768b;
            }
            .wb-status-banner {
                -fx-background-color: rgba(99,102,241,0.09);
                -fx-border-color: rgba(99,102,241,0.22);
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-text-fill: #c7d2fe;
                -fx-font-size: 12px;
                -fx-padding: 8 13 8 13;
            }

            /* ---- Orion Bento 悬浮卡片矩阵 ---- */
            .wb-card {
                -fx-background-color: #11131b;
                -fx-background-radius: 16;
                -fx-border-color: #1e2330;
                -fx-border-radius: 16;
                -fx-border-width: 1;
                -fx-padding: 18 20 18 20;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.34), 18, 0, 0, 4);
            }
            .wb-card-compact {
                -fx-background-color: #11131b;
                -fx-background-radius: 12;
                -fx-border-color: #1e2330;
                -fx-border-radius: 12;
                -fx-border-width: 1;
                -fx-padding: 8 12 8 12;
            }
            .wb-card-title {
                -fx-font-size: 13.5px;
                -fx-font-weight: bold;
                -fx-text-fill: #f1f5f9;
            }
            .wb-row-title {
                -fx-font-size: 13px;
                -fx-font-weight: bold;
                -fx-text-fill: #f1f5f9;
            }
            .wb-body-text {
                -fx-font-size: 12.5px;
                -fx-text-fill: #cbd5e1;
            }
            .wb-hint {
                -fx-font-size: 11.5px;
                -fx-text-fill: #6b768b;
            }
            .wb-mono-sub {
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 11px;
                -fx-text-fill: #6b768b;
            }

            /* ---- Segmented 分段控制器 ---- */
            .wb-seg-bar {
                -fx-background-color: #11131b;
                -fx-border-color: #1e2330;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-padding: 3;
            }
            .wb-seg-btn {
                -fx-background-color: transparent;
                -fx-text-fill: #8a94a6;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-background-radius: 7;
                -fx-border-radius: 7;
                -fx-border-color: transparent;
                -fx-border-width: 1;
                -fx-padding: 5 11 5 11;
                -fx-cursor: hand;
            }
            .wb-seg-btn:hover {
                -fx-text-fill: #e2e8f0;
                -fx-background-color: rgba(255,255,255,0.03);
            }
            .wb-seg-btn-active {
                -fx-background-color: rgba(99,102,241,0.24);
                -fx-text-fill: #f8fafc;
                -fx-font-weight: bold;
                -fx-border-color: rgba(129,140,248,0.42);
                -fx-border-radius: 7;
            }
            .wb-seg-btn-danger {
                -fx-text-fill: #f87171;
            }

            /* ---- 输入框 & 终端 ---- */
            .text-field, .wb-input {
                -fx-background-color: #0e121b;
                -fx-text-fill: #f1f5f9;
                -fx-prompt-text-fill: #4b5873;
                -fx-highlight-fill: #4f46e5;
                -fx-highlight-text-fill: #ffffff;
                -fx-background-radius: 9;
                -fx-border-color: #232c42;
                -fx-border-radius: 9;
                -fx-border-width: 1;
                -fx-padding: 7 11 7 11;
                -fx-font-size: 12.5px;
            }
            .text-field:focused, .wb-input:focused {
                -fx-background-color: #111623;
                -fx-border-color: #6366f1;
                -fx-effect: dropshadow(three-pass-box, rgba(99,102,241,0.30), 7, 0, 0, 0);
            }
            .wb-terminal {
                -fx-font-family: "SF Mono", "Menlo", "Monaco", "Consolas", monospace;
                -fx-font-size: 11.5px;
                -fx-background-color: #090c12;
                -fx-control-inner-background: #090c12;
                -fx-text-fill: #e2e8f0;
                -fx-border-color: #1c2436;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
            }

            /* ---- 彻底重绘原生 ComboBox / CheckBox / ScrollBar / SplitPane ---- */
            .combo-box-base {
                -fx-background-color: #11131b;
                -fx-border-color: #1e2330;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-padding: 3 8 3 8;
                -fx-cursor: hand;
            }
            .combo-box-base:hover {
                -fx-background-color: #161925;
                -fx-border-color: #2f384e;
            }
            .combo-box-base:focused {
                -fx-border-color: #6366f1;
            }
            .combo-box .list-cell {
                -fx-background-color: transparent;
                -fx-text-fill: #f1f5f9;
                -fx-font-size: 12.5px;
                -fx-padding: 4 6 4 6;
            }
            .combo-box-base .arrow-button {
                -fx-background-color: transparent;
            }
            .combo-box-base .arrow {
                -fx-background-color: #94a3b8;
            }
            .combo-box-popup .list-view {
                -fx-background-color: #161c2b;
                -fx-border-color: #2b3650;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-padding: 4;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.55), 18, 0, 0, 6);
            }
            .combo-box-popup .list-view .list-cell {
                -fx-background-color: transparent;
                -fx-text-fill: #cbd5e1;
                -fx-background-radius: 7;
                -fx-padding: 6 10 6 10;
            }
            .combo-box-popup .list-view .list-cell:hover,
            .combo-box-popup .list-view .list-cell:filled:selected {
                -fx-background-color: #4f46e5;
                -fx-text-fill: #ffffff;
            }

            .check-box {
                -fx-text-fill: #cbd5e1;
                -fx-font-size: 12px;
                -fx-cursor: hand;
            }
            .check-box > .box {
                -fx-background-color: #0f131d;
                -fx-border-color: #334155;
                -fx-border-radius: 5;
                -fx-background-radius: 5;
                -fx-padding: 3;
            }
            .check-box:hover > .box {
                -fx-border-color: #6366f1;
            }
            .check-box:selected > .box {
                -fx-background-color: #6366f1;
                -fx-border-color: #6366f1;
            }
            .check-box > .box > .mark {
                -fx-background-color: transparent;
            }
            .check-box:selected > .box > .mark {
                -fx-background-color: #ffffff;
            }

            .scroll-bar:vertical, .scroll-bar:horizontal {
                -fx-background-color: transparent;
            }
            .scroll-bar .track, .scroll-bar .track-background {
                -fx-background-color: transparent;
                -fx-border-color: transparent;
            }
            .scroll-bar .increment-button, .scroll-bar .decrement-button {
                -fx-background-color: transparent;
                -fx-padding: 0;
                -fx-pref-width: 0;
                -fx-pref-height: 0;
            }
            .scroll-bar .increment-arrow, .scroll-bar .decrement-arrow {
                -fx-shape: "";
                -fx-padding: 0;
            }
            .scroll-bar .thumb {
                -fx-background-color: rgba(148,163,184,0.22);
                -fx-background-radius: 6;
            }
            .scroll-bar .thumb:hover {
                -fx-background-color: rgba(148,163,184,0.42);
            }
            .scroll-bar:vertical { -fx-pref-width: 8; }
            .scroll-bar:horizontal { -fx-pref-height: 8; }

            .split-pane {
                -fx-background-color: transparent;
                -fx-padding: 0;
            }
            .split-pane > .split-pane-divider {
                -fx-background-color: #1e2638;
                -fx-padding: 0.5;
            }
            .separator *.line {
                -fx-border-color: #1e2538 transparent transparent transparent;
                -fx-border-width: 1;
            }

            /* ---- 按钮体系 ---- */
            .wb-btn-primary {
                -fx-background-color: linear-gradient(to bottom, #6366f1, #4f46e5);
                -fx-text-fill: #ffffff;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-background-radius: 9;
                -fx-padding: 7 15 7 15;
                -fx-cursor: hand;
                -fx-effect: dropshadow(gaussian, rgba(79,70,229,0.38), 10, 0, 0, 2);
            }
            .wb-btn-primary:hover {
                -fx-background-color: linear-gradient(to bottom, #7577f6, #5b52ee);
            }
            .wb-btn-primary:disabled {
                -fx-background-color: #242b3d;
                -fx-text-fill: #52607a;
                -fx-effect: none;
            }
            .wb-btn-secondary {
                -fx-background-color: #181e2d;
                -fx-text-fill: #cbd5e1;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-border-color: #28324a;
                -fx-border-width: 1;
                -fx-border-radius: 9;
                -fx-background-radius: 9;
                -fx-padding: 6 12 6 12;
                -fx-cursor: hand;
            }
            .wb-btn-secondary:hover {
                -fx-background-color: #21293d;
                -fx-border-color: #3d4c70;
                -fx-text-fill: #f8fafc;
            }
            .wb-btn-secondary:disabled { -fx-opacity: 0.45; }
            .wb-btn-soft {
                -fx-background-color: rgba(99,102,241,0.16);
                -fx-border-color: rgba(129,140,248,0.26);
                -fx-border-radius: 9;
                -fx-background-radius: 9;
                -fx-text-fill: #a5b4fc;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-padding: 6 12 6 12;
                -fx-cursor: hand;
            }
            .wb-btn-soft:hover {
                -fx-background-color: rgba(99,102,241,0.26);
                -fx-text-fill: #e0e7ff;
            }
            .wb-btn-emerald {
                -fx-background-color: rgba(16,185,129,0.15);
                -fx-border-color: rgba(52,211,153,0.28);
                -fx-border-radius: 9;
                -fx-background-radius: 9;
                -fx-text-fill: #6ee7b7;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-padding: 6 12 6 12;
                -fx-cursor: hand;
            }
            .wb-btn-emerald:hover {
                -fx-background-color: rgba(16,185,129,0.25);
                -fx-text-fill: #a7f3d0;
            }
            .wb-btn-danger {
                -fx-background-color: rgba(239,68,68,0.16);
                -fx-border-color: rgba(248,113,113,0.30);
                -fx-border-radius: 9;
                -fx-background-radius: 9;
                -fx-text-fill: #fca5a5;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-padding: 6 12 6 12;
                -fx-cursor: hand;
            }
            .wb-btn-danger:hover {
                -fx-background-color: rgba(239,68,68,0.28);
                -fx-text-fill: #fee2e2;
            }

            /* ---- 设备与列表卡片 ---- */
            .wb-list {
                -fx-background-color: transparent;
                -fx-border-color: transparent;
                -fx-padding: 0;
            }
            .wb-list .list-cell {
                -fx-background-color: transparent;
                -fx-padding: 5 0 5 0;
            }
            .wb-list .list-cell:filled:selected {
                -fx-background-color: transparent;
            }
            .wb-device-card {
                -fx-background-color: linear-gradient(to bottom right, #151b29, #121723);
                -fx-background-radius: 14;
                -fx-border-color: #232c42;
                -fx-border-radius: 14;
                -fx-border-width: 1;
                -fx-padding: 13 16 13 16;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.26), 12, 0, 0, 3);
            }
            .wb-device-card:hover {
                -fx-border-color: #4f46e5;
                -fx-background-color: linear-gradient(to bottom right, #182032, #141a28);
            }
            .wb-device-name {
                -fx-font-size: 14.5px;
                -fx-font-weight: bold;
                -fx-text-fill: #f8fafc;
            }
            .wb-pill-harmony {
                -fx-background-color: rgba(59,130,246,0.18);
                -fx-border-color: rgba(96,165,250,0.28);
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #93c5fd;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-padding: 2 7 2 7;
            }
            .wb-pill-android {
                -fx-background-color: rgba(16,185,129,0.18);
                -fx-border-color: rgba(52,211,153,0.28);
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #6ee7b7;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-padding: 2 7 2 7;
            }
            .wb-pill-conn {
                -fx-background-color: #1b2234;
                -fx-border-color: #28334d;
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #94a3b8;
                -fx-font-size: 10.5px;
                -fx-font-weight: 600;
                -fx-padding: 2 8 2 8;
            }
            .wb-pill-live {
                -fx-background-color: rgba(16,185,129,0.14);
                -fx-border-color: rgba(16,185,129,0.34);
                -fx-border-radius: 99;
                -fx-background-radius: 99;
                -fx-text-fill: #34d399;
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 11px;
                -fx-font-weight: bold;
                -fx-padding: 5 12 5 12;
            }
            .wb-pill-live-idle {
                -fx-background-color: rgba(148,163,184,0.10);
                -fx-border-color: #232a3a;
                -fx-border-radius: 99;
                -fx-background-radius: 99;
                -fx-text-fill: #8a94a6;
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 11px;
                -fx-font-weight: bold;
                -fx-padding: 5 12 5 12;
            }
            .wb-pill-mdns {
                -fx-background-color: rgba(245,158,11,0.18);
                -fx-text-fill: #fcd34d;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-background-radius: 6;
                -fx-padding: 2 7 2 7;
            }
            .wb-pill-danger {
                -fx-background-color: rgba(239,68,68,0.18);
                -fx-text-fill: #fca5a5;
                -fx-font-size: 10px;
                -fx-font-weight: bold;
                -fx-background-radius: 6;
                -fx-padding: 2 7 2 7;
            }
            .wb-pill-shield {
                -fx-background-color: rgba(245,158,11,0.16);
                -fx-border-color: rgba(251,191,36,0.28);
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #fcd34d;
                -fx-font-size: 10px;
                -fx-font-weight: bold;
                -fx-padding: 2 8 2 8;
            }
            .wb-diag-badge {
                -fx-background-color: #ef4444;
                -fx-text-fill: #ffffff;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-background-radius: 9;
                -fx-padding: 2 8 2 8;
                -fx-cursor: hand;
            }
            .wb-mdns-chip {
                -fx-background-color: #181f30;
                -fx-border-color: #29344f;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-padding: 7 11 7 11;
            }

            /* ---- 二维码白底静区画框（暗色下相机秒扫） ---- */
            .wb-qr-frame {
                -fx-background-color: #ffffff;
                -fx-background-radius: 14;
                -fx-border-color: #334155;
                -fx-border-radius: 14;
                -fx-padding: 10;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.45), 14, 0, 0, 4);
            }

            /* ---- 应用多开卡片 & 通知卡片 & 相册磁贴 & 核心矩阵 ---- */
            .wb-app-card {
                -fx-background-color: #141926;
                -fx-background-radius: 13;
                -fx-border-color: #21293d;
                -fx-border-radius: 13;
                -fx-padding: 12 13 12 13;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.22), 10, 0, 0, 2);
            }
            .wb-app-card:hover {
                -fx-border-color: #5b5fe8;
                -fx-background-color: #181f30;
            }
            .wb-otp-card {
                -fx-background-color: linear-gradient(to right, rgba(16,185,129,0.16), rgba(16,185,129,0.06));
                -fx-background-radius: 13;
                -fx-border-color: rgba(52,211,153,0.35);
                -fx-border-radius: 13;
                -fx-padding: 12 14 12 14;
            }
            .wb-otp-code {
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 19px;
                -fx-font-weight: 800;
                -fx-text-fill: #34d399;
            }
            .wb-notify-card {
                -fx-background-color: #141926;
                -fx-background-radius: 12;
                -fx-border-color: #21293d;
                -fx-border-radius: 12;
                -fx-padding: 11 13 11 13;
            }
            .wb-notify-card:hover {
                -fx-border-color: #323e5c;
            }
            .wb-photo-card {
                -fx-background-color: #141926;
                -fx-border-color: #21293d;
                -fx-border-width: 1;
                -fx-border-radius: 13;
                -fx-background-radius: 13;
                -fx-cursor: hand;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.26), 10, 0, 0, 2);
            }
            .wb-photo-card:hover {
                -fx-border-color: #4f46e5;
                -fx-background-color: #181f30;
            }
            .wb-photo-card-selected {
                -fx-background-color: rgba(99,102,241,0.18);
                -fx-border-color: #818cf8;
                -fx-border-width: 1.6;
                -fx-border-radius: 13;
                -fx-background-radius: 13;
                -fx-cursor: hand;
            }
            .wb-photo-thumb-well {
                -fx-background-color: #0d111a;
                -fx-background-radius: 10;
            }
            .wb-kpi-caption {
                -fx-font-size: 11.5px;
                -fx-font-weight: bold;
                -fx-text-fill: #8a94a6;
            }
            .wb-kpi-detail {
                -fx-font-size: 11.5px;
                -fx-text-fill: #6b768b;
            }
            /* ---- Orion 遥测 KPI 与无边框核心矩阵（暗黑） ---- */
            .wb-orion-kpi-col {
                -fx-padding: 2 14 2 4;
            }
            .wb-orion-kpi-col-div {
                -fx-border-color: transparent transparent transparent #1c212e;
                -fx-border-width: 0 0 0 1;
                -fx-padding: 2 14 2 20;
            }
            .wb-orion-kpi-label {
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-text-fill: #8a94a6;
            }
            .wb-orion-kpi-value {
                -fx-font-size: 27px;
                -fx-font-weight: 800;
                -fx-text-fill: #f8fafc;
            }
            .wb-orion-kpi-sub {
                -fx-font-size: 11.5px;
                -fx-text-fill: #6b768b;
            }
            .wb-orion-delta-good {
                -fx-background-color: rgba(16,185,129,0.14);
                -fx-border-color: rgba(16,185,129,0.28);
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #34d399;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-padding: 2 8 2 8;
            }
            .wb-orion-delta-warn {
                -fx-background-color: rgba(245,158,11,0.14);
                -fx-border-color: rgba(251,191,36,0.28);
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #fbbf24;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-padding: 2 8 2 8;
            }
            .wb-orion-delta-hot {
                -fx-background-color: rgba(239,68,68,0.16);
                -fx-border-color: rgba(248,113,113,0.32);
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #f87171;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-padding: 2 8 2 8;
            }
            .wb-orion-delta-neutral {
                -fx-background-color: rgba(148,163,184,0.10);
                -fx-border-color: #232a3a;
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #8a94a6;
                -fx-font-size: 10.5px;
                -fx-font-weight: 600;
                -fx-padding: 2 8 2 8;
            }
            .wb-orion-core-name {
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 11px;
                -fx-font-weight: 600;
                -fx-text-fill: #8a94a6;
            }
            .wb-orion-core-pct {
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 12px;
                -fx-font-weight: bold;
                -fx-text-fill: #f8fafc;
            }
            .wb-orion-core-track {
                -fx-background-color: #1b2030;
                -fx-background-radius: 99;
            }
            .wb-core-card {
                -fx-background-color: #151926;
                -fx-border-color: #1f2536;
                -fx-border-radius: 11;
                -fx-background-radius: 11;
                -fx-padding: 9 11 9 11;
            }
            .wb-core-track {
                -fx-background-color: #1b2030;
                -fx-background-radius: 4;
            }
            .wb-danger-banner {
                -fx-background-color: rgba(239,68,68,0.15);
                -fx-border-color: rgba(248,113,113,0.34);
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-text-fill: #fca5a5;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-padding: 9 13 9 13;
            }
            /* ---- 玩机实验室 2.0 Bento & 滑块 & 硬件遥控样式（暗黑） ---- */
            .wb-lab-nav {
                -fx-background-color: #0e121c;
                -fx-border-color: #1d2538;
                -fx-border-radius: 12;
                -fx-background-radius: 12;
                -fx-padding: 4;
            }
            .wb-lab-tab {
                -fx-background-color: transparent;
                -fx-text-fill: #8896ab;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-background-radius: 8;
                -fx-padding: 6 11 6 11;
                -fx-cursor: hand;
            }
            .wb-lab-tab:hover {
                -fx-background-color: rgba(148,163,184,0.08);
                -fx-text-fill: #e2e8f0;
            }
            .wb-lab-tab-active {
                -fx-background-color: linear-gradient(to bottom, #232c45, #1b2236);
                -fx-text-fill: #f8fafc;
                -fx-font-weight: bold;
                -fx-border-color: #364366;
                -fx-border-radius: 8;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.32), 6, 0, 0, 1);
            }
            .wb-kv-tile {
                -fx-background-color: #101522;
                -fx-border-color: #1e273c;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-padding: 9 11 9 11;
            }
            .wb-kv-label {
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-text-fill: #64748b;
            }
            .wb-kv-val {
                -fx-font-size: 12.5px;
                -fx-font-weight: 600;
                -fx-text-fill: #e2e8f0;
            }
            .wb-bento-tile {
                -fx-background-color: #141926;
                -fx-border-color: #212a3f;
                -fx-border-radius: 13;
                -fx-background-radius: 13;
                -fx-padding: 13 14 13 14;
                -fx-cursor: hand;
            }
            .wb-bento-tile:hover {
                -fx-background-color: #182032;
                -fx-border-color: #4f46e5;
            }
            .wb-hw-btn {
                -fx-background-color: #161d2d;
                -fx-border-color: #26314a;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-text-fill: #e2e8f0;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-padding: 9 10 9 10;
                -fx-cursor: hand;
            }
            .wb-hw-btn:hover {
                -fx-background-color: #1e273d;
                -fx-border-color: #4f46e5;
                -fx-text-fill: #ffffff;
            }
            .wb-hw-btn-warn {
                -fx-background-color: rgba(245,158,11,0.10);
                -fx-border-color: rgba(251,191,36,0.28);
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-text-fill: #fcd34d;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-padding: 9 10 9 10;
                -fx-cursor: hand;
            }
            .wb-hw-btn-warn:hover {
                -fx-background-color: rgba(245,158,11,0.18);
                -fx-border-color: rgba(251,191,36,0.52);
            }
            .wb-hw-btn-danger {
                -fx-background-color: rgba(239,68,68,0.10);
                -fx-border-color: rgba(248,113,113,0.28);
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-text-fill: #fca5a5;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-padding: 9 10 9 10;
                -fx-cursor: hand;
            }
            .wb-hw-btn-danger:hover {
                -fx-background-color: rgba(239,68,68,0.20);
                -fx-border-color: rgba(248,113,113,0.55);
            }
            .wb-pill-neutral {
                -fx-background-color: #1b2234;
                -fx-border-color: #28334d;
                -fx-border-radius: 6;
                -fx-background-radius: 6;
                -fx-text-fill: #94a3b8;
                -fx-font-size: 10.5px;
                -fx-font-weight: bold;
                -fx-padding: 2 8 2 8;
            }
            .slider .track {
                -fx-background-color: #1e2639;
                -fx-background-radius: 4;
                -fx-pref-height: 6;
            }
            .slider .thumb {
                -fx-background-color: #818cf8;
                -fx-border-color: #e0e7ff;
                -fx-border-width: 1.5;
                -fx-border-radius: 99;
                -fx-background-radius: 99;
                -fx-pref-width: 16;
                -fx-pref-height: 16;
                -fx-cursor: hand;
                -fx-effect: dropshadow(gaussian, rgba(99,102,241,0.45), 8, 0, 0, 1);
            }
            .slider .thumb:hover {
                -fx-background-color: #a5b4fc;
            }
            .wb-code-editor {
                -fx-font-family: "SF Mono", "Menlo", "Monaco", "Consolas", monospace;
                -fx-font-size: 12px;
                -fx-background-color: #0b0e16;
                -fx-control-inner-background: #0b0e16;
                -fx-text-fill: #e2e8f0;
                -fx-border-color: #20293e;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
            }
            /* ---- AI 助手对话气泡（暗黑） ---- */
            .wb-chat-user {
                -fx-background-color: linear-gradient(to bottom right, #4f46e5, #6366f1);
                -fx-background-radius: 14 14 4 14;
                -fx-padding: 10 14 10 14;
                -fx-effect: dropshadow(gaussian, rgba(99,102,241,0.28), 10, 0, 0, 2);
            }
            .wb-chat-ai {
                -fx-background-color: #151b2a;
                -fx-border-color: #25304a;
                -fx-border-radius: 14 14 14 4;
                -fx-background-radius: 14 14 14 4;
                -fx-padding: 11 14 11 14;
            }
            .wb-chat-step {
                -fx-background-color: #101521;
                -fx-border-color: #1e273d;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-padding: 7 11 7 11;
            }
            .wb-scroll {
                -fx-background-color: transparent;
                -fx-background: transparent;
                -fx-border-color: transparent;
            }
            .wb-scroll > .viewport {
                -fx-background-color: transparent;
            }
            /* ---- Orion 批量文件传输中心表格、悬浮操作条与队列卡片（暗黑） ---- */
            .wb-file-rail {
                -fx-background-color: #0d0f16;
                -fx-border-color: #1b2030;
                -fx-border-radius: 14;
                -fx-background-radius: 14;
                -fx-border-width: 1;
                -fx-padding: 12 10 12 10;
            }
            .wb-bookmark-btn {
                -fx-background-color: transparent;
                -fx-text-fill: #8a94a6;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-alignment: CENTER_LEFT;
                -fx-background-radius: 9;
                -fx-border-radius: 9;
                -fx-border-color: transparent;
                -fx-padding: 7 10 7 10;
                -fx-cursor: hand;
            }
            .wb-bookmark-btn:hover {
                -fx-background-color: rgba(255,255,255,0.04);
                -fx-text-fill: #e2e8f0;
            }
            .wb-bookmark-btn-active {
                -fx-background-color: rgba(99,102,241,0.18);
                -fx-border-color: rgba(129,140,248,0.28);
                -fx-text-fill: #f8fafc;
                -fx-font-weight: bold;
            }
            .wb-orion-table {
                -fx-background-color: #11131b;
                -fx-control-inner-background: #11131b;
                -fx-table-cell-border-color: transparent;
                -fx-border-color: #1e2330;
                -fx-border-radius: 14;
                -fx-background-radius: 14;
                -fx-padding: 2;
            }
            .wb-orion-table .column-header-background {
                -fx-background-color: #131620;
                -fx-background-radius: 12 12 0 0;
            }
            .wb-orion-table .column-header, .wb-orion-table .filler {
                -fx-background-color: transparent;
                -fx-border-color: transparent transparent #1e2330 transparent;
                -fx-border-width: 0 0 1 0;
                -fx-size: 36px;
            }
            .wb-orion-table .column-header .label {
                -fx-text-fill: #7b869c;
                -fx-font-size: 11.5px;
                -fx-font-weight: bold;
            }
            .wb-orion-table .table-row-cell {
                -fx-cell-size: 38px;
                -fx-background-color: #11131b;
                -fx-border-color: transparent transparent #181c28 transparent;
                -fx-border-width: 0 0 1 0;
            }
            .wb-orion-table .table-row-cell:hover {
                -fx-background-color: #171b27;
            }
            .wb-orion-table .table-row-cell:filled:selected {
                -fx-background-color: rgba(99,102,241,0.18);
            }
            .wb-orion-table .table-cell {
                -fx-text-fill: #e2e8f0;
                -fx-font-size: 12.5px;
                -fx-alignment: CENTER_LEFT;
            }
            .wb-float-action-bar {
                -fx-background-color: rgba(17,20,30,0.96);
                -fx-border-color: rgba(129,140,248,0.36);
                -fx-border-width: 1;
                -fx-border-radius: 14;
                -fx-background-radius: 14;
                -fx-padding: 8 14 8 16;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.62), 24, 0, 0, 6);
            }
            .wb-xfer-card {
                -fx-background-color: #11131b;
                -fx-border-color: #1e2330;
                -fx-border-radius: 12;
                -fx-background-radius: 12;
                -fx-padding: 10 12 10 12;
            }
            .wb-orion-device-card {
                -fx-background-color: #11131b;
                -fx-border-color: #1e2330;
                -fx-border-radius: 16;
                -fx-background-radius: 16;
                -fx-border-width: 1;
                -fx-padding: 16 18 16 18;
                -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.30), 14, 0, 0, 3);
            }
            .wb-orion-device-card:hover {
                -fx-border-color: rgba(99,102,241,0.55);
                -fx-background-color: #141723;
            }
            """;

    // ==================== SEQUOIA PORCELAIN LIGHT (Apple Sequoia / Vercel Light) ====================

    static final String LIGHT_CSS = """
            .root, .wb-root {
                -fx-background-color: #f6f7fb;
                -fx-font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "SF Pro Text", "PingFang SC", "Segoe UI", "Microsoft YaHei UI", sans-serif;
            }
            .label {
                -fx-text-fill: #0f172a;
            }
            .wb-sidebar {
                -fx-background-color: #eef0f6;
                -fx-border-color: #dfe3ee;
                -fx-border-width: 0 1 0 0;
            }
            .wb-logo-box {
                -fx-background-color: linear-gradient(to bottom right, #4f46e5, #7c3aed);
                -fx-background-radius: 11;
                -fx-min-width: 36;
                -fx-min-height: 36;
                -fx-max-width: 36;
                -fx-max-height: 36;
                -fx-alignment: center;
                -fx-effect: dropshadow(gaussian, rgba(79,70,229,0.30), 10, 0, 0, 2);
            }
            .wb-logo-letter {
                -fx-text-fill: #ffffff;
                -fx-font-size: 17px;
                -fx-font-weight: 800;
            }
            .wb-brand-title {
                -fx-font-size: 16.5px;
                -fx-font-weight: 800;
                -fx-text-fill: #0f172a;
            }
            .wb-brand-ver {
                -fx-background-color: #e0e7ff;
                -fx-text-fill: #4338ca;
                -fx-background-radius: 6;
                -fx-font-size: 9.5px;
                -fx-font-weight: bold;
                -fx-padding: 1 6 1 6;
            }
            .wb-brand-sub {
                -fx-font-size: 11px;
                -fx-text-fill: #64748b;
            }
            .wb-theme-btn {
                -fx-background-color: #ffffff;
                -fx-border-color: #d8deea;
                -fx-border-radius: 8;
                -fx-background-radius: 8;
                -fx-min-width: 30;
                -fx-min-height: 30;
                -fx-max-width: 30;
                -fx-max-height: 30;
                -fx-cursor: hand;
            }
            .wb-theme-btn:hover {
                -fx-background-color: #f8fafc;
                -fx-border-color: #6366f1;
            }
            .wb-nav-section {
                -fx-font-size: 10px;
                -fx-font-weight: bold;
                -fx-text-fill: #8892a6;
                -fx-padding: 10 0 3 10;
            }
            .wb-nav-btn {
                -fx-background-color: transparent;
                -fx-text-fill: #475569;
                -fx-font-size: 13px;
                -fx-alignment: CENTER_LEFT;
                -fx-background-radius: 10;
                -fx-border-radius: 10;
                -fx-border-color: transparent;
                -fx-border-width: 1;
                -fx-padding: 7 10 7 10;
                -fx-cursor: hand;
            }
            .wb-nav-btn .label {
                -fx-text-fill: #475569;
                -fx-font-size: 13px;
            }
            .wb-nav-btn:hover {
                -fx-background-color: rgba(15,23,42,0.05);
            }
            .wb-nav-btn-active {
                -fx-background-color: #ffffff;
                -fx-border-color: #e2e6f0;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.06), 8, 0, 0, 2);
            }
            .wb-nav-btn-active .label {
                -fx-text-fill: #4338ca;
                -fx-font-weight: bold;
            }
            .wb-nav-badge {
                -fx-background-color: #4f46e5;
                -fx-text-fill: #ffffff;
                -fx-font-size: 10px;
                -fx-font-weight: bold;
                -fx-background-radius: 10;
                -fx-padding: 1 7 1 7;
            }
            .wb-nav-badge-muted {
                -fx-background-color: #dce1ec;
                -fx-text-fill: #64748b;
                -fx-font-size: 9.5px;
                -fx-background-radius: 6;
                -fx-padding: 1 6 1 6;
            }
            .wb-sidebar-footer-card {
                -fx-background-color: #ffffff;
                -fx-border-color: #e2e6f0;
                -fx-border-radius: 11;
                -fx-background-radius: 11;
                -fx-padding: 10;
            }
            .wb-page-title {
                -fx-font-size: 21px;
                -fx-font-weight: 800;
                -fx-text-fill: #0f172a;
            }
            .wb-page-sub {
                -fx-font-size: 12px;
                -fx-text-fill: #64748b;
            }
            .wb-status-banner {
                -fx-background-color: #eef2ff;
                -fx-border-color: #dbe3ff;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-text-fill: #3730a3;
                -fx-font-size: 12px;
                -fx-padding: 8 13 8 13;
            }
            .wb-card {
                -fx-background-color: #ffffff;
                -fx-background-radius: 14;
                -fx-border-color: #e5e9f2;
                -fx-border-radius: 14;
                -fx-border-width: 1;
                -fx-padding: 15 17 15 17;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.04), 14, 0, 0, 3);
            }
            .wb-card-compact {
                -fx-background-color: #ffffff;
                -fx-background-radius: 12;
                -fx-border-color: #e5e9f2;
                -fx-border-radius: 12;
                -fx-border-width: 1;
                -fx-padding: 9 13 9 13;
            }
            .wb-card-title, .wb-row-title {
                -fx-font-size: 13px;
                -fx-font-weight: bold;
                -fx-text-fill: #0f172a;
            }
            .wb-body-text {
                -fx-font-size: 12.5px;
                -fx-text-fill: #334155;
            }
            .wb-hint {
                -fx-font-size: 11.5px;
                -fx-text-fill: #64748b;
            }
            .wb-mono-sub {
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 11px;
                -fx-text-fill: #64748b;
            }
            .wb-seg-bar {
                -fx-background-color: #ebedf4;
                -fx-background-radius: 10;
                -fx-padding: 3;
            }
            .wb-seg-btn {
                -fx-background-color: transparent;
                -fx-text-fill: #475569;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-background-radius: 7;
                -fx-padding: 5 13 5 13;
                -fx-cursor: hand;
            }
            .wb-seg-btn-active {
                -fx-background-color: #ffffff;
                -fx-text-fill: #0f172a;
                -fx-font-weight: bold;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.08), 5, 0, 0, 1);
            }
            .wb-seg-btn-danger {
                -fx-text-fill: #dc2626;
            }
            .text-field, .wb-input {
                -fx-background-color: #f8fafc;
                -fx-text-fill: #0f172a;
                -fx-prompt-text-fill: #94a3b8;
                -fx-background-radius: 9;
                -fx-border-color: #d6dce8;
                -fx-border-radius: 9;
                -fx-border-width: 1;
                -fx-padding: 7 11 7 11;
                -fx-font-size: 12.5px;
            }
            .text-field:focused, .wb-input:focused {
                -fx-background-color: #ffffff;
                -fx-border-color: #4f46e5;
                -fx-effect: dropshadow(three-pass-box, rgba(79,70,229,0.20), 6, 0, 0, 0);
            }
            .wb-terminal {
                -fx-font-family: "SF Mono", "Menlo", "Monaco", "Consolas", monospace;
                -fx-font-size: 11.5px;
                -fx-background-color: #0f172a;
                -fx-control-inner-background: #0f172a;
                -fx-text-fill: #e2e8f0;
                -fx-border-color: #1e293b;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
            }
            .combo-box-base {
                -fx-background-color: #ffffff;
                -fx-border-color: #d6dce8;
                -fx-border-radius: 9;
                -fx-background-radius: 9;
                -fx-padding: 2 6 2 6;
                -fx-cursor: hand;
            }
            .combo-box-base:hover { -fx-border-color: #94a3b8; }
            .combo-box .list-cell {
                -fx-background-color: transparent;
                -fx-text-fill: #0f172a;
                -fx-font-size: 12.5px;
                -fx-padding: 4 6 4 6;
            }
            .combo-box-base .arrow-button { -fx-background-color: transparent; }
            .combo-box-base .arrow { -fx-background-color: #475569; }
            .combo-box-popup .list-view {
                -fx-background-color: #ffffff;
                -fx-border-color: #dce1ec;
                -fx-border-radius: 10;
                -fx-background-radius: 10;
                -fx-padding: 4;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.16), 16, 0, 0, 5);
            }
            .combo-box-popup .list-view .list-cell {
                -fx-background-color: transparent;
                -fx-text-fill: #1e293b;
                -fx-background-radius: 7;
                -fx-padding: 6 10 6 10;
            }
            .combo-box-popup .list-view .list-cell:hover,
            .combo-box-popup .list-view .list-cell:filled:selected {
                -fx-background-color: #4f46e5;
                -fx-text-fill: #ffffff;
            }
            .check-box {
                -fx-text-fill: #334155;
                -fx-font-size: 12px;
                -fx-cursor: hand;
            }
            .check-box > .box {
                -fx-background-color: #ffffff;
                -fx-border-color: #cbd5e1;
                -fx-border-radius: 5;
                -fx-background-radius: 5;
                -fx-padding: 3;
            }
            .check-box:selected > .box {
                -fx-background-color: #4f46e5;
                -fx-border-color: #4f46e5;
            }
            .check-box:selected > .box > .mark {
                -fx-background-color: #ffffff;
            }
            .scroll-bar:vertical, .scroll-bar:horizontal { -fx-background-color: transparent; }
            .scroll-bar .track, .scroll-bar .track-background { -fx-background-color: transparent; }
            .scroll-bar .increment-button, .scroll-bar .decrement-button {
                -fx-background-color: transparent; -fx-padding: 0; -fx-pref-width: 0; -fx-pref-height: 0;
            }
            .scroll-bar .increment-arrow, .scroll-bar .decrement-arrow { -fx-shape: ""; -fx-padding: 0; }
            .scroll-bar .thumb {
                -fx-background-color: rgba(100,116,139,0.26);
                -fx-background-radius: 6;
            }
            .scroll-bar .thumb:hover { -fx-background-color: rgba(100,116,139,0.46); }
            .scroll-bar:vertical { -fx-pref-width: 8; }
            .scroll-bar:horizontal { -fx-pref-height: 8; }
            .split-pane { -fx-background-color: transparent; -fx-padding: 0; }
            .split-pane > .split-pane-divider { -fx-background-color: #e2e8f0; -fx-padding: 0.5; }
            .separator *.line { -fx-border-color: #e2e8f0 transparent transparent transparent; -fx-border-width: 1; }

            .wb-btn-primary {
                -fx-background-color: linear-gradient(to bottom, #6366f1, #4f46e5);
                -fx-text-fill: #ffffff;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-background-radius: 9;
                -fx-padding: 7 15 7 15;
                -fx-cursor: hand;
                -fx-effect: dropshadow(gaussian, rgba(79,70,229,0.25), 8, 0, 0, 2);
            }
            .wb-btn-primary:hover { -fx-background-color: linear-gradient(to bottom, #4f46e5, #4338ca); }
            .wb-btn-primary:disabled { -fx-background-color: #c7d2fe; -fx-effect: none; }
            .wb-btn-secondary {
                -fx-background-color: #ffffff;
                -fx-text-fill: #334155;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-border-color: #d6dce8;
                -fx-border-width: 1;
                -fx-border-radius: 9;
                -fx-background-radius: 9;
                -fx-padding: 6 12 6 12;
                -fx-cursor: hand;
            }
            .wb-btn-secondary:hover { -fx-background-color: #f8fafc; -fx-border-color: #94a3b8; }
            .wb-btn-soft {
                -fx-background-color: #eef2ff;
                -fx-text-fill: #4338ca;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-background-radius: 9;
                -fx-padding: 6 12 6 12;
                -fx-cursor: hand;
            }
            .wb-btn-soft:hover { -fx-background-color: #e0e7ff; }
            .wb-btn-emerald {
                -fx-background-color: #ecfdf5;
                -fx-border-color: #a7f3d0;
                -fx-border-radius: 9;
                -fx-background-radius: 9;
                -fx-text-fill: #047857;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-padding: 6 12 6 12;
                -fx-cursor: hand;
            }
            .wb-btn-emerald:hover { -fx-background-color: #d1fae5; }
            .wb-btn-danger {
                -fx-background-color: #fef2f2;
                -fx-border-color: #fecaca;
                -fx-border-radius: 9;
                -fx-background-radius: 9;
                -fx-text-fill: #dc2626;
                -fx-font-weight: bold;
                -fx-font-size: 12px;
                -fx-padding: 6 12 6 12;
                -fx-cursor: hand;
            }
            .wb-btn-danger:hover { -fx-background-color: #fee2e2; }
            .wb-list { -fx-background-color: transparent; -fx-border-color: transparent; -fx-padding: 0; }
            .wb-list .list-cell { -fx-background-color: transparent; -fx-padding: 5 0 5 0; }
            .wb-list .list-cell:filled:selected { -fx-background-color: transparent; }
            .wb-device-card {
                -fx-background-color: #ffffff;
                -fx-background-radius: 14;
                -fx-border-color: #e5e9f2;
                -fx-border-radius: 14;
                -fx-border-width: 1;
                -fx-padding: 13 16 13 16;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.03), 10, 0, 0, 2);
            }
            .wb-device-card:hover { -fx-border-color: #818cf8; -fx-background-color: #fcfdff; }
            .wb-device-name { -fx-font-size: 14.5px; -fx-font-weight: bold; -fx-text-fill: #0f172a; }
            .wb-pill-harmony {
                -fx-background-color: #dbeafe; -fx-text-fill: #1d4ed8; -fx-font-size: 10.5px;
                -fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 2 7 2 7;
            }
            .wb-pill-android {
                -fx-background-color: #d1fae5; -fx-text-fill: #047857; -fx-font-size: 10.5px;
                -fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 2 7 2 7;
            }
            .wb-pill-conn {
                -fx-background-color: #f1f5f9; -fx-text-fill: #475569; -fx-font-size: 10.5px;
                -fx-font-weight: 600; -fx-background-radius: 6; -fx-padding: 2 8 2 8;
            }
            .wb-pill-live {
                -fx-background-color: #ecfdf5; -fx-border-color: #a7f3d0; -fx-border-radius: 99;
                -fx-background-radius: 99; -fx-text-fill: #047857;
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 11px;
                -fx-font-weight: bold; -fx-padding: 5 12 5 12;
            }
            .wb-pill-live-idle {
                -fx-background-color: #f1f5f9; -fx-border-color: #dce2ee; -fx-border-radius: 99;
                -fx-background-radius: 99; -fx-text-fill: #64748b;
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 11px;
                -fx-font-weight: bold; -fx-padding: 5 12 5 12;
            }
            .wb-pill-mdns {
                -fx-background-color: #fef3c7; -fx-text-fill: #b45309; -fx-font-size: 10.5px;
                -fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 2 7 2 7;
            }
            .wb-pill-danger {
                -fx-background-color: #fee2e2; -fx-text-fill: #b91c1c; -fx-font-size: 10px;
                -fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 2 7 2 7;
            }
            .wb-pill-shield {
                -fx-background-color: #fef3c7; -fx-text-fill: #92400e; -fx-font-size: 10px;
                -fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 2 8 2 8;
            }
            .wb-diag-badge {
                -fx-background-color: #ef4444; -fx-text-fill: #ffffff; -fx-font-size: 10.5px;
                -fx-font-weight: bold; -fx-background-radius: 9; -fx-padding: 2 8 2 8; -fx-cursor: hand;
            }
            .wb-mdns-chip {
                -fx-background-color: #f8fafc; -fx-border-color: #e2e8f0; -fx-border-radius: 10;
                -fx-background-radius: 10; -fx-padding: 7 11 7 11;
            }
            .wb-qr-frame {
                -fx-background-color: #ffffff; -fx-background-radius: 14; -fx-border-color: #d6dce8;
                -fx-border-radius: 14; -fx-padding: 10;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.06), 10, 0, 0, 2);
            }
            .wb-app-card {
                -fx-background-color: #ffffff; -fx-background-radius: 13; -fx-border-color: #e5e9f2;
                -fx-border-radius: 13; -fx-padding: 12 13 12 13;
            }
            .wb-app-card:hover { -fx-border-color: #818cf8; -fx-background-color: #fafbff; }
            .wb-otp-card {
                -fx-background-color: #ecfdf5; -fx-background-radius: 13; -fx-border-color: #a7f3d0;
                -fx-border-radius: 13; -fx-padding: 12 14 12 14;
            }
            .wb-otp-code {
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace; -fx-font-size: 19px;
                -fx-font-weight: 800; -fx-text-fill: #047857;
            }
            .wb-notify-card {
                -fx-background-color: #ffffff; -fx-background-radius: 12; -fx-border-color: #e5e9f2;
                -fx-border-radius: 12; -fx-padding: 11 13 11 13;
            }
            .wb-photo-card {
                -fx-background-color: #ffffff; -fx-border-color: #e5e9f2; -fx-border-width: 1;
                -fx-border-radius: 13; -fx-background-radius: 13; -fx-cursor: hand;
            }
            .wb-photo-card:hover { -fx-border-color: #818cf8; }
            .wb-photo-card-selected {
                -fx-background-color: #eef2ff; -fx-border-color: #4f46e5; -fx-border-width: 1.6;
                -fx-border-radius: 13; -fx-background-radius: 13; -fx-cursor: hand;
            }
            .wb-photo-thumb-well { -fx-background-color: #f1f5f9; -fx-background-radius: 10; }
            .wb-kpi-caption { -fx-font-size: 11.5px; -fx-font-weight: bold; -fx-text-fill: #64748b; }
            .wb-kpi-detail { -fx-font-size: 11.5px; -fx-text-fill: #475569; }
            .wb-orion-kpi-col { -fx-padding: 2 14 2 4; }
            .wb-orion-kpi-col-div {
                -fx-border-color: transparent transparent transparent #e5e9f2;
                -fx-border-width: 0 0 0 1;
                -fx-padding: 2 14 2 20;
            }
            .wb-orion-kpi-label { -fx-font-size: 12px; -fx-font-weight: 600; -fx-text-fill: #64748b; }
            .wb-orion-kpi-value { -fx-font-size: 27px; -fx-font-weight: 800; -fx-text-fill: #0f172a; }
            .wb-orion-kpi-sub { -fx-font-size: 11.5px; -fx-text-fill: #64748b; }
            .wb-orion-delta-good {
                -fx-background-color: #ecfdf5; -fx-border-color: #a7f3d0; -fx-border-radius: 6;
                -fx-background-radius: 6; -fx-text-fill: #047857; -fx-font-size: 10.5px;
                -fx-font-weight: bold; -fx-padding: 2 8 2 8;
            }
            .wb-orion-delta-warn {
                -fx-background-color: #fffbeb; -fx-border-color: #fde68a; -fx-border-radius: 6;
                -fx-background-radius: 6; -fx-text-fill: #b45309; -fx-font-size: 10.5px;
                -fx-font-weight: bold; -fx-padding: 2 8 2 8;
            }
            .wb-orion-delta-hot {
                -fx-background-color: #fef2f2; -fx-border-color: #fecaca; -fx-border-radius: 6;
                -fx-background-radius: 6; -fx-text-fill: #dc2626; -fx-font-size: 10.5px;
                -fx-font-weight: bold; -fx-padding: 2 8 2 8;
            }
            .wb-orion-delta-neutral {
                -fx-background-color: #f1f5f9; -fx-border-color: #e2e8f0; -fx-border-radius: 6;
                -fx-background-radius: 6; -fx-text-fill: #64748b; -fx-font-size: 10.5px;
                -fx-font-weight: 600; -fx-padding: 2 8 2 8;
            }
            .wb-orion-core-name {
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 11px; -fx-font-weight: 600; -fx-text-fill: #64748b;
            }
            .wb-orion-core-pct {
                -fx-font-family: "SF Mono", "Menlo", "Consolas", monospace;
                -fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #0f172a;
            }
            .wb-orion-core-track { -fx-background-color: #e5e9f2; -fx-background-radius: 99; }
            .wb-core-card {
                -fx-background-color: #f8fafc; -fx-border-color: #e2e8f0; -fx-border-radius: 11;
                -fx-background-radius: 11; -fx-padding: 9 11 9 11;
            }
            .wb-core-track { -fx-background-color: #e2e8f0; -fx-background-radius: 4; }
            .wb-danger-banner {
                -fx-background-color: #fef2f2; -fx-border-color: #fecaca; -fx-border-radius: 10;
                -fx-background-radius: 10; -fx-text-fill: #991b1b; -fx-font-weight: bold;
                -fx-font-size: 12px; -fx-padding: 9 13 9 13;
            }
            /* ---- 玩机实验室 2.0 Bento & 滑块 & 硬件遥控样式（极光瓷白） ---- */
            .wb-lab-nav {
                -fx-background-color: #eef1f7; -fx-border-color: #dde3ef;
                -fx-border-radius: 12; -fx-background-radius: 12; -fx-padding: 4;
            }
            .wb-lab-tab {
                -fx-background-color: transparent; -fx-text-fill: #475569;
                -fx-font-size: 12px; -fx-font-weight: 600; -fx-background-radius: 8;
                -fx-padding: 6 11 6 11; -fx-cursor: hand;
            }
            .wb-lab-tab:hover { -fx-background-color: rgba(15,23,42,0.05); -fx-text-fill: #0f172a; }
            .wb-lab-tab-active {
                -fx-background-color: #ffffff; -fx-text-fill: #4f46e5; -fx-font-weight: bold;
                -fx-border-color: #dce2ee; -fx-border-radius: 8;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.08), 5, 0, 0, 1);
            }
            .wb-kv-tile {
                -fx-background-color: #f8fafc; -fx-border-color: #e2e8f0;
                -fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 9 11 9 11;
            }
            .wb-kv-label { -fx-font-size: 10.5px; -fx-font-weight: bold; -fx-text-fill: #64748b; }
            .wb-kv-val { -fx-font-size: 12.5px; -fx-font-weight: 600; -fx-text-fill: #0f172a; }
            .wb-bento-tile {
                -fx-background-color: #ffffff; -fx-border-color: #e2e8f0;
                -fx-border-radius: 13; -fx-background-radius: 13; -fx-padding: 13 14 13 14; -fx-cursor: hand;
            }
            .wb-bento-tile:hover { -fx-background-color: #fafbff; -fx-border-color: #818cf8; }
            .wb-hw-btn {
                -fx-background-color: #f8fafc; -fx-border-color: #dbe2ee;
                -fx-border-radius: 10; -fx-background-radius: 10; -fx-text-fill: #1e293b;
                -fx-font-size: 12px; -fx-font-weight: 600; -fx-padding: 9 10 9 10; -fx-cursor: hand;
            }
            .wb-hw-btn:hover { -fx-background-color: #eef2ff; -fx-border-color: #818cf8; -fx-text-fill: #4338ca; }
            .wb-hw-btn-warn {
                -fx-background-color: #fffbeb; -fx-border-color: #fde68a;
                -fx-border-radius: 10; -fx-background-radius: 10; -fx-text-fill: #b45309;
                -fx-font-size: 12px; -fx-font-weight: 600; -fx-padding: 9 10 9 10; -fx-cursor: hand;
            }
            .wb-hw-btn-warn:hover { -fx-background-color: #fef3c7; -fx-border-color: #f59e0b; }
            .wb-hw-btn-danger {
                -fx-background-color: #fef2f2; -fx-border-color: #fecaca;
                -fx-border-radius: 10; -fx-background-radius: 10; -fx-text-fill: #b91c1c;
                -fx-font-size: 12px; -fx-font-weight: 600; -fx-padding: 9 10 9 10; -fx-cursor: hand;
            }
            .wb-hw-btn-danger:hover { -fx-background-color: #fee2e2; -fx-border-color: #f87171; }
            .wb-pill-neutral {
                -fx-background-color: #f1f5f9; -fx-text-fill: #475569; -fx-font-size: 10.5px;
                -fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 2 8 2 8;
            }
            .slider .track { -fx-background-color: #e2e8f0; -fx-background-radius: 4; -fx-pref-height: 6; }
            .slider .thumb {
                -fx-background-color: #4f46e5; -fx-border-color: #ffffff; -fx-border-width: 2;
                -fx-border-radius: 99; -fx-background-radius: 99; -fx-pref-width: 16; -fx-pref-height: 16;
                -fx-cursor: hand; -fx-effect: dropshadow(gaussian, rgba(79,70,229,0.28), 6, 0, 0, 1);
            }
            .wb-code-editor {
                -fx-font-family: "SF Mono", "Menlo", "Monaco", "Consolas", monospace; -fx-font-size: 12px;
                -fx-background-color: #0f172a; -fx-control-inner-background: #0f172a;
                -fx-text-fill: #e2e8f0; -fx-border-color: #cbd5e1; -fx-border-radius: 10; -fx-background-radius: 10;
            }
            .wb-chat-user {
                -fx-background-color: linear-gradient(to bottom right, #4f46e5, #6366f1);
                -fx-background-radius: 14 14 4 14; -fx-padding: 10 14 10 14;
            }
            .wb-chat-ai {
                -fx-background-color: #ffffff; -fx-border-color: #e2e8f0;
                -fx-border-radius: 14 14 14 4; -fx-background-radius: 14 14 14 4; -fx-padding: 11 14 11 14;
            }
            .wb-chat-step {
                -fx-background-color: #f8fafc; -fx-border-color: #e2e8f0;
                -fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 7 11 7 11;
            }
            .wb-scroll { -fx-background-color: transparent; -fx-background: transparent; -fx-border-color: transparent; }
            .wb-scroll > .viewport { -fx-background-color: transparent; }
            .tab-pane > .tab-header-area > .tab-header-background { -fx-background-color: #eef1f7; }
            .tab-pane .tab {
                -fx-background-color: transparent; -fx-background-radius: 8 8 0 0; -fx-padding: 5 14 5 14;
            }
            .tab-pane .tab:selected { -fx-background-color: #ffffff; }
            .tab-pane .tab .tab-label { -fx-text-fill: #475569; -fx-font-size: 12px; -fx-font-weight: 600; }
            .tab-pane .tab:selected .tab-label { -fx-text-fill: #4f46e5; -fx-font-weight: bold; }
            /* ---- Orion 批量文件传输中心（极光浅色） ---- */
            .wb-file-rail {
                -fx-background-color: #ffffff;
                -fx-border-color: #e5e9f2;
                -fx-border-radius: 14;
                -fx-background-radius: 14;
                -fx-border-width: 1;
                -fx-padding: 12 10 12 10;
            }
            .wb-bookmark-btn {
                -fx-background-color: transparent;
                -fx-text-fill: #475569;
                -fx-font-size: 12px;
                -fx-font-weight: 600;
                -fx-alignment: CENTER_LEFT;
                -fx-background-radius: 9;
                -fx-border-radius: 9;
                -fx-border-color: transparent;
                -fx-padding: 7 10 7 10;
                -fx-cursor: hand;
            }
            .wb-bookmark-btn:hover {
                -fx-background-color: #f1f5f9;
                -fx-text-fill: #0f172a;
            }
            .wb-bookmark-btn-active {
                -fx-background-color: #eef2ff;
                -fx-border-color: #c7d2fe;
                -fx-text-fill: #4338ca;
                -fx-font-weight: bold;
            }
            .wb-orion-table {
                -fx-background-color: #ffffff;
                -fx-control-inner-background: #ffffff;
                -fx-table-cell-border-color: transparent;
                -fx-border-color: #e5e9f2;
                -fx-border-radius: 14;
                -fx-background-radius: 14;
                -fx-padding: 2;
            }
            .wb-orion-table .column-header-background {
                -fx-background-color: #f8fafc;
                -fx-background-radius: 12 12 0 0;
            }
            .wb-orion-table .column-header, .wb-orion-table .filler {
                -fx-background-color: transparent;
                -fx-border-color: transparent transparent #e5e9f2 transparent;
                -fx-border-width: 0 0 1 0;
                -fx-size: 36px;
            }
            .wb-orion-table .column-header .label {
                -fx-text-fill: #64748b;
                -fx-font-size: 11.5px;
                -fx-font-weight: bold;
            }
            .wb-orion-table .table-row-cell {
                -fx-cell-size: 38px;
                -fx-background-color: #ffffff;
                -fx-border-color: transparent transparent #f1f5f9 transparent;
                -fx-border-width: 0 0 1 0;
            }
            .wb-orion-table .table-row-cell:hover {
                -fx-background-color: #f8fafc;
            }
            .wb-orion-table .table-row-cell:filled:selected {
                -fx-background-color: #eef2ff;
            }
            .wb-orion-table .table-cell {
                -fx-text-fill: #0f172a;
                -fx-font-size: 12.5px;
                -fx-alignment: CENTER_LEFT;
            }
            .wb-float-action-bar {
                -fx-background-color: rgba(255,255,255,0.97);
                -fx-border-color: #c7d2fe;
                -fx-border-width: 1;
                -fx-border-radius: 14;
                -fx-background-radius: 14;
                -fx-padding: 8 14 8 16;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.16), 20, 0, 0, 6);
            }
            .wb-xfer-card {
                -fx-background-color: #ffffff;
                -fx-border-color: #e5e9f2;
                -fx-border-radius: 12;
                -fx-background-radius: 12;
                -fx-padding: 10 12 10 12;
            }
            .wb-orion-device-card {
                -fx-background-color: #ffffff;
                -fx-border-color: #e5e9f2;
                -fx-border-radius: 16;
                -fx-background-radius: 16;
                -fx-border-width: 1;
                -fx-padding: 16 18 16 18;
                -fx-effect: dropshadow(gaussian, rgba(15,23,42,0.04), 12, 0, 0, 3);
            }
            .wb-orion-device-card:hover {
                -fx-border-color: #818cf8;
                -fx-background-color: #fcfdff;
            }
            """;
}
