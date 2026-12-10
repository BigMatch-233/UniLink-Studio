package com.hnscrcpy.record;

import org.bytedeco.ffmpeg.avcodec.AVCodec;
import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVIOContext;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.avutil.AVChannelLayout;
import org.bytedeco.ffmpeg.avutil.AVDictionary;
import org.bytedeco.ffmpeg.avutil.AVFrame;
import org.bytedeco.ffmpeg.avutil.AVRational;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.FloatPointer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.bytedeco.ffmpeg.global.avcodec.AV_CODEC_FLAG_GLOBAL_HEADER;
import static org.bytedeco.ffmpeg.global.avcodec.AV_CODEC_ID_AAC;
import static org.bytedeco.ffmpeg.global.avcodec.AV_CODEC_ID_H264;
import static org.bytedeco.ffmpeg.global.avcodec.AV_PKT_FLAG_KEY;
import static org.bytedeco.ffmpeg.global.avcodec.av_new_packet;
import static org.bytedeco.ffmpeg.global.avcodec.av_packet_alloc;
import static org.bytedeco.ffmpeg.global.avcodec.av_packet_free;
import static org.bytedeco.ffmpeg.global.avcodec.av_packet_rescale_ts;
import static org.bytedeco.ffmpeg.global.avcodec.av_packet_unref;
import static org.bytedeco.ffmpeg.global.avcodec.avcodec_alloc_context3;
import static org.bytedeco.ffmpeg.global.avcodec.avcodec_find_encoder;
import static org.bytedeco.ffmpeg.global.avcodec.avcodec_free_context;
import static org.bytedeco.ffmpeg.global.avcodec.avcodec_open2;
import static org.bytedeco.ffmpeg.global.avcodec.avcodec_parameters_from_context;
import static org.bytedeco.ffmpeg.global.avcodec.avcodec_receive_packet;
import static org.bytedeco.ffmpeg.global.avcodec.avcodec_send_frame;
import static org.bytedeco.ffmpeg.global.avformat.AVFMT_GLOBALHEADER;
import static org.bytedeco.ffmpeg.global.avformat.AVFMT_NOFILE;
import static org.bytedeco.ffmpeg.global.avformat.AVIO_FLAG_WRITE;
import static org.bytedeco.ffmpeg.global.avformat.av_interleaved_write_frame;
import static org.bytedeco.ffmpeg.global.avformat.av_write_trailer;
import static org.bytedeco.ffmpeg.global.avformat.avformat_alloc_output_context2;
import static org.bytedeco.ffmpeg.global.avformat.avformat_free_context;
import static org.bytedeco.ffmpeg.global.avformat.avformat_new_stream;
import static org.bytedeco.ffmpeg.global.avformat.avformat_write_header;
import static org.bytedeco.ffmpeg.global.avformat.avio_closep;
import static org.bytedeco.ffmpeg.global.avformat.avio_open;
import static org.bytedeco.ffmpeg.global.avutil.AVERROR_EAGAIN;
import static org.bytedeco.ffmpeg.global.avutil.AVERROR_EOF;
import static org.bytedeco.ffmpeg.global.avutil.AVMEDIA_TYPE_VIDEO;
import static org.bytedeco.ffmpeg.global.avutil.AV_PIX_FMT_YUV420P;
import static org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_FLTP;
import static org.bytedeco.ffmpeg.global.avutil.av_channel_layout_default;
import static org.bytedeco.ffmpeg.global.avutil.av_channel_layout_uninit;
import static org.bytedeco.ffmpeg.global.avutil.av_dict_free;
import static org.bytedeco.ffmpeg.global.avutil.av_dict_set;
import static org.bytedeco.ffmpeg.global.avutil.av_frame_alloc;
import static org.bytedeco.ffmpeg.global.avutil.av_frame_free;
import static org.bytedeco.ffmpeg.global.avutil.av_frame_get_buffer;
import static org.bytedeco.ffmpeg.global.avutil.av_frame_make_writable;
import static org.bytedeco.ffmpeg.global.avutil.av_mallocz;

/**
 * Mac 端原生 60FPS 无损录屏封装器（MP4）：
 * - 视频轨：直接零转码封装设备原始 H.264 Annex B 码流（保留完整原画质与 60FPS，零 CPU 编码负担）；
 * - 音频轨：可选同步录制 48kHz 立体声 PCM 并通过内置 FFmpeg AAC 编码封装，音画精准同步。
 */
