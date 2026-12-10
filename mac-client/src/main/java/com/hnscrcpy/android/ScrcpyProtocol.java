package com.hnscrcpy.android;

import com.hnscrcpy.device.AdbLocator;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * scrcpy v3.1 二进制线协议编解码器（纯 Java 实现，零外部二进制依赖）。
 * 严格对齐 upstream scrcpy v3.1 的 Options / Streamer / ControlMessageReader / DeviceMessageWriter。
 */
public final class ScrcpyProtocol {

    public static final String SERVER_VERSION = AdbLocator.SCRCPY_SERVER_VERSION;
    public static final String REMOTE_SERVER_PATH = "/data/local/tmp/scrcpy-server.jar";

    // Codec IDs (big-endian ASCII 4 bytes)
    public static final int CODEC_H264 = 0x68323634; // "h264"
    public static final int CODEC_RAW_AUDIO = 0x00726177; // "\0raw" (48000Hz, 2ch, S16LE)
    public static final int AUDIO_SAMPLE_RATE = 48000;
    public static final int AUDIO_CHANNELS = 2;
    public static final int AUDIO_SAMPLE_BITS = 16;

    // Media packet header flags (12 bytes: long ptsAndFlags + int packetSize)
    public static final long PACKET_FLAG_CONFIG = 1L << 63;
    public static final long PACKET_FLAG_KEY_FRAME = 1L << 62;

    // ControlMessage types
    public static final int TYPE_INJECT_KEYCODE = 0;
    public static final int TYPE_INJECT_TEXT = 1;
    public static final int TYPE_INJECT_TOUCH_EVENT = 2;
    public static final int TYPE_INJECT_SCROLL_EVENT = 3;
    public static final int TYPE_BACK_OR_SCREEN_ON = 4;
    public static final int TYPE_SET_CLIPBOARD = 9;
    public static final int TYPE_SET_DISPLAY_POWER = 10;
    public static final int TYPE_ROTATE_DEVICE = 11;
    public static final int TYPE_START_APP = 16;
    public static final int TYPE_RESET_VIDEO = 17;

    // DeviceMessage types
    public static final int DEVICE_MSG_TYPE_CLIPBOARD = 0;
    public static final int DEVICE_MSG_TYPE_ACK_CLIPBOARD = 1;
    public static final int DEVICE_MSG_TYPE_UHID_OUTPUT = 2;

    // Android KeyEvent / MotionEvent actions
    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int ACTION_MOVE = 2;

    // Android MotionEvent button masks
    public static final int BUTTON_PRIMARY = 1;
    public static final int BUTTON_SECONDARY = 1 << 1;
    public static final int BUTTON_TERTIARY = 1 << 2;

    // scrcpy pointer IDs
    public static final long POINTER_ID_MOUSE = -1L;
    public static final long POINTER_ID_GENERIC_FINGER = -2L;

    // Android standard KeyEvent.KEYCODE_*
    public static final int AKEYCODE_HOME = 3;
    public static final int AKEYCODE_BACK = 4;
    public static final int AKEYCODE_DPAD_UP = 19;
    public static final int AKEYCODE_DPAD_DOWN = 20;
    public static final int AKEYCODE_DPAD_LEFT = 21;
    public static final int AKEYCODE_DPAD_RIGHT = 22;
    public static final int AKEYCODE_VOLUME_UP = 24;
    public static final int AKEYCODE_VOLUME_DOWN = 25;
    public static final int AKEYCODE_POWER = 26;
    public static final int AKEYCODE_TAB = 61;
    public static final int AKEYCODE_ENTER = 66;
    public static final int AKEYCODE_DEL = 67;
    public static final int AKEYCODE_MEDIA_PLAY_PAUSE = 85;
    public static final int AKEYCODE_MEDIA_STOP = 86;
    public static final int AKEYCODE_MEDIA_NEXT = 87;
    public static final int AKEYCODE_MEDIA_PREVIOUS = 88;
    public static final int AKEYCODE_ESCAPE = 111;
    public static final int AKEYCODE_APP_SWITCH = 187;

    public static final int MAX_CLIPBOARD_BYTES = (1 << 18) - 14;
    public static final int MAX_INJECT_TEXT_BYTES = 300;

    public record VideoCodecMeta(int codecId, int width, int height) { }

    public record MediaPacket(long ptsAndFlags, byte[] payload) {
        public boolean isConfig() {
            return (ptsAndFlags & PACKET_FLAG_CONFIG) != 0;
        }

        public boolean isKeyFrame() {
            return (ptsAndFlags & PACKET_FLAG_KEY_FRAME) != 0;
        }
    }

    private ScrcpyProtocol() {
    }

