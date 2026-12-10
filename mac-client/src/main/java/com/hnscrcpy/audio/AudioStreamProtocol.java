package com.hnscrcpy.audio;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 鸿蒙手机端音频内录推流协议解析器（兼容 jmScrcpy OH_AVScreenCapture TCP 9960 协议）。
 *
 * <p>协议格式：
 * <ol>
 *   <li>手机端连接建立后先发送 16 字节元数据头（小端 uint32 × 4）：
 *       {@code [magic, sampleRate, channelCount, bitDepth]}</li>
 *   <li>电脑端收到元数据后回写 1 字节语言码（0=zh_CN）</li>
 *   <li>随后持续传输帧：{@code [frameLen: uint32_le][PCM S16LE bytes]}</li>
 * </ol>
 */
public final class AudioStreamProtocol {

    public static final int PHONE_AUDIO_PORT = 9960;
    public static final int MAGIC_NUMBER = 1381258049;
    public static final int METADATA_SIZE = 16;
    public static final byte LANG_ZH_CN = 0;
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
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int magic = bb.getInt();
        if (magic != MAGIC_NUMBER) {
            throw new IOException("音频流魔数不匹配: expected=" + MAGIC_NUMBER + ", actual=" + magic);
        }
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
        ByteBuffer bb = ByteBuffer.allocate(METADATA_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(MAGIC_NUMBER);
        bb.putInt(meta.sampleRate());
        bb.putInt(meta.channels());
        bb.putInt(meta.bitDepth());
        out.write(bb.array());
        out.flush();
    }

    public static void sendLanguageAck(OutputStream out, byte langCode) throws IOException {
        out.write(new byte[]{langCode});
        out.flush();
    }

    /**
     * 读取下一帧 PCM 数据，写入 {@code bufferHolder[0]}（容量不足时自动扩容），返回实际字节数。
     * 对端正常关闭时返回 -1。
     */
    public static int readFrame(InputStream in, byte[][] bufferHolder) throws IOException {
        byte[] lenBytes = new byte[4];
        int first = in.read();
        if (first < 0) {
            return -1;
        }
        lenBytes[0] = (byte) first;
        readFully(in, lenBytes, 1, 3);
        int frameLen = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (frameLen <= 0 || frameLen > MAX_FRAME_BYTES) {
            throw new IOException("非法的 PCM 帧长度: " + frameLen);
        }
        byte[] buf = bufferHolder[0];
        if (buf == null || buf.length < frameLen) {
            buf = new byte[Math.max(frameLen, 16 * 1024)];
            bufferHolder[0] = buf;
        }
        readFully(in, buf, 0, frameLen);
        return frameLen;
    }

    public static void writeFrame(OutputStream out, byte[] pcm, int offset, int len) throws IOException {
        ByteBuffer hdr = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putInt(len);
        out.write(hdr.array());
        out.write(pcm, offset, len);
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
