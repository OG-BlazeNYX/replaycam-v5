package dev.blazenyx.replaycam.core;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/** Minimal QuickTime file holding JPEG frames. Uses 64-bit offsets, so long videos are fine. */
public final class MovWriter implements Closeable {
    private interface Body { void write(DataOutputStream o) throws IOException; }

    private final FileChannel out;
    private final int fps;
    private final List<long[]> frames = new ArrayList<>();

    public MovWriter(Path file, int fps) throws IOException {
        this.fps = fps;
        out = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        write(box("ftyp", o -> { o.writeBytes("qt  "); o.writeInt(0); o.writeBytes("qt  "); }));
        write(ByteBuffer.allocate(16).putInt(1).put("mdat".getBytes()).putLong(16).array());
    }

    public void add(byte[] jpeg) throws IOException {
        frames.add(new long[] {out.position(), jpeg.length});
        write(jpeg);
    }

    public void finish(int w, int h) throws IOException {
        long end = out.position();
        out.write(ByteBuffer.allocate(8).putLong(0, end - 20), 28);
        int n = frames.size();
        byte[] entry = box("jpeg", o -> {
            o.write(new byte[6]); o.writeShort(1); o.write(new byte[16]);
            o.writeShort(w); o.writeShort(h); o.writeInt(0x480000); o.writeInt(0x480000);
            o.writeInt(0); o.writeShort(1); o.write(new byte[32]); o.writeShort(24); o.writeShort(-1);
        });
        byte[] stbl = box("stbl", o -> {
            o.write(box("stsd", s -> { s.writeInt(0); s.writeInt(1); s.write(entry); }));
            o.write(box("stts", s -> { s.writeInt(0); s.writeInt(1); s.writeInt(n); s.writeInt(1); }));
            o.write(box("stsc", s -> { s.writeInt(0); s.writeInt(1); s.writeInt(1); s.writeInt(1); s.writeInt(1); }));
            o.write(box("stsz", s -> { s.writeInt(0); s.writeInt(0); s.writeInt(n); for (long[] f : frames) s.writeInt((int) f[1]); }));
            o.write(box("co64", s -> { s.writeInt(0); s.writeInt(n); for (long[] f : frames) s.writeLong(f[0]); }));
        });
        byte[] dinf = box("dinf", o -> o.write(box("dref", d -> {
            d.writeInt(0); d.writeInt(1); d.write(box("url ", u -> u.writeInt(1)));
        })));
        byte[] minf = box("minf", o -> {
            o.write(box("vmhd", v -> { v.writeInt(1); v.writeLong(0); }));
            o.write(dinf); o.write(stbl);
        });
        byte[] mdia = box("mdia", o -> {
            o.write(box("mdhd", m -> { m.writeInt(0); m.writeInt(0); m.writeInt(0); m.writeInt(fps); m.writeInt(n); m.writeInt(0); }));
            o.write(box("hdlr", m -> { m.writeInt(0); m.writeBytes("mhlrvide"); m.write(new byte[13]); }));
            o.write(minf);
        });
        byte[] trak = box("trak", o -> {
            o.write(box("tkhd", t -> {
                t.writeInt(7); t.writeInt(0); t.writeInt(0); t.writeInt(1); t.writeInt(0); t.writeInt(n);
                t.write(new byte[16]); matrix(t); t.writeInt(w << 16); t.writeInt(h << 16);
            }));
            o.write(mdia);
        });
        write(box("moov", o -> {
            o.write(box("mvhd", m -> {
                m.writeInt(0); m.writeInt(0); m.writeInt(0); m.writeInt(fps); m.writeInt(n);
                m.writeInt(0x10000); m.writeShort(0x100); m.write(new byte[10]); matrix(m);
                m.write(new byte[24]); m.writeInt(2);
            }));
            o.write(trak);
        }));
    }

    private static void matrix(DataOutputStream o) throws IOException {
        for (int v : new int[] {0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000}) o.writeInt(v);
    }

    private static byte[] box(String type, Body body) throws IOException {
        var bytes = new ByteArrayOutputStream();
        body.write(new DataOutputStream(bytes));
        return ByteBuffer.allocate(bytes.size() + 8).putInt(bytes.size() + 8).put(type.getBytes()).put(bytes.toByteArray()).array();
    }

    private void write(byte[] data) throws IOException {
        var b = ByteBuffer.wrap(data);
        while (b.hasRemaining()) out.write(b);
    }

    @Override
    public void close() throws IOException { out.close(); }
}
