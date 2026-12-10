package com.hnscrcpy.audio;

/**
 * PCM 音频输出抽象，便于单元测试注入假声卡实现。
 */
public interface PcmAudioOutput extends AutoCloseable {

    void open(AudioStreamProtocol.AudioMeta meta) throws Exception;

    void write(byte[] pcm, int len);

    /** 当前声卡缓冲剩余可立即写入的字节数（用于判断积压与追帧）。 */
    int availableBufferBytes();

    @Override
    void close();
}
