package com.hnscrcpy.render;

import com.hnscrcpy.decode.VideoFrame;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelBuffer;
import javafx.scene.image.WritableImage;

import java.awt.image.BufferedImage;
import java.nio.IntBuffer;
import java.util.Arrays;

/**
 * 零拷贝渲染：WritableImage + PixelBuffer，每帧仅一次数组拷贝进 IntBuffer。
 * 必须在 JavaFX 应用线程调用 {@link #render(VideoFrame)}；
 * {@link #snapshotCurrentFrame()} 线程安全，可供 AI 助手在后台线程零延迟抓取当前实时监控画面。
 *
 * @Author: taxiao
 * WeChat：他晓
 * CSDN:http://blog.csdn.net/yin13753884368/article
 * Github:https://github.com/taxiao213
 */

public final class FrameRenderer {

    private final ImageView view = new ImageView();
    private final Object snapshotLock = new Object();
    private WritableImage image;
    private PixelBuffer<IntBuffer> pixelBuffer;
    private IntBuffer buffer;
    private int latestW;
    private int latestH;
    private boolean hasFrame;

    public ImageView getView() {
        return view;
    }

    /** 渲染一帧；尺寸变化时重建缓冲。 */
    public void render(VideoFrame frame) {
        int w = frame.width();
        int h = frame.height();
        if (image == null || image.getWidth() != w || image.getHeight() != h) {
            IntBuffer nextBuf = IntBuffer.allocate(w * h);
            synchronized (snapshotLock) {
                buffer = nextBuf;
                latestW = w;
                latestH = h;
                hasFrame = false;
            }
            pixelBuffer = new PixelBuffer<>(w, h, nextBuf, javafx.scene.image.PixelFormat.getIntArgbPreInstance());
            image = new WritableImage(pixelBuffer);
            view.setImage(image);
        }
        // 必须在 updateBuffer 回调内写入并复位，上传按 position→limit 读取
        pixelBuffer.updateBuffer(pb -> {
            synchronized (snapshotLock) {
                IntBuffer b = pb.getBuffer();
                b.clear();
                b.put(frame.pixels());
                b.rewind();
                hasFrame = true;
            }
            return null;
        });
    }

    /**
     * 线程安全抓取当前实时画面最新一帧（通常 &lt;5ms，零 ADB 截屏开销）。
     * 尚未渲染出首帧时返回 {@code null}。
     */
    public BufferedImage snapshotCurrentFrame() {
        int w;
        int h;
        int[] copy;
        synchronized (snapshotLock) {
            if (!hasFrame || buffer == null || latestW <= 0 || latestH <= 0 || !buffer.hasArray()) {
                return null;
            }
            w = latestW;
            h = latestH;
            int[] backing = buffer.array();
            int len = w * h;
            if (backing.length < len) {
                return null;
            }
            copy = Arrays.copyOf(backing, len);
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, copy, 0, w);
        return img;
    }

    /** 渲染区域尺寸（未初始化返回 0x0）。 */
    public double renderedWidth() {
        return image == null ? 0 : image.getWidth();
    }

    public double renderedHeight() {
        return image == null ? 0 : image.getHeight();
    }

    /**
     * 建议的解码输出尺寸上限：视图实际显示尺寸 ×2（超采样保清晰，封顶解码原生）；
     * 保底短边 ≥720px，确保小悬浮窗直采画面供 AI 视觉识别时文字锐利清晰。
     */
    public int[] desiredOutputSize() {
        var b = view.getLayoutBounds();
        if (b.getWidth() < 1 || b.getHeight() < 1) {
            return null;
        }
        double bw = b.getWidth();
        double bh = b.getHeight();
        int outW = (int) Math.ceil(bw * 2);
        int outH = (int) Math.ceil(bh * 2);
        int shortSide = Math.min(outW, outH);
        if (shortSide > 0 && shortSide < 720) {
            double scale = 720.0 / shortSide;
            outW = (int) Math.ceil(outW * scale);
            outH = (int) Math.ceil(outH * scale);
        }
        return new int[]{outW, outH};
    }
}
