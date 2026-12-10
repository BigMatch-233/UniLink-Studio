package com.hnscrcpy.android;

import com.hnscrcpy.control.CoordinateMapper;
import com.hnscrcpy.control.DeviceController;
import com.hnscrcpy.control.RemoteController;
import com.hnscrcpy.control.TextInputTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Android scrcpy v3.1 原生二进制远控实现（毫秒级延迟，支持触摸/鼠标/滚轮/键盘/中文粘贴/息屏控屏/双向剪贴板）。
 */
public final class ScrcpyController implements RemoteController, TextInputTarget {

    private static final Logger log = LoggerFactory.getLogger(ScrcpyController.class);

    private final CoordinateMapper mapper;
    private final Object writeLock = new Object();
    private final AtomicLong clipboardSeq = new AtomicLong(1);
    private volatile OutputStream out;
    private volatile Socket socket;
    private volatile Thread readerThread;
    private volatile Consumer<String> remoteClipboardListener = s -> { };

    public ScrcpyController(CoordinateMapper mapper) {
        this.mapper = mapper;
    }

    /** 绑定已连接的 scrcpy control socket，并启动设备→Mac 剪贴板同步读线程。 */
    public void attachSocket(Socket controlSocket) throws IOException {
        detachSocket();
        this.socket = controlSocket;
        this.out = controlSocket.getOutputStream();
        Thread t = new Thread(() -> readDeviceMessages(controlSocket), "scrcpy-ctrl-read");
        t.setDaemon(true);
        this.readerThread = t;
        t.start();
    }