public final class Mp4ScreenRecorder implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Mp4ScreenRecorder.class);
    private static final int VIDEO_TIMEBASE = 90_000;
    private static final int AUDIO_SAMPLE_RATE = 48_000;
    private static final int AUDIO_CHANNELS = 2;

    private final Path outputPath;
    private final boolean recordAudio;
    private final Object muxLock = new Object();

    private AVFormatContext fmtCtx;
    private AVStream videoStream;
    private AVStream audioStream;
    private AVCodecContext audioCodecCtx;
    private AVFrame audioFrame;
    private AVPacket videoPkt;
    private AVPacket audioPkt;

    private float[] pendingLeft;
    private float[] pendingRight;
    private int pendingSamples;
    private int audioFrameSize;
    private long audioPtsSamples;

    private long startNanos = -1L;
    private long lastVideoPts = -1L;
    private long videoFramesWritten;
    private boolean gotFirstKeyframe;
    private byte[] cachedParamSets;
    private volatile boolean closed;

    public Mp4ScreenRecorder(Path outputPath, int width, int height,
                             byte[] h264ParamSets, boolean recordAudio) throws IOException {
        this.outputPath = outputPath;
        this.recordAudio = recordAudio;
        this.cachedParamSets = h264ParamSets != null ? h264ParamSets.clone() : null;
        if (outputPath.getParent() != null) {
            Files.createDirectories(outputPath.getParent());
        }
        openMuxer(Math.max(2, width), Math.max(2, height), h264ParamSets);
    }

    private void openMuxer(int width, int height, byte[] paramSets) throws IOException {
        fmtCtx = new AVFormatContext(null);
        int ret = avformat_alloc_output_context2(fmtCtx, null, "mp4", outputPath.toString());
        if (ret < 0 || fmtCtx.isNull()) {
            throw new IOException("avformat_alloc_output_context2 失败: " + ret);
        }

        // 1. 视频轨：H.264 原流零转码直存
        videoStream = avformat_new_stream(fmtCtx, null);
        if (videoStream == null) {
            cleanupQuietly();
            throw new IOException("创建 MP4 视频轨失败");
        }
        var vpar = videoStream.codecpar();
        vpar.codec_type(AVMEDIA_TYPE_VIDEO);
        vpar.codec_id(AV_CODEC_ID_H264);
        vpar.width(width);
        vpar.height(height);
        vpar.format(AV_PIX_FMT_YUV420P);
        if (paramSets != null && paramSets.length > 0) {
            byte[] padded = Arrays.copyOf(paramSets, paramSets.length + 64);
            BytePointer extra = new BytePointer(av_mallocz(padded.length));
            extra.capacity(padded.length);
            extra.put(padded, 0, padded.length);
            vpar.extradata(extra);
            vpar.extradata_size(paramSets.length);
        }
        AVRational vtb = new AVRational().num(1).den(VIDEO_TIMEBASE);
        videoStream.time_base(vtb);

        // 2. 音频轨（可选）：48kHz Stereo -> AAC 192kbps
        if (recordAudio) {
            initAudioTrack();
        }

        // 3. 打开文件 I/O 并写 MP4 头（开启 faststart / frag 兼容 QuickTime）
        if ((fmtCtx.oformat().flags() & AVFMT_NOFILE) == 0) {
            AVIOContext pb = new AVIOContext(null);
            ret = avio_open(pb, outputPath.toString(), AVIO_FLAG_WRITE);
            if (ret < 0) {
                cleanupQuietly();
                throw new IOException("打开录屏输出文件失败 (" + outputPath + "): " + ret);
            }
            fmtCtx.pb(pb);
        }

        AVDictionary opts = new AVDictionary(null);
        av_dict_set(opts, "movflags", "+faststart", 0);
        ret = avformat_write_header(fmtCtx, opts);
        av_dict_free(opts);
        if (ret < 0) {
            cleanupQuietly();
            throw new IOException("写入 MP4 文件头失败: " + ret);
        }

        videoPkt = av_packet_alloc();
        audioPkt = av_packet_alloc();
        log.info("MP4 recorder opened: {} ({}x{}, audio={})", outputPath, width, height, audioStream != null);
    }

    private void initAudioTrack() {
        AVCodec aac = avcodec_find_encoder(AV_CODEC_ID_AAC);
        if (aac == null) {
            log.warn("AAC encoder not found, recording video only");
            return;
        }
        audioCodecCtx = avcodec_alloc_context3(aac);
        if (audioCodecCtx == null) {
            return;
        }
        audioCodecCtx.sample_rate(AUDIO_SAMPLE_RATE);
        audioCodecCtx.sample_fmt(AV_SAMPLE_FMT_FLTP);
        audioCodecCtx.bit_rate(192_000);
        AVChannelLayout layout = new AVChannelLayout();
        av_channel_layout_default(layout, AUDIO_CHANNELS);
        audioCodecCtx.ch_layout(layout);
        audioCodecCtx.time_base(new AVRational().num(1).den(AUDIO_SAMPLE_RATE));
        if ((fmtCtx.oformat().flags() & AVFMT_GLOBALHEADER) != 0) {
            audioCodecCtx.flags(audioCodecCtx.flags() | AV_CODEC_FLAG_GLOBAL_HEADER);
        }
        int ret = avcodec_open2(audioCodecCtx, aac, (AVDictionary) null);
        av_channel_layout_uninit(layout);
        if (ret < 0) {
            log.warn("avcodec_open2 AAC failed ({}), recording video only", ret);
            avcodec_free_context(audioCodecCtx);
            audioCodecCtx = null;
            return;
        }
        audioStream = avformat_new_stream(fmtCtx, null);
        if (audioStream == null) {
            avcodec_free_context(audioCodecCtx);
            audioCodecCtx = null;
            return;
        }
        avcodec_parameters_from_context(audioStream.codecpar(), audioCodecCtx);
        audioStream.time_base(new AVRational().num(1).den(AUDIO_SAMPLE_RATE));

        audioFrameSize = audioCodecCtx.frame_size() > 0 ? audioCodecCtx.frame_size() : 1024;
        pendingLeft = new float[audioFrameSize];
        pendingRight = new float[audioFrameSize];

        audioFrame = av_frame_alloc();
        audioFrame.nb_samples(audioFrameSize);
        audioFrame.format(AV_SAMPLE_FMT_FLTP);
        audioFrame.sample_rate(AUDIO_SAMPLE_RATE);
        AVChannelLayout fLayout = new AVChannelLayout();
        av_channel_layout_default(fLayout, AUDIO_CHANNELS);
        audioFrame.ch_layout(fLayout);
        av_channel_layout_uninit(fLayout);
        if (av_frame_get_buffer(audioFrame, 0) < 0) {
            log.warn("av_frame_get_buffer failed for audio");
        }
    }

    /** 写入一帧设备原始 H.264 Annex B 数据包。 */
    public void onH264Frame(byte[] annexB) {
        if (closed || annexB == null || annexB.length == 0) {
            return;
        }
        synchronized (muxLock) {
            if (closed || fmtCtx == null) {
                return;
            }
            if (isParameterSetsOnly(annexB)) {
                cachedParamSets = annexB.clone();
                return;
            }
            boolean key = containsIdrNal(annexB);
            if (!gotFirstKeyframe) {
                if (!key && startNanos < 0) {
                    // 等待首个关键帧以保证片头不花屏；若已超过一定时间由调用方催发 IDR
                    return;
                }
                gotFirstKeyframe = true;
            }

            long now = System.nanoTime();
            if (startNanos < 0) {
                startNanos = now;
            }
            long pts = ((now - startNanos) * VIDEO_TIMEBASE) / 1_000_000_000L;
            if (pts <= lastVideoPts) {
                pts = lastVideoPts + 1;
            }
            lastVideoPts = pts;

            byte[] payload = annexB;
            if (key && cachedParamSets != null && !containsSpsNal(annexB)) {
                payload = new byte[cachedParamSets.length + annexB.length];
                System.arraycopy(cachedParamSets, 0, payload, 0, cachedParamSets.length);
                System.arraycopy(annexB, 0, payload, cachedParamSets.length, annexB.length);
            }

            av_packet_unref(videoPkt);
            if (av_new_packet(videoPkt, payload.length) < 0) {
                return;
            }
            videoPkt.data().position(0).put(payload, 0, payload.length);
            videoPkt.stream_index(videoStream.index());
            videoPkt.pts(pts);
            videoPkt.dts(pts);
            videoPkt.flags(key ? AV_PKT_FLAG_KEY : 0);
            av_packet_rescale_ts(videoPkt, new AVRational().num(1).den(VIDEO_TIMEBASE), videoStream.time_base());

            int r = av_interleaved_write_frame(fmtCtx, videoPkt);
            if (r < 0) {
                log.debug("write video packet failed: {}", r);
            } else {
                videoFramesWritten++;
            }
        }
    }

    /** 写入一段 48kHz 16-bit Stereo Little-Endian PCM 音频数据。 */
    public void onPcmAudio(byte[] pcm, int length) {
        if (closed || audioCodecCtx == null || audioStream == null || pcm == null || length < 4) {
            return;
        }
        synchronized (muxLock) {
            if (closed || audioCodecCtx == null || startNanos < 0) {
                return;
            }
            int frames = length / 4; // 2ch * 2 bytes
            for (int i = 0; i < frames; i++) {
                int off = i * 4;
                short l = (short) ((pcm[off] & 0xFF) | (pcm[off + 1] << 8));
                short r = (short) ((pcm[off + 2] & 0xFF) | (pcm[off + 3] << 8));
                pendingLeft[pendingSamples] = l / 32768.0f;
                pendingRight[pendingSamples] = r / 32768.0f;
                pendingSamples++;
                if (pendingSamples == audioFrameSize) {
                    encodeAndWriteAudioFrame(pendingLeft, pendingRight, audioFrameSize);
                    pendingSamples = 0;
                }
            }
        }
    }

    private void encodeAndWriteAudioFrame(float[] left, float[] right, int count) {
        if (av_frame_make_writable(audioFrame) < 0) {
            return;
        }
        FloatPointer ch0 = new FloatPointer(audioFrame.data(0));
        FloatPointer ch1 = new FloatPointer(audioFrame.data(1));
        ch0.put(left, 0, count);
        ch1.put(right, 0, count);
        audioFrame.pts(audioPtsSamples);
        audioPtsSamples += count;

        int ret = avcodec_send_frame(audioCodecCtx, audioFrame);
        if (ret < 0) {
            return;
        }
        drainAudioPackets();
    }

    private void drainAudioPackets() {
        while (true) {
            av_packet_unref(audioPkt);
            int ret = avcodec_receive_packet(audioCodecCtx, audioPkt);
            if (ret == AVERROR_EAGAIN() || ret == AVERROR_EOF() || ret < 0) {
                break;
            }
            audioPkt.stream_index(audioStream.index());
            av_packet_rescale_ts(audioPkt, audioCodecCtx.time_base(), audioStream.time_base());
            av_interleaved_write_frame(fmtCtx, audioPkt);
        }
    }

    public Path outputPath() {
        return outputPath;
    }

    public long videoFramesWritten() {
        return videoFramesWritten;
    }

    public long elapsedSeconds() {
        if (startNanos < 0) {
            return 0;
        }
        return Math.max(0, (System.nanoTime() - startNanos) / 1_000_000_000L);
    }

    @Override
    public void close() {
        synchronized (muxLock) {
            if (closed) {
                return;
            }
            closed = true;
            try {
                if (audioCodecCtx != null && fmtCtx != null) {
                    avcodec_send_frame(audioCodecCtx, null);
                    drainAudioPackets();
                }
                if (fmtCtx != null) {
                    av_write_trailer(fmtCtx);
                }
            } catch (Exception e) {
                log.warn("finalize MP4 trailer failed: {}", e.toString());
            } finally {
                cleanupQuietly();
            }
        }
        log.info("MP4 recorder saved: {} ({} video frames)", outputPath, videoFramesWritten);
    }

    private void cleanupQuietly() {
        if (videoPkt != null) {
            av_packet_free(videoPkt);
            videoPkt = null;
        }
        if (audioPkt != null) {
            av_packet_free(audioPkt);
            audioPkt = null;
        }
        if (audioFrame != null) {
            av_frame_free(audioFrame);
            audioFrame = null;
        }
        if (audioCodecCtx != null) {
            avcodec_free_context(audioCodecCtx);
            audioCodecCtx = null;
        }
        if (fmtCtx != null) {
            if (fmtCtx.pb() != null && !fmtCtx.pb().isNull()
                    && (fmtCtx.oformat().flags() & AVFMT_NOFILE) == 0) {
                avio_closep(fmtCtx.pb());
            }
            avformat_free_context(fmtCtx);
            fmtCtx = null;
        }
    }

    // ---- Annex B NAL 类型识别辅助函数 ----

    static boolean containsIdrNal(byte[] data) {
        return hasNalType(data, 5);
    }

    static boolean containsSpsNal(byte[] data) {
        return hasNalType(data, 7);
    }

    static boolean isParameterSetsOnly(byte[] data) {
        boolean hasParam = false;
        int i = 0;
        while (i + 3 < data.length) {
            int scLen = startCodeLen(data, i);
            if (scLen > 0 && i + scLen < data.length) {
                int nalType = data[i + scLen] & 0x1F;
                if (nalType == 7 || nalType == 8) {
                    hasParam = true;
                } else if (nalType >= 1 && nalType <= 5) {
                    return false;
                }
                i += scLen + 1;
            } else {
                i++;
            }
        }
        return hasParam;
    }

    private static boolean hasNalType(byte[] data, int targetType) {
        int i = 0;
        while (i + 3 < data.length) {
            int scLen = startCodeLen(data, i);
            if (scLen > 0 && i + scLen < data.length) {
                int nalType = data[i + scLen] & 0x1F;
                if (nalType == targetType) {
                    return true;
                }
                i += scLen + 1;
            } else {
                i++;
            }
        }
        return false;
    }

    private static int startCodeLen(byte[] d, int i) {
        if (d[i] == 0 && d[i + 1] == 0) {
            if (d[i + 2] == 1) {
                return 3;
            }
            if (i + 3 < d.length && d[i + 2] == 0 && d[i + 3] == 1) {
                return 4;
            }
        }
        return 0;
    }
}
