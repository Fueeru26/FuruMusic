package com.furumusic.app;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Penulis WAV 16-bit stereo 44.1 kHz (streaming; header diperbarui saat close). */
public final class WavWriter {
    private final RandomAccessFile raf;
    private long dataBytes = 0;
    private byte[] buf = new byte[0];

    public WavWriter(File f) throws IOException {
        if (f.exists()) f.delete();
        raf = new RandomAccessFile(f, "rw");
        raf.write(new byte[44]);
    }

    public void write(float[] l, float[] r, int off, int n) throws IOException {
        if (buf.length < n * 4) buf = new byte[n * 4];
        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < n; i++) {
            bb.putShort(toShort(l[off + i]));
            bb.putShort(toShort(r[off + i]));
        }
        raf.write(buf, 0, n * 4);
        dataBytes += n * 4L;
    }

    private static short toShort(float v) {
        int s = Math.round(v * 32767f);
        if (s > 32767) s = 32767;
        if (s < -32768) s = -32768;
        return (short) s;
    }

    public void close() throws IOException {
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes()).putInt((int) (36 + dataBytes)).put("WAVE".getBytes());
        h.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 2);
        h.putInt(44100).putInt(44100 * 4).putShort((short) 4).putShort((short) 16);
        h.put("data".getBytes()).putInt((int) dataBytes);
        raf.seek(0);
        raf.write(h.array());
        raf.close();
    }
}
