package com.furumusic.app;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Arrays;

/**
 * Pipeline HTDemucs 6 stem (tanpa dependensi Android/ONNX agar bisa diuji).
 *
 * Mengikuti demucs.apply_model: normalisasi per lagu (mean/std dari mix mono), potongan 7,8 detik
 * dengan overlap 25%, pembobotan segitiga, lalu penggabungan. Hasil ditulis streaming per potongan.
 */
public final class DemucsPipeline {

    public static final int SOURCES = 6;
    public static final String[] NAMES = {"drums", "bass", "other", "vocals", "guitar", "piano"};
    public static final int SEG = DemucsDsp.SEG;
    public static final int STRIDE = (int) ((1.0 - 0.25) * SEG);    // 257985

    public interface Runner {
        /** mix: [L,R] (2*SEG); mag: MAG_SIZE; xt: 6*2*SEG; zf: 6*MAG_SIZE. */
        void run(float[] mix, float[] mag, float[] xt, float[] zf) throws Exception;
    }

    public interface Out {
        void write(int source, float[] l, float[] r, int n) throws Exception;
    }

    public interface Progress {
        void on(int chunk, int totalChunks);
    }

    public interface Cancel {
        boolean requested();
    }

    private DemucsPipeline() { }

    public static void run(File raw, long total, Runner runner, Out out, Progress prog, Cancel cancel)
            throws Exception {
        final double[] st = stats(raw, total);
        final float mean = (float) st[0];
        final float std = (float) st[1];

        final DemucsDsp dsp = new DemucsDsp();
        final float[] mix = new float[2 * SEG];
        final float[] mag = new float[DemucsDsp.MAG_SIZE];
        final float[] xt = new float[SOURCES * 2 * SEG];
        final float[] zf = new float[SOURCES * DemucsDsp.MAG_SIZE];
        final float[] fL = new float[SEG];
        final float[] fR = new float[SEG];
        final float[][][] acc = new float[SOURCES][2][SEG];
        final float[] wsum = new float[SEG];
        final float[] tmpL = new float[SEG];
        final float[] tmpR = new float[SEG];
        final byte[] buf = new byte[SEG * 4];

        // bobot segitiga seperti apply_model
        final float[] weight = new float[SEG];
        final int half = SEG / 2;
        for (int i = 0; i < half; i++) weight[i] = (i + 1) / (float) half;
        for (int i = half; i < SEG; i++) weight[i] = (SEG - i) / (float) half;

        final int nChunks = (int) ((total + STRIDE - 1) / STRIDE);

        try (RandomAccessFile raf = new RandomAccessFile(raw, "r")) {
            for (int k = 0; k < nChunks; k++) {
                if (cancel != null && cancel.requested()) throw new Exception("Dibatalkan");

                final long off = (long) k * STRIDE;
                final int len = (int) Math.min(SEG, total - off);
                readChunk(raf, off, len, mean, std, mix, buf);

                dsp.spec(mix, mag);
                runner.run(mix, mag, xt, zf);

                for (int s = 0; s < SOURCES; s++) {
                    dsp.ispec(zf, s * DemucsDsp.MAG_SIZE, fL, fR);
                    final int baseL = (s * 2) * SEG;
                    final int baseR = (s * 2 + 1) * SEG;
                    final float[] aL = acc[s][0];
                    final float[] aR = acc[s][1];
                    for (int i = 0; i < len; i++) {
                        float w = weight[i];
                        aL[i] += w * (xt[baseL + i] + fL[i]);
                        aR[i] += w * (xt[baseR + i] + fR[i]);
                    }
                }
                for (int i = 0; i < len; i++) wsum[i] += weight[i];

                final boolean last = (k == nChunks - 1);
                final int nOut = last ? len : STRIDE;
                for (int s = 0; s < SOURCES; s++) {
                    final float[] aL = acc[s][0];
                    final float[] aR = acc[s][1];
                    for (int i = 0; i < nOut; i++) {
                        float ws = wsum[i];
                        tmpL[i] = aL[i] / ws * std + mean;
                        tmpR[i] = aR[i] / ws * std + mean;
                    }
                    out.write(s, tmpL, tmpR, nOut);
                }

                if (!last) {
                    for (int s = 0; s < SOURCES; s++) {
                        for (int c = 0; c < 2; c++) {
                            float[] a = acc[s][c];
                            System.arraycopy(a, STRIDE, a, 0, SEG - STRIDE);
                            Arrays.fill(a, SEG - STRIDE, SEG, 0f);
                        }
                    }
                    System.arraycopy(wsum, STRIDE, wsum, 0, SEG - STRIDE);
                    Arrays.fill(wsum, SEG - STRIDE, SEG, 0f);
                }
                if (prog != null) prog.on(k + 1, nChunks);
            }
        }
    }

    /** mean dan std (tak bias) dari mix mono, seperti `ref = wav.mean(0)` di demucs.separate. */
    static double[] stats(File raw, long total) throws Exception {
        double sum = 0, sumSq = 0;
        long n = 0;
        final int block = 1 << 16;
        byte[] b = new byte[block * 4];
        try (RandomAccessFile raf = new RandomAccessFile(raw, "r")) {
            long done = 0;
            while (done < total) {
                int frames = (int) Math.min(block, total - done);
                raf.readFully(b, 0, frames * 4);
                ShortBuffer sb = ByteBuffer.wrap(b, 0, frames * 4).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                for (int i = 0; i < frames; i++) {
                    double m = (sb.get() + sb.get()) / (2.0 * 32768.0);
                    sum += m;
                    sumSq += m * m;
                }
                n += frames;
                done += frames;
            }
        }
        double mean = n > 0 ? sum / n : 0;
        double var = n > 1 ? (sumSq - n * mean * mean) / (n - 1) : 0;
        double std = Math.sqrt(Math.max(var, 0));
        if (std < 1e-6) std = 1.0;   // lagu senyap
        return new double[]{mean, std};
    }

    private static void readChunk(RandomAccessFile raf, long off, int len, float mean, float std,
                                  float[] mix, byte[] buf) throws Exception {
        Arrays.fill(mix, 0f);
        raf.seek(off * 4);
        raf.readFully(buf, 0, len * 4);
        ShortBuffer sb = ByteBuffer.wrap(buf, 0, len * 4).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        final float inv = 1f / std;
        for (int i = 0; i < len; i++) {
            mix[i] = (sb.get() / 32768f - mean) * inv;
            mix[SEG + i] = (sb.get() / 32768f - mean) * inv;
        }
    }
}