    public void detachSocket() {
        Socket s = this.socket;
        this.socket = null;
        this.out = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    public void setRemoteClipboardListener(Consumer<String> listener) {
        this.remoteClipboardListener = listener != null ? listener : s -> { };
    }

    private void readDeviceMessages(Socket sock) {
        try (DataInputStream dis = new DataInputStream(sock.getInputStream())) {
            while (!sock.isClosed()) {
                int type;
                try {
                    type = dis.readUnsignedByte();
                } catch (IOException eof) {
                    break;
                }
                if (type == ScrcpyProtocol.DEVICE_MSG_TYPE_CLIPBOARD) {
                    int len = dis.readInt();
                    if (len < 0 || len > ScrcpyProtocol.MAX_CLIPBOARD_BYTES) {
                        break;
                    }
                    byte[] data = new byte[len];
                    dis.readFully(data);
                    String text = new String(data, StandardCharsets.UTF_8);
                    log.debug("received Android clipboard ({} chars)", text.length());
                    try {
                        remoteClipboardListener.accept(text);
                    } catch (RuntimeException ignored) {
                    }
                } else if (type == ScrcpyProtocol.DEVICE_MSG_TYPE_ACK_CLIPBOARD) {
                    dis.readLong();
                } else if (type == ScrcpyProtocol.DEVICE_MSG_TYPE_UHID_OUTPUT) {
                    dis.readUnsignedShort(); // id
                    int size = dis.readUnsignedShort();
                    dis.skipNBytes(size);
                } else {
                    log.debug("unknown scrcpy device message type: {}", type);
                    break;
                }
            }
        } catch (IOException e) {
            log.debug("scrcpy control reader ended: {}", e.toString());
        }
    }

    private void send(byte[] packet) {
        OutputStream os = this.out;
        if (os == null) {
            return;
        }
        synchronized (writeLock) {
            try {
                os.write(packet);
                os.flush();
            } catch (IOException e) {
                log.debug("scrcpy control send failed: {}", e.toString());
            }
        }
    }

    private void pressKey(int androidKeyCode) {
        send(ScrcpyProtocol.encodeKeycode(ScrcpyProtocol.ACTION_DOWN, androidKeyCode, 0, 0));
        send(ScrcpyProtocol.encodeKeycode(ScrcpyProtocol.ACTION_UP, androidKeyCode, 0, 0));
    }

    // ---- 触摸 / 鼠标 / 滚轮 ----

    @Override
    public void touchDown(int x, int y) {
        send(ScrcpyProtocol.encodeTouchEvent(
                ScrcpyProtocol.ACTION_DOWN,
                ScrcpyProtocol.POINTER_ID_GENERIC_FINGER,
                x, y, mapper.currentWidth(), mapper.currentHeight(),
                1.0f, 0, 0));
    }

    @Override
    public void touchMove(int x, int y) {
        send(ScrcpyProtocol.encodeTouchEvent(
                ScrcpyProtocol.ACTION_MOVE,
                ScrcpyProtocol.POINTER_ID_GENERIC_FINGER,
                x, y, mapper.currentWidth(), mapper.currentHeight(),
                1.0f, 0, 0));
    }

    @Override
    public void touchUp(int x, int y) {
        send(ScrcpyProtocol.encodeTouchEvent(
                ScrcpyProtocol.ACTION_UP,
                ScrcpyProtocol.POINTER_ID_GENERIC_FINGER,
                x, y, mapper.currentWidth(), mapper.currentHeight(),
                0.0f, 0, 0));
    }

    @Override
    public void mouseDown(String button, int x, int y) {
        if (DeviceController.MOUSE_RIGHT.equals(button)) {
            keyBack();
            return;
        }
        int mask = buttonMask(button);
        send(ScrcpyProtocol.encodeTouchEvent(
                ScrcpyProtocol.ACTION_DOWN,
                ScrcpyProtocol.POINTER_ID_MOUSE,
                x, y, mapper.currentWidth(), mapper.currentHeight(),
                1.0f, mask, mask));
    }

    @Override
    public void mouseMove(String button, int x, int y) {
        if (DeviceController.MOUSE_RIGHT.equals(button)) {
            return;
        }
        int mask = buttonMask(button);
        send(ScrcpyProtocol.encodeTouchEvent(
                ScrcpyProtocol.ACTION_MOVE,
                ScrcpyProtocol.POINTER_ID_MOUSE,
                x, y, mapper.currentWidth(), mapper.currentHeight(),
                1.0f, 0, mask));
    }

    @Override
    public void mouseUp(String button, int x, int y) {
        if (DeviceController.MOUSE_RIGHT.equals(button)) {
            return;
        }
        int mask = buttonMask(button);
        send(ScrcpyProtocol.encodeTouchEvent(
                ScrcpyProtocol.ACTION_UP,
                ScrcpyProtocol.POINTER_ID_MOUSE,
                x, y, mapper.currentWidth(), mapper.currentHeight(),
                0.0f, mask, 0));
    }

    @Override
    public void mouseWheelUp(int x, int y) {
        send(ScrcpyProtocol.encodeScrollEvent(
                x, y, mapper.currentWidth(), mapper.currentHeight(), 0.0f, 1.0f, 0));
    }

    @Override
    public void mouseWheelDown(int x, int y) {
        send(ScrcpyProtocol.encodeScrollEvent(
                x, y, mapper.currentWidth(), mapper.currentHeight(), 0.0f, -1.0f, 0));
    }

    @Override
    public void mouseWheelStop(int x, int y) {
        // scrcpy 滚轮为单次离散事件，无需 stop 包
    }

    private static int buttonMask(String button) {
        if (DeviceController.MOUSE_RIGHT.equals(button)) {
            return ScrcpyProtocol.BUTTON_SECONDARY;
        }
        if (DeviceController.MOUSE_MIDDLE.equals(button)) {
            return ScrcpyProtocol.BUTTON_TERTIARY;
        }
        return ScrcpyProtocol.BUTTON_PRIMARY;
    }

    // ---- 导航 / 媒体 / 编辑按键 ----

    @Override
    public void keyHome() {
        pressKey(ScrcpyProtocol.AKEYCODE_HOME);
    }

    @Override
    public void keyBack() {
        pressKey(ScrcpyProtocol.AKEYCODE_BACK);
    }

    @Override
    public void keyRecentTasks() {
        pressKey(ScrcpyProtocol.AKEYCODE_APP_SWITCH);
    }

    @Override
    public void keyPower() {
        pressKey(ScrcpyProtocol.AKEYCODE_POWER);
    }

    @Override
    public void keyVolumeUp() {
        pressKey(ScrcpyProtocol.AKEYCODE_VOLUME_UP);
    }

    @Override
    public void keyVolumeDown() {
        pressKey(ScrcpyProtocol.AKEYCODE_VOLUME_DOWN);
    }

    @Override
    public void keyMediaPlayPause() {
        pressKey(ScrcpyProtocol.AKEYCODE_MEDIA_PLAY_PAUSE);
    }

    @Override
    public void keyMediaNext() {
        pressKey(ScrcpyProtocol.AKEYCODE_MEDIA_NEXT);
    }

    @Override
    public void keyMediaPrevious() {
        pressKey(ScrcpyProtocol.AKEYCODE_MEDIA_PREVIOUS);
    }

    @Override
    public void keyMediaStop() {
        pressKey(ScrcpyProtocol.AKEYCODE_MEDIA_STOP);
    }

    @Override
    public void keyEnter() {
        pressKey(ScrcpyProtocol.AKEYCODE_ENTER);
    }

    @Override
    public void keyBackspace() {
        pressKey(ScrcpyProtocol.AKEYCODE_DEL);
    }

    @Override
    public void keyTab() {
        pressKey(ScrcpyProtocol.AKEYCODE_TAB);
    }

    @Override
    public void keyEscape() {
        pressKey(ScrcpyProtocol.AKEYCODE_ESCAPE);
    }

    @Override
    public void keyDpadUp() {
        pressKey(ScrcpyProtocol.AKEYCODE_DPAD_UP);
    }

    @Override
    public void keyDpadDown() {
        pressKey(ScrcpyProtocol.AKEYCODE_DPAD_DOWN);
    }

    @Override
    public void keyDpadLeft() {
        pressKey(ScrcpyProtocol.AKEYCODE_DPAD_LEFT);
    }

    @Override
    public void keyDpadRight() {
        pressKey(ScrcpyProtocol.AKEYCODE_DPAD_RIGHT);
    }

    @Override
    public void setRotationHorizontal() {
        send(ScrcpyProtocol.encodeRotateDevice());
    }

    @Override
    public void setRotationVertical() {
        send(ScrcpyProtocol.encodeRotateDevice());
    }

    @Override
    public boolean typeKeyChar(char c) {
        if (c >= 0x20 && c <= 0x7E) {
            send(ScrcpyProtocol.encodeInjectText(String.valueOf(c)));
            return true;
        }
        return false;
    }

    @Override
    public boolean supportsDisplayPower() {
        return true;
    }

    @Override
    public void setDisplayPower(boolean on) {
        send(ScrcpyProtocol.encodeSetDisplayPower(on));
    }

    public void resetVideo() {
        send(ScrcpyProtocol.encodeResetVideo());
    }

    /** 在当前显示（或独立虚拟屏）中启动指定包名应用；前缀 '+' 可强制从主屏迁移至虚拟屏。 */
    public void startApp(String packageName) {
        if (packageName != null && !packageName.isBlank()) {
            send(ScrcpyProtocol.encodeStartApp(packageName.trim()));
        }
    }

    /** 静默同步 Mac 剪贴板文本到 Android 设备剪贴板（不自动粘贴）。 */
    public void setClipboardSilent(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        long seq = clipboardSeq.getAndIncrement();
        send(ScrcpyProtocol.encodeSetClipboard(seq, false, text));
    }

    // ---- TextInputTarget（ASCII 走 INJECT_TEXT，中文/多行走 SET_CLIPBOARD + paste） ----

    @Override
    public void setAnchor(int x, int y) {
        // scrcpy 直接向当前聚焦输入框注入文本，无需坐标锚点
    }

    @Override
    public void append(String text) {
        injectNow(text);
    }

    @Override
    public void injectNow(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (isPurePrintableAscii(text) && text.length() <= ScrcpyProtocol.MAX_INJECT_TEXT_BYTES) {
            send(ScrcpyProtocol.encodeInjectText(text));
        } else {
            long seq = clipboardSeq.getAndIncrement();
            send(ScrcpyProtocol.encodeSetClipboard(seq, true, text));
        }
    }

    @Override
    public void flushSync() {
        // scrcpy 文本发送即时生效，无需延迟缓冲冲刷
    }

    @Override
    public void close() {
        detachSocket();
    }

    private static boolean isPurePrintableAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                return false;
            }
        }
        return true;
    }
}
