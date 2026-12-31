package dev.blazenyx.replaycam;

import com.mojang.blaze3d.platform.NativeImage;
import dev.blazenyx.replaycam.core.MovWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.jcodec.api.SequenceEncoder;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.common.model.ColorSpace;
import org.jcodec.common.model.Picture;
import org.jcodec.common.model.Rational;
import org.lwjgl.stb.STBIWriteCallback;
import org.lwjgl.stb.STBImageWrite;
import org.lwjgl.system.MemoryUtil;

/** Fast mode: native JPEG on several cores into a MOV. MP4 mode: H.264 in Java, small files but very slow. */
public final class Video {
    private final boolean fast;
    private final int threads;
    private final ExecutorService worker;
    private final Path file;
    private final int fps, height;
    private final TreeMap<Integer, byte[]> pending = new TreeMap<>();
    private MovWriter mov;
    private SeekableByteChannel channel;
    private SequenceEncoder encoder;
    private int written, next, width, tall;
    private volatile Throwable error;

    public Video(Path file, int fps, int height, boolean fast) {
        this.file = file;
        this.fps = fps;
        this.height = height;
        this.fast = fast;
        threads = fast ? Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2)) : 1;
        worker = Executors.newFixedThreadPool(threads);
    }

    /** How many captured frames may be waiting at once. Bounded to protect memory. */
    public int capacity() { return threads + 2; }

    /** Must be called on the render thread. index counts from 0. */
    public void add(int index, NativeImage image, Runnable done, Consumer<Throwable> failed) {
        // A frame that arrives after Cancel is dropped.
        if (worker.isShutdown()) {
            image.close();
            return;
        }
        worker.execute(() -> {
            try {
                int sh = image.getHeight(), sw = image.getWidth();
                int h = (height == 0 ? sh : height) & ~1;
                int w = (height == 0 ? sw : (int) Math.round(sw * (double) h / sh)) & ~1;
                byte[] rgb;
                try (image) {
                    rgb = scaled(image, w, h);
                }
                if (fast) store(index, jpeg(rgb, w, h), w, h);
                else h264(rgb, w, h);
                done.run();
            } catch (Throwable t) {
                error = t;
                failed.accept(t);
            }
        });
    }

    private synchronized void store(int index, byte[] data, int w, int h) throws java.io.IOException {
        if (mov == null) {
            mov = new MovWriter(file, fps);
            width = w;
            tall = h;
        }
        if (w != width || h != tall) throw new IllegalStateException("The window size changed during export");
        pending.put(index, data);
        while (pending.containsKey(next)) {
            mov.add(pending.remove(next++));
            written++;
        }
    }

    private void h264(byte[] rgb, int w, int h) throws java.io.IOException {
        if (encoder == null) {
            channel = NIOUtils.writableChannel(new File(file.toString()));
            encoder = SequenceEncoder.createWithFps(channel, Rational.R(fps, 1));
        }
        Picture picture = Picture.create(w, h, ColorSpace.RGB);
        byte[] data = picture.getPlaneData(0);
        for (int i = 0; i < rgb.length; i++) data[i] = (byte) ((rgb[i] & 255) - 128);
        encoder.encodeNativeFrame(picture);
        written++;
    }

    private static byte[] jpeg(byte[] rgb, int w, int h) {
        ByteBuffer pixels = MemoryUtil.memAlloc(rgb.length);
        var out = new ByteArrayOutputStream(rgb.length / 8);
        STBIWriteCallback sink = STBIWriteCallback.create((context, data, size) -> {
            byte[] part = new byte[size];
            MemoryUtil.memByteBuffer(data, size).get(part);
            out.write(part, 0, size);
        });
        try {
            pixels.put(rgb).flip();
            STBImageWrite.stbi_write_jpg_to_func(sink, 0L, w, h, 3, pixels, 90);
        } finally {
            sink.free();
            MemoryUtil.memFree(pixels);
        }
        if (out.size() == 0) throw new IllegalStateException("JPEG encoding failed");
        return out.toByteArray();
    }

    private byte[] scaled(NativeImage image, int w, int h) {
        int sw = image.getWidth(), sh = image.getHeight();
        byte[] data = new byte[w * h * 3];
        // At the same size (or one pixel less, to make it even) pixels are copied as they are.
        boolean same = height == 0;
        for (int y = 0, i = 0; y < h; y++) {
            double fy = same ? y : Math.max(0, (y + 0.5) * sh / h - 0.5);
            int y0 = (int) fy, y1 = Math.min(sh - 1, y0 + 1);
            for (int x = 0; x < w; x++) {
                double fx = same ? x : Math.max(0, (x + 0.5) * sw / w - 0.5);
                int x0 = (int) fx, x1 = Math.min(sw - 1, x0 + 1);
                double tx = fx - x0, ty = fy - y0;
                int a = image.getPixel(x0, y0), b = a, c = a, d = a;
                if (tx != 0 || ty != 0) {
                    b = image.getPixel(x1, y0);
                    c = image.getPixel(x0, y1);
                    d = image.getPixel(x1, y1);
                }
                for (int shift = 16; shift >= 0; shift -= 8) {
                    double top = ((a >> shift) & 255) * (1 - tx) + ((b >> shift) & 255) * tx;
                    double bottom = ((c >> shift) & 255) * (1 - tx) + ((d >> shift) & 255) * tx;
                    data[i++] = (byte) ((int) (top * (1 - ty) + bottom * ty + 0.5));
                }
            }
        }
        return data;
    }

    public void finish(Consumer<String> report) {
        worker.shutdown();
        new Thread(() -> {
            String result;
            try {
                worker.awaitTermination(1, TimeUnit.HOURS);
                if (written == 0) {
                    result = error == null ? "No frames were recorded, so no video was made." : "Export failed: " + error;
                } else {
                    if (fast) mov.finish(width, tall);
                    else encoder.finish();
                    result = "Video saved: " + file;
                }
            } catch (Exception e) {
                e.printStackTrace();
                result = "The video could not be finished: " + e.getMessage();
            } finally {
                if (channel != null) NIOUtils.closeQuietly(channel);
                if (mov != null) try { mov.close(); } catch (java.io.IOException e) { e.printStackTrace(); }
            }
            report.accept(result);
        }, "replaycam-finish").start();
    }
}
