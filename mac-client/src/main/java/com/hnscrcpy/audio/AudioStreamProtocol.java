package com.hnscrcpy.audio;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * UniLink 原生鸿蒙音频内录推流协议（ULKA v1）解析器。
 *
 * <p>协议格式（网络字节序 Big-Endian）：
 * <ol>
 *   <li>手机伴侣连接建立后先发送 20 字节握手头：
 *       {@code [magic="ULKA":u32][version=1:u16][flags=0:u16][sampleRate:u32][channels:u32][bitDepth:u32]}</li>
 *   <li>桌面端校验后回写 4 字节确认包：{@code ['O','K',0x00,0x01]}</li>
 *   <li>随后持续传输带类型标签的数据包：{@code [packetType:u8][payloadLen:u32_be][payload]}
 *       （{@code 0x01}=PCM S16LE 音频帧，{@code 0x02}=心跳包）</li>
 * </ol>
 */
public final class AudioStreamProtocol {

    public static final int PHONE_AUDIO_PORT = 19960;
    public static final int MAGIC_NUMBER = 0x554C4B41; // "ULKA"
    public static final int PROTOCOL_VERSION = 1;
    public static final int FLAGS_PCM_S16LE = 0;
    public static final int METADATA_SIZE = 20;
    public static final byte[] ACK_BYTES = new byte[]{'O', 'K', 0x00, 0x01};
    public static final byte PACKET_PCM = 0x01;
    public static final byte PACKET_HEARTBEAT = 0x02;
    public static final int MAX_FRAME_BYTES = 512 * 1024;

    public record AudioMeta(int sampleRate, int channels, int bitDepth) {
        public int bytesPerFrame() {
            return Math.max(1, channels * (bitDepth / 8));
        }

        public int bytesPerSecond() {
            return sampleRate * bytesPerFrame();
        }
    }

    private AudioStreamProtocol() {
    }

    public static AudioMeta readHeader(InputStream in) throws IOException {
        byte[] raw = new byte[METADATA_SIZE];
        readFully(in, raw, 0, METADATA_SIZE);
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        int magic = bb.getInt();
        if (magic != MAGIC_NUMBER) {
            throw new IOException(String.format(
                    "UniLink 音频流魔数不匹配: expected=0x%08X, actual=0x%08X", MAGIC_NUMBER, magic));
        }
        int version = Short.toUnsignedInt(bb.getShort());
        if (version != PROTOCOL_VERSION) {
            throw new IOException("不支持的 UniLink 音频协议版本: " + version);
        }
        bb.getShort(); // flags (reserved)
        int sampleRate = bb.getInt();
        int channels = bb.getInt();
        int bitDepth = bb.getInt();
        if (sampleRate < 8000 || sampleRate > 192000) {
            sampleRate = 48000;
        }
        if (channels < 1 || channels > 8) {
            channels = 2;
        }
        if (bitDepth != 8 && bitDepth != 16 && bitDepth != 24 && bitDepth != 32) {
            bitDepth = 16;
        }
        return new AudioMeta(sampleRate, channels, bitDepth);
    }

    public static void writeHeader(OutputStream out, AudioMeta meta) throws IOException {
        ByteBuffer bb = ByteBuffer.allocate(METADATA_SIZE).order(ByteOrder.BIG_ENDIAN);
        bb.putInt(MAGIC_NUMBER);
        bb.putShort((short) PROTOCOL_VERSION);
        bb.putShort((short) FLAGS_PCM_S16LE);
        bb.putInt(meta.sampleRate());
        bb.putInt(meta.channels());
        bb.putInt(meta.bitDepth());
        out.write(bb.array());
        out.flush();
    }

    public static void sendAck(OutputStream out) throws IOException {
        out.write(ACK_BYTES);
        out.flush();
    }

    public static boolean readAck(InputStream in) throws IOException {
        byte[] ack = new byte[ACK_BYTES.length];
        readFully(in, ack, 0, ack.length);
        return java.util.Arrays.equals(ack, ACK_BYTES);
    }

