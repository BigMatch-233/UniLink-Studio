package com.hnscrcpy.audio;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;

/**
 * 基于 macOS CoreAudio (Java Sound SourceDataLine) 的低延迟 PCM 播放器。
 * 显式限制硬件环形缓冲约 80ms，避免默认 ~500ms 大缓冲造成音画不同步。
 */
public final class JavaSoundPcmOutput implements PcmAudioOutput {

    private static final Logger log = LoggerFactory.getLogger(JavaSoundPcmOutput.class);
    private static final int TARGET_BUFFER_MS = 80;

    private volatile SourceDataLine line;

    @Override
    public void open(AudioStreamProtocol.AudioMeta meta) throws Exception {
        close();
        AudioFormat format = new AudioFormat(
                meta.sampleRate(),
                meta.bitDepth(),
                meta.channels(),
                true,   // signed PCM
                false   // little-endian
        );
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
        SourceDataLine sdl = (SourceDataLine) AudioSystem.getLine(info);
        int frameBytes = meta.bytesPerFrame();
        int desiredBytes = Math.max(4096, (meta.bytesPerSecond() * TARGET_BUFFER_MS) / 1000);
        desiredBytes = (desiredBytes / frameBytes) * frameBytes;
        sdl.open(format, desiredBytes);
        sdl.start();
        this.line = sdl;
        log.info("opened audio line: {}Hz, {}ch, {}bit, buffer={}B",
                meta.sampleRate(), meta.channels(), meta.bitDepth(), sdl.getBufferSize());
    }

    @Override
    public void write(byte[] pcm, int len) {
        SourceDataLine sdl = this.line;
        if (sdl == null || len <= 0) {
            return;
        }
        int frameSize = sdl.getFormat().getFrameSize();
        int aligned = frameSize > 1 ? (len / frameSize) * frameSize : len;
        if (aligned > 0) {
            sdl.write(pcm, 0, aligned);
        }
    }

    @Override
    public int availableBufferBytes() {
        SourceDataLine sdl = this.line;
        return sdl == null ? 0 : sdl.available();
    }

    @Override
    public void close() {
        SourceDataLine sdl = this.line;
        this.line = null;
        if (sdl != null) {
            try {
                // 先 flush 唤醒可能阻塞在 CoreAudio 环形缓冲区的 write()，再 stop/close 防死锁
                sdl.flush();
                sdl.stop();
            } catch (RuntimeException ignored) {
            }
            try {
                sdl.close();
            } catch (RuntimeException ignored) {
            }
        }
    }
}
