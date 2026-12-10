package com.hnscrcpy.record;

import com.hnscrcpy.decode.VideoFrame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 轻量纯 Java 动图 GIF 录制器（12 FPS，自动缩放至 400px 宽，支持无限循环播放）。
 */
public final class GifScreenRecorder implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(GifScreenRecorder.class);
    private static final int TARGET_FPS = 12;
    private static final int MAX_WIDTH = 400;
    private static final int MAX_FRAMES = 360; // 最长 30 秒，防止 GIF 体积失控

    private final Path outputPath;
    private final Supplier<VideoFrame> frameSupplier;
    private final ScheduledExecutorService scheduler;
    private final Object lock = new Object();

    private ImageWriter writer;
    private ImageOutputStream ios;
    private ImageWriteParam writeParam;
    private IIOMetadata frameMetadata;
    private long startMs;
    private int framesWritten;
    private volatile boolean closed;

    public GifScreenRecorder(Path outputPath, Supplier<VideoFrame> frameSupplier) throws IOException {
        this.outputPath = outputPath;
        this.frameSupplier = frameSupplier;
        if (outputPath.getParent() != null) {
            Files.createDirectories(outputPath.getParent());
        }
        Iterator<ImageWriter> it = ImageIO.getImageWritersByFormatName("gif");
        if (!it.hasNext()) {
            throw new IOException("当前 JDK 未提供 GIF 编码器");
        }
        this.writer = it.next();
        this.ios = ImageIO.createImageOutputStream(outputPath.toFile());
        this.writer.setOutput(ios);
        this.writeParam = writer.getDefaultWriteParam();
        this.frameMetadata = buildLoopingMetadata(writer, writeParam, 100 / TARGET_FPS);
        this.writer.prepareWriteSequence(null);
        this.startMs = System.currentTimeMillis();

        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "unilink-gif-rec");
            t.setDaemon(true);
            return t;
        });
        this.scheduler.scheduleAtFixedRate(this::captureOneFrame, 0, 1000 / TARGET_FPS, TimeUnit.MILLISECONDS);
        log.info("GIF recorder started: {}", outputPath);
    }

    private void captureOneFrame() {
        if (closed) {
            return;
        }
        VideoFrame vf = frameSupplier.get();
        if (vf == null || vf.width() <= 0 || vf.height() <= 0) {
            return;
        }
        synchronized (lock) {
            if (closed || framesWritten >= MAX_FRAMES) {
                return;
            }
            try {
                BufferedImage raw = new BufferedImage(vf.width(), vf.height(), BufferedImage.TYPE_INT_RGB);
                int[] px = new int[vf.width() * vf.height()];
                vf.pixels().duplicate().get(px);
                raw.setRGB(0, 0, vf.width(), vf.height(), px, 0, vf.width());

                BufferedImage scaled = scaleDown(raw, MAX_WIDTH);
                writer.writeToSequence(new IIOImage(scaled, null, frameMetadata), writeParam);
                framesWritten++;
            } catch (Exception e) {
                log.debug("GIF frame capture failed: {}", e.toString());
            }
        }
    }

    private static BufferedImage scaleDown(BufferedImage src, int maxW) {
        if (src.getWidth() <= maxW) {
            return src;
        }
        double ratio = (double) maxW / src.getWidth();
        int dstW = Math.max(2, maxW);
        int dstH = Math.max(2, (int) Math.round(src.getHeight() * ratio));
        BufferedImage dst = new BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, dstW, dstH, null);
        g.dispose();
        return dst;
    }

    private static IIOMetadata buildLoopingMetadata(ImageWriter writer, ImageWriteParam param,
                                                    int delayHundredths) throws IOException {
        ImageTypeSpecifier type = ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB);
        IIOMetadata meta = writer.getDefaultImageMetadata(type, param);
        String fmtName = meta.getNativeMetadataFormatName();
        IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree(fmtName);

        IIOMetadataNode gce = getOrCreateNode(root, "GraphicControlExtension");
        gce.setAttribute("disposalMethod", "none");
        gce.setAttribute("userInputFlag", "FALSE");
        gce.setAttribute("transparentColorFlag", "FALSE");
        gce.setAttribute("delayTime", String.valueOf(Math.max(4, delayHundredths)));
        gce.setAttribute("transparentColorIndex", "0");

        IIOMetadataNode appExts = getOrCreateNode(root, "ApplicationExtensions");
        IIOMetadataNode appExt = new IIOMetadataNode("ApplicationExtension");
        appExt.setAttribute("applicationID", "NETSCAPE");
        appExt.setAttribute("authenticationCode", "2.0");
        appExt.setUserObject(new byte[]{0x1, 0x0, 0x0}); // 无限循环
        appExts.appendChild(appExt);

        meta.setFromTree(fmtName, root);
        return meta;
    }

    private static IIOMetadataNode getOrCreateNode(IIOMetadataNode root, String name) {
        for (int i = 0; i < root.getLength(); i++) {
            if (root.item(i).getNodeName().equalsIgnoreCase(name)) {
                return (IIOMetadataNode) root.item(i);
            }
        }
        IIOMetadataNode node = new IIOMetadataNode(name);
        root.appendChild(node);
        return node;
    }

    public Path outputPath() {
        return outputPath;
    }

    public int framesWritten() {
        return framesWritten;
    }

    public long elapsedSeconds() {
        return Math.max(0, (System.currentTimeMillis() - startMs) / 1000L);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        scheduler.shutdownNow();
        synchronized (lock) {
            try {
                if (writer != null) {
                    writer.endWriteSequence();
                    writer.dispose();
                    writer = null;
                }
            } catch (Exception e) {
                log.debug("end GIF sequence failed: {}", e.toString());
            }
            try {
                if (ios != null) {
                    ios.close();
                    ios = null;
                }
            } catch (IOException ignored) {
            }
        }
        log.info("GIF recorder saved: {} ({} frames)", outputPath, framesWritten);
    }
}