    /**
     * 读取下一帧 PCM 数据，写入 {@code bufferHolder[0]}（容量不足时自动扩容），返回实际字节数。
     * 自动忽略心跳包；对端正常关闭时返回 -1。
     */
    public static int readFrame(InputStream in, byte[][] bufferHolder) throws IOException {
        byte[] lenBytes = new byte[4];
        while (true) {
            int type = in.read();
            if (type < 0) {
                return -1;
            }
            readFully(in, lenBytes, 0, 4);
            int payloadLen = ByteBuffer.wrap(lenBytes).order(ByteOrder.BIG_ENDIAN).getInt();
            if (payloadLen < 0 || payloadLen > MAX_FRAME_BYTES) {
                throw new IOException("非法的 UniLink 音频帧长度: " + payloadLen);
            }
            if (type == PACKET_HEARTBEAT) {
                if (payloadLen > 0) {
                    byte[] discard = new byte[payloadLen];
                    readFully(in, discard, 0, payloadLen);
                }
                continue;
            }
            if (type != PACKET_PCM) {
                if (payloadLen > 0) {
                    byte[] discard = new byte[payloadLen];
                    readFully(in, discard, 0, payloadLen);
                }
                continue;
            }
            if (payloadLen == 0) {
                continue;
            }
            byte[] buf = bufferHolder[0];
            if (buf == null || buf.length < payloadLen) {
                buf = new byte[Math.max(payloadLen, 16 * 1024)];
                bufferHolder[0] = buf;
            }
            readFully(in, buf, 0, payloadLen);
            return payloadLen;
        }
    }

    public static void writeFrame(OutputStream out, byte[] pcm, int offset, int len) throws IOException {
        ByteBuffer hdr = ByteBuffer.allocate(5).order(ByteOrder.BIG_ENDIAN);
        hdr.put(PACKET_PCM);
        hdr.putInt(len);
        out.write(hdr.array());
        out.write(pcm, offset, len);
        out.flush();
    }

    public static void writeHeartbeat(OutputStream out) throws IOException {
        ByteBuffer hdr = ByteBuffer.allocate(5).order(ByteOrder.BIG_ENDIAN);
        hdr.put(PACKET_HEARTBEAT);
        hdr.putInt(0);
        out.write(hdr.array());
        out.flush();
    }

    /** 对 S16LE PCM 采样原地施加线性音量增益（带饱和截断防爆音）。 */
    public static void applyGainS16LE(byte[] pcm, int len, float gain) {
        if (Math.abs(gain - 1.0f) < 0.001f) {
            return;
        }
        if (gain <= 0.0001f) {
            java.util.Arrays.fill(pcm, 0, len, (byte) 0);
            return;
        }
        for (int i = 0; i + 1 < len; i += 2) {
            short sample = (short) ((pcm[i] & 0xFF) | (pcm[i + 1] << 8));
            int scaled = Math.round(sample * gain);
            if (scaled > Short.MAX_VALUE) {
                scaled = Short.MAX_VALUE;
            } else if (scaled < Short.MIN_VALUE) {
                scaled = Short.MIN_VALUE;
            }
            pcm[i] = (byte) (scaled & 0xFF);
            pcm[i + 1] = (byte) ((scaled >> 8) & 0xFF);
        }
    }

    /** 检测 S16LE PCM 帧是否包含高于阈值的有效音频信号（用于同步系统媒体中心播放/暂停态）。 */
    public static boolean hasAudibleSignalS16LE(byte[] pcm, int len, int threshold) {
        if (pcm == null || len < 2) {
            return false;
        }
        int limit = Math.min(len, pcm.length) - 1;
        for (int i = 0; i < limit; i += 2) {
            int sample = (short) ((pcm[i] & 0xFF) | (pcm[i + 1] << 8));
            if (sample > threshold || sample < -threshold) {
                return true;
            }
        }
        return false;
    }

    static void readFully(InputStream in, byte[] dst, int off, int len) throws IOException {
        int read = 0;
        while (read < len) {
            int n = in.read(dst, off + read, len - read);
            if (n < 0) {
                throw new EOFException("音频流意外结束（已读 " + read + "/" + len + " 字节）");
            }
            read += n;
        }
    }
}