    /** 构造 Android 设备端 {@code app_process} 启动命令。 */
    public static String buildServerLaunchCommand(int scid, int videoBitRateBps, int maxFps,
                                                  boolean audioEnabled) {
        String scidHex = String.format("%08x", scid & 0x7FFFFFFF);
        int bitRate = Math.max(1_000_000, Math.min(videoBitRateBps, 50_000_000));
        int fps = Math.max(15, Math.min(maxFps, 120));
        return "CLASSPATH=" + REMOTE_SERVER_PATH
                + " app_process / com.genymobile.scrcpy.Server " + SERVER_VERSION
                + " scid=" + scidHex
                + " log_level=info"
                + " tunnel_forward=true"
                + " video=true"
                + " video_codec=h264"
                + " video_bit_rate=" + bitRate
                + " max_fps=" + fps
                + " audio=" + audioEnabled
                + " audio_codec=raw"
                + " control=true"
                + " send_dummy_byte=true"
                + " send_device_meta=true"
                + " send_codec_meta=true"
                + " send_frame_meta=true"
                + " clipboard_autosync=true"
                + " cleanup=true"
                + " stay_awake=true";
    }

    /** 构造 Android 独立虚拟屏（应用多开）启动命令；不点亮手机物理主屏。 */
    public static String buildVirtualDisplayLaunchCommand(int scid, int videoBitRateBps, int maxFps,
                                                          boolean audioEnabled, String newDisplaySpec) {
        String scidHex = String.format("%08x", scid & 0x7FFFFFFF);
        int bitRate = Math.max(1_000_000, Math.min(videoBitRateBps, 40_000_000));
        int fps = Math.max(15, Math.min(maxFps, 120));
        String display = (newDisplaySpec == null || newDisplaySpec.isBlank()) ? "1080x2160/320" : newDisplaySpec;
        return "CLASSPATH=" + REMOTE_SERVER_PATH
                + " app_process / com.genymobile.scrcpy.Server " + SERVER_VERSION
                + " scid=" + scidHex
                + " log_level=info"
                + " tunnel_forward=true"
                + " new_display=" + display
                + " vd_destroy_content=true"
                + " vd_system_decorations=true"
                + " video=true"
                + " video_codec=h264"
                + " video_bit_rate=" + bitRate
                + " max_fps=" + fps
                + " audio=" + audioEnabled
                + " audio_codec=raw"
                + " control=true"
                + " send_dummy_byte=true"
                + " send_device_meta=true"
                + " send_codec_meta=true"
                + " send_frame_meta=true"
                + " clipboard_autosync=true"
                + " cleanup=true"
                + " power_on=false";
    }

    /** 构造 Android 已安装应用列表查询命令（带中文显示名）。 */
    public static String buildListAppsCommand() {
        return "CLASSPATH=" + REMOTE_SERVER_PATH
                + " app_process / com.genymobile.scrcpy.Server " + SERVER_VERSION
                + " list_apps=true cleanup=false";
    }

    /** 构造 Android 纯音频流转（无视频）{@code app_process} 启动命令。 */
    public static String buildAudioOnlyServerLaunchCommand(int scid) {
        String scidHex = String.format("%08x", scid & 0x7FFFFFFF);
        return "CLASSPATH=" + REMOTE_SERVER_PATH
                + " app_process / com.genymobile.scrcpy.Server " + SERVER_VERSION
                + " scid=" + scidHex
                + " log_level=info"
                + " tunnel_forward=true"
                + " video=false"
                + " audio=true"
                + " audio_codec=raw"
                + " control=true"
                + " send_dummy_byte=true"
                + " send_device_meta=true"
                + " send_codec_meta=true"
                + " send_frame_meta=true"
                + " clipboard_autosync=false"
                + " cleanup=true"
                + " power_on=false";
    }

    /** abstract Unix socket 名：{@code localabstract:scrcpy_<8-hex>}。 */
    public static String localAbstractSocketName(int scid) {
        return String.format("localabstract:scrcpy_%08x", scid & 0x7FFFFFFF);
    }

    /** 读取 64 字节 NUL 填充的 UTF-8 设备名称。 */
    public static String readDeviceMetaName(InputStream in) throws IOException {
        byte[] buf = new byte[64];
        new DataInputStream(in).readFully(buf);
        int end = 0;
        while (end < buf.length && buf[end] != 0) {
            end++;
        }
        return new String(buf, 0, end, StandardCharsets.UTF_8).trim();
    }

    /** 读取 12 字节视频编解码器元数据（codecId + width + height）。 */
    public static VideoCodecMeta readVideoCodecMeta(InputStream in) throws IOException {
        DataInputStream dis = new DataInputStream(in);
        int codecId = dis.readInt();
        int width = dis.readInt();
        int height = dis.readInt();
        return new VideoCodecMeta(codecId, width, height);
    }

    /** 读取 4 字节音频编解码器 ID（0 表示设备端禁用音频，1 表示配置错误）。 */
    public static int readAudioCodecId(InputStream in) throws IOException {
        return new DataInputStream(in).readInt();
    }

    /** 读取 12 字节帧头 + 帧负载。流正常关闭返回 null。 */
    public static MediaPacket readMediaPacket(DataInputStream dis) throws IOException {
        long ptsAndFlags;
        try {
            ptsAndFlags = dis.readLong();
        } catch (java.io.EOFException eof) {
            return null;
        }
        int size = dis.readInt();
        if (size < 0 || size > 32 * 1024 * 1024) {
            throw new IOException("invalid scrcpy packet size: " + size);
        }
        byte[] payload = new byte[size];
        dis.readFully(payload);
        return new MediaPacket(ptsAndFlags, payload);
    }

    // ---- ControlMessage 编码 ----

    public static byte[] encodeKeycode(int action, int keycode, int repeat, int metaState) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(14);
        DataOutputStream dos = new DataOutputStream(baos);
        try {
            dos.writeByte(TYPE_INJECT_KEYCODE);
            dos.writeByte(action & 0xFF);
            dos.writeInt(keycode);
            dos.writeInt(repeat);
            dos.writeInt(metaState);
        } catch (IOException ignored) {
        }
        return baos.toByteArray();
    }

    public static byte[] encodeInjectText(String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_INJECT_TEXT_BYTES) {
            utf8 = java.util.Arrays.copyOf(utf8, MAX_INJECT_TEXT_BYTES);
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream(5 + utf8.length);
        DataOutputStream dos = new DataOutputStream(baos);
        try {
            dos.writeByte(TYPE_INJECT_TEXT);
            dos.writeInt(utf8.length);
            dos.write(utf8);
        } catch (IOException ignored) {
        }
        return baos.toByteArray();
    }

    public static byte[] encodeTouchEvent(int action, long pointerId,
                                          int x, int y, int screenWidth, int screenHeight,
                                          float pressure, int actionButton, int buttons) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
        DataOutputStream dos = new DataOutputStream(baos);
        try {
            dos.writeByte(TYPE_INJECT_TOUCH_EVENT);
            dos.writeByte(action & 0xFF);
            dos.writeLong(pointerId);
            dos.writeInt(x);
            dos.writeInt(y);
            dos.writeShort(screenWidth & 0xFFFF);
            dos.writeShort(screenHeight & 0xFFFF);
            dos.writeShort(floatToU16FixedPoint(pressure));
            dos.writeInt(actionButton);
            dos.writeInt(buttons);
        } catch (IOException ignored) {
        }
        return baos.toByteArray();
    }

    public static byte[] encodeScrollEvent(int x, int y, int screenWidth, int screenHeight,
                                           float hScroll, float vScroll, int buttons) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(21);
        DataOutputStream dos = new DataOutputStream(baos);
        try {
            dos.writeByte(TYPE_INJECT_SCROLL_EVENT);
            dos.writeInt(x);
            dos.writeInt(y);
            dos.writeShort(screenWidth & 0xFFFF);
            dos.writeShort(screenHeight & 0xFFFF);
            dos.writeShort(floatToI16FixedPoint(hScroll));
            dos.writeShort(floatToI16FixedPoint(vScroll));
            dos.writeInt(buttons);
        } catch (IOException ignored) {
        }
        return baos.toByteArray();
    }

    public static byte[] encodeSetClipboard(long sequence, boolean paste, String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_CLIPBOARD_BYTES) {
            utf8 = java.util.Arrays.copyOf(utf8, MAX_CLIPBOARD_BYTES);
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream(14 + utf8.length);
        DataOutputStream dos = new DataOutputStream(baos);
        try {
            dos.writeByte(TYPE_SET_CLIPBOARD);
            dos.writeLong(sequence);
            dos.writeByte(paste ? 1 : 0);
            dos.writeInt(utf8.length);
            dos.write(utf8);
        } catch (IOException ignored) {
        }
        return baos.toByteArray();
    }

    public static byte[] encodeSetDisplayPower(boolean on) {
        return new byte[]{(byte) TYPE_SET_DISPLAY_POWER, (byte) (on ? 1 : 0)};
    }

    public static byte[] encodeRotateDevice() {
        return new byte[]{(byte) TYPE_ROTATE_DEVICE};
    }

    public static byte[] encodeStartApp(String name) {
        byte[] utf8 = (name == null ? "" : name).getBytes(StandardCharsets.UTF_8);
        if (utf8.length > 255) {
            utf8 = java.util.Arrays.copyOf(utf8, 255);
        }
        byte[] out = new byte[2 + utf8.length];
        out[0] = (byte) TYPE_START_APP;
        out[1] = (byte) (utf8.length & 0xFF);
        System.arraycopy(utf8, 0, out, 2, utf8.length);
        return out;
    }

    public static byte[] encodeResetVideo() {
        return new byte[]{(byte) TYPE_RESET_VIDEO};
    }

    /** 将 [0.0, 1.0] 转为 scrcpy u16 定点数。 */
    public static int floatToU16FixedPoint(float value) {
        float clamped = Math.max(0.0f, Math.min(1.0f, value));
        int u = Math.round(clamped * 65535.0f);
        return Math.min(0xFFFF, Math.max(0, u));
    }

    /** 将 [-1.0, 1.0] 转为 scrcpy i16 定点数。 */
    public static short floatToI16FixedPoint(float value) {
        float clamped = Math.max(-1.0f, Math.min(1.0f, value));
        int i = Math.round(clamped * 32767.0f);
        return (short) Math.max(-32768, Math.min(32767, i));
    }
}
